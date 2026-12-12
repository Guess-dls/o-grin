package com.ogrin.app.data.auth

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.*
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.Proxy
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MfaAndIsolationStep2Test {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val publishableKey = "sb_publishable_step2_key"
    private val nowEpochSec = 1_800_000_000L
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OGrinDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        sessionStore = SessionPreferencesStore(context)
        sessionStore.saveSession(null)
        File(context.filesDir, "ogrin_media").deleteRecursively()
        File(context.cacheDir, "ogrin_exports").deleteRecursively()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        sessionStore.saveSession(null)
        db.close()
        server.shutdown()
        File(context.filesDir, "ogrin_media").deleteRecursively()
        File(context.cacheDir, "ogrin_exports").deleteRecursively()
        context.deleteDatabase("migration_step2_test.db")
        Unit
    }

    private fun createClient(baseUrl: String = server.url("/").toString().trimEnd('/')): SupabaseRestClient {
        val directHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .build()
        return SupabaseRestClient(
            rawBaseUrl = baseUrl,
            publishableKey = publishableKey,
            clockSeconds = { nowEpochSec },
            httpClient = directHttp
        )
    }

    private fun createRepository(
        client: SupabaseRestClient = createClient(),
        online: () -> Boolean = { true }
    ): OGrinRepository {
        return OGrinRepository(
            context = context,
            dao = dao,
            sessionStore = sessionStore,
            supabase = client,
            isOnlineOverride = online
        )
    }

    private fun makeJwt(
        sub: String,
        aal: String = "aal1",
        exp: Long = nowEpochSec + 3600,
        tag: String = "t"
    ): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":$exp,"aal":"$aal","tag":"$tag"}""".toByteArray())
        return "$header.$payload.sig_$tag"
    }

    private fun sessionJson(
        userId: String,
        email: String,
        jwt: String,
        refreshToken: String
    ): String = """
        {
          "access_token": "$jwt",
          "token_type": "bearer",
          "expires_in": 3600,
          "expires_at": ${nowEpochSec + 3600},
          "refresh_token": "$refreshToken",
          "user": { "id": "$userId", "email": "$email" }
        }
    """.trimIndent()

    // =========================================================================
    // 1. MFA & AAL TESTS
    // =========================================================================

    @Test
    fun `1_no MFA enrolled returns NO_MFA_ENROLLED and keeps aal1 without forging aal2`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_a", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))

        val repo = createRepository()
        val eval = repo.evaluateAssuranceState()

        assertEquals(AssuranceStatus.NO_MFA_ENROLLED, eval.status)
        assertEquals("aal1", eval.currentAal)
        assertTrue(eval.verifiedFactors.isEmpty())
        assertEquals("aal1", sessionStore.getSession()?.aal)
    }

    @Test
    fun `2_unverified factor alone never grants verified MFA status or aal2`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_a", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """[{"id":"factor-unv","factor_type":"totp","status":"unverified","friendly_name":"OGrin"}]"""
            )
        )

        val repo = createRepository()
        val eval = repo.evaluateAssuranceState()

        assertEquals(AssuranceStatus.NO_MFA_ENROLLED, eval.status)
        assertTrue(eval.verifiedFactors.isEmpty())
        assertEquals(1, eval.unverifiedFactors.size)
        assertEquals("aal1", sessionStore.getSession()?.aal)
    }

    @Test
    fun `3_verifyTotpFactor with valid code stores real aal2 JWT and rotated refresh token`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1", tag = "before")
        val jwtAal2 = makeJwt(sub = uid, aal = "aal2", tag = "after_mfa")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/factors/factor-1/challenge" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"id":"challenge-1"}""")
                    "/auth/v1/factors/factor-1/verify" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(sessionJson(uid, "a@ogrin.app", jwtAal2, "rt_2_aal2"))
                    "/rest/v1/profiles?id=eq.$uid&select=*" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("[]")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = createRepository()
        val res = repo.verifyTotpFactor("factor-1", "123456")
        assertTrue(res.isSuccess)
        val upgraded = res.getOrThrow()
        assertEquals("aal2", upgraded.aal)
        assertTrue(upgraded.mfaGatePassed)
        assertEquals(jwtAal2, upgraded.accessToken)
        assertEquals("rt_2_aal2", upgraded.refreshToken)
        assertEquals("aal2", sessionStore.getSession()?.aal)
    }

    @Test
    fun `4_verifyTotpFactor rejects 200 response if returned JWT is still aal1 and never simulates aal2`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1", tag = "still_1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"ch-1"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody(sessionJson(uid, "a@ogrin.app", jwtAal1, "rt_2")))

        val repo = createRepository()
        val res = repo.verifyTotpFactor("factor-1", "123456")

        assertTrue(res.isFailure)
        assertEquals("aal1", sessionStore.getSession()?.aal)
        assertFalse(sessionStore.getSession()?.mfaGatePassed ?: true)
    }

    @Test
    fun `5_verifyTotpFactor with invalid code fails cleanly without granting aal2`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"ch-1"}"""))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"message":"Invalid TOTP code"}"""))

        val repo = createRepository()
        val res = repo.verifyTotpFactor("factor-1", "000000")

        assertTrue(res.isFailure)
        assertEquals("aal1", sessionStore.getSession()?.aal)
        assertFalse(sessionStore.getSession()?.mfaGatePassed ?: true)
    }

    @Test
    fun `6_network error during MFA factor check or verify returns UNAVAILABLE and never bypasses gate`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )

        val offlineServer = MockWebServer()
        offlineServer.start()
        val deadUrl = offlineServer.url("/").toString().trimEnd('/')
        offlineServer.shutdown()

        val repo = createRepository(client = createClient(deadUrl), online = { true })
        val eval = repo.evaluateAssuranceState()
        val verifyRes = repo.verifyTotpFactor("factor-1", "123456")

        assertEquals(AssuranceStatus.UNAVAILABLE, eval.status)
        assertTrue(verifyRes.isFailure)
        assertEquals("aal1", sessionStore.getSession()?.aal)
    }

    // =========================================================================
    // 2. SENSITIVE OPERATIONS & RLS REFUSALS
    // =========================================================================

    @Test
    fun `7_sensitive operations at aal1 with verified MFA factor fail with MfaRequiredException and do not mutate data`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true)
        )
        dao.upsertProfile(ProfileEntity(uid, uid, "alice", "Alice", null, "2026-01-01T00:00:00Z"))
        dao.upsertUserPreferences(UserPreferencesEntity(uid, """{"disappear":0}""", "2026-01-01T00:00:00Z"))

        var deleteRpcCalled = false
        var authUserPutCalled = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path == "/auth/v1/user" && request.method == "GET" -> MockResponse().setResponseCode(200)
                        .setBody("""{"id":"user-a","factors":[{"id":"f1","factor_type":"totp","status":"verified"}]}""")
                    request.path == "/rest/v1/rpc/delete_my_account" -> {
                        deleteRpcCalled = true
                        MockResponse().setResponseCode(200).setBody("null")
                    }
                    request.path == "/auth/v1/user" && request.method == "PUT" -> {
                        authUserPutCalled = true
                        MockResponse().setResponseCode(200).setBody("{}")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }

        val repo = createRepository()
        val credRes = repo.updateAccountCredentials("new@ogrin.app", "NewPass123!")
        val delRes = repo.deleteMyAccount()
        val profRes = repo.saveProfileAndDetails(uid, "Alice 2", "alice2", AccountDetails(uid))
        val prefRes = repo.updatePreferences(uid) { it.copy(disappear = 86400) }
        val searchRes = repo.searchContacts(uid, "bob")

        assertTrue(credRes.exceptionOrNull() is MfaRequiredException)
        assertTrue(delRes.exceptionOrNull() is MfaRequiredException)
        assertTrue(profRes.exceptionOrNull() is MfaRequiredException)
        assertTrue(prefRes.exceptionOrNull() is MfaRequiredException)
        assertTrue(searchRes.exceptionOrNull() is MfaRequiredException)
        assertFalse("delete_my_account RPC must not run when aal1 has verified MFA", deleteRpcCalled)
        assertFalse("PUT /auth/v1/user must not run when aal1 has verified MFA", authUserPutCalled)
        assertNotNull("Session must remain intact", sessionStore.getSession())
        assertEquals("Alice", dao.getProfile(uid, uid)?.displayName)
    }

    @Test
    fun `8_sensitive operations succeed with real aal2 JWT and remote deleteMyAccount never calls missing RPC`() = runBlocking {
        val uidA = "user-a"
        val uidB = "user-b"
        val jwtAal2 = makeJwt(sub = uidA, aal = "aal2")
        sessionStore.saveSession(
            UserSession(uidA, "a@ogrin.app", jwtAal2, "rt_aal2", nowEpochSec + 3600, aal = "aal2", isRemote = true, mfaGatePassed = true)
        )
        dao.upsertProfile(ProfileEntity(uidA, uidA, "alice", "Alice", null, "2026-01-01T00:00:00Z"))
        dao.upsertProfile(ProfileEntity(uidB, uidB, "bob", "Bob", null, "2026-01-01T00:00:00Z"))
        dao.upsertMessage(
            MessageEntity(uidA, "mA", "cA", "conv-1", uidA, "Secret A", "2026-01-01T00:00:00Z")
        )
        dao.upsertMessage(
            MessageEntity(uidB, "mB", "cB", "conv-1", uidB, "Secret B", "2026-01-01T00:00:00Z")
        )
        val aMedia = File(context.filesDir, "ogrin_media/avatars/$uidA/avatar.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val bMedia = File(context.filesDir, "ogrin_media/avatars/$uidB/avatar.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(4, 5, 6))
        }

        var deleteRpcCalled = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uidA"}""")
                    "/rest/v1/rpc/delete_my_account" -> {
                        deleteRpcCalled = true
                        MockResponse().setResponseCode(404).setBody("")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }

        val repo = createRepository()
        val credRes = repo.updateAccountCredentials("alice.new@ogrin.app", "NewStrongPass9")
        assertTrue(credRes.isSuccess)
        assertEquals("alice.new@ogrin.app", sessionStore.getSession()?.email)

        val delRes = repo.deleteMyAccount()
        assertFalse("Remote deleteMyAccount must never invoke non-existent delete_my_account RPC", deleteRpcCalled)
        assertTrue(delRes.exceptionOrNull() is UnsupportedOperationException)
        assertNotNull("Remote account & session remain intact when server delete endpoint is unavailable", sessionStore.getSession())
        assertNotNull(dao.getProfile(uidA, uidA))
        assertTrue(aMedia.exists())
        // User B data must remain intact
        assertNotNull(dao.getProfile(uidB, uidB))
        assertEquals(1, dao.getAllNonDeletedMessages(uidB).size)
        assertTrue(bMedia.exists())
    }

    @Test
    fun `9_backend 401 vs insufficient_aal vs 42501 RLS refusal distinction preserves local state`() = runBlocking {
        val uid = "user-a"
        val jwt = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwt, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true, mfaGatePassed = true)
        )
        dao.upsertProfile(ProfileEntity(uid, uid, "alice", "Alice", null, "2026-01-01T00:00:00Z"))
        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:01:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid, isAdmin = true))
        dao.upsertMessage(MessageEntity(uid, "msg-1", "cli-1", "conv-1", uid, "Ne pas effacer", "2026-01-01T00:00:00Z"))

        var mode = "42501"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":[]}""")
                    "/auth/v1/token?grant_type=refresh_token" -> MockResponse().setResponseCode(401).setBody("""{"message":"Token expired"}""")
                    else -> when (mode) {
                        "401" -> MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}""")
                        "aal" -> MockResponse().setResponseCode(403).setBody("""{"error":"insufficient_aal","message":"AAL2 required"}""")
                        else -> MockResponse().setResponseCode(403).setBody("""{"code":"42501","message":"new row violates row-level security policy"}""")
                    }
                }
            }
        }

        val repo = createRepository()
        val delMsg = repo.deleteMessageForEveryone("msg-1", uid)
        val prefRes = repo.updatePreferences(uid) { it.copy(readReceipts = false) }
        val profRes = repo.saveProfileAndDetails(uid, "Changed", "changed", AccountDetails(uid))
        val sendRes = repo.sendTextMessage(uid, "conv-1", "Refused msg")

        assertTrue(delMsg.exceptionOrNull() is PermissionDeniedException)
        assertTrue(prefRes.exceptionOrNull() is PermissionDeniedException)
        assertTrue(profRes.exceptionOrNull() is PermissionDeniedException)
        assertTrue(sendRes.exceptionOrNull() is PermissionDeniedException)
        // Session & local data were NOT wiped/corrupted
        assertNotNull(sessionStore.getSession())
        assertNull(dao.getMessageById(uid, "msg-1")?.deletedAt)
        assertEquals("Ne pas effacer", dao.getMessageById(uid, "msg-1")?.body)
        assertEquals("Alice", dao.getProfile(uid, uid)?.displayName)

        mode = "aal"
        val aalErr = repo.setDisappearSeconds("conv-1", 86400, uid)
        assertTrue(aalErr.exceptionOrNull() is MfaRequiredException)

        mode = "401"
        val authErr = repo.toggleBlock(uid, "user-b", true)
        assertTrue(authErr.exceptionOrNull() is AuthenticationException)
    }

    // =========================================================================
    // 3. ACCOUNT A / B ISOLATION, PENDING MESSAGES, LOCAL MEDIA & MIGRATION
    // =========================================================================

    @Test
    fun `10_account A and B full Room and file isolation across logout, switch, and pending flush`() = runBlocking {
        val uidA = "user-a"
        val uidB = "user-b"
        val jwtA = makeJwt(sub = uidA, aal = "aal1", tag = "jwtA")
        val jwtB = makeJwt(sub = uidB, aal = "aal1", tag = "jwtB")

        // Seed Account A's isolated local state, attachment & PENDING offline message
        sessionStore.saveSession(
            UserSession(uidA, "a@ogrin.app", jwtA, "rt_a", nowEpochSec + 3600, isRemote = true, mfaGatePassed = true)
        )
        dao.upsertProfile(ProfileEntity(uidA, uidA, "alice", "Alice", null, "2026-01-01T00:00:00Z"))
        dao.upsertProfile(ProfileEntity(uidA, "contact-x", "xavier", "Xavier", null, "2026-01-01T00:00:00Z"))
        dao.upsertConversation(ConversationEntity(uidA, "conv-shared-id", "2026-01-01T00:00:00Z", "2026-01-01T00:01:00Z"))
        dao.upsertMembers(
            listOf(
                ConversationMemberEntity(uidA, "conv-shared-id", uidA, isAdmin = true),
                ConversationMemberEntity(uidA, "conv-shared-id", "contact-x", isAdmin = true)
            )
        )
        val aAttachmentFile = File(context.filesDir, "ogrin_media/attachments/conv-shared-id/$uidA/secret.txt").apply {
            parentFile?.mkdirs()
            writeText("CONFIDENTIAL_A_BYTES")
        }
        val aAttachmentUri = aAttachmentFile.toURI().toString()
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uidA,
                id = "msg-a-confirmed",
                clientId = "cli-a-1",
                conversationId = "conv-shared-id",
                senderId = uidA,
                body = "Message secret de A",
                createdAt = "2026-01-01T00:01:00Z",
                attachmentPath = aAttachmentUri,
                attachmentKind = "file",
                attachmentName = "secret.txt",
                attachmentSize = aAttachmentFile.length(),
                sendStatus = MessageSendStatus.CONFIRMED.name
            )
        )
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uidA,
                id = "msg-a-pending",
                clientId = "cli-a-pending",
                conversationId = "conv-shared-id",
                senderId = uidA,
                body = "Message hors ligne de A",
                createdAt = "2026-01-01T00:02:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )
        dao.upsertGrin(
            DailyGrinEntity(
                ownerUserId = uidA,
                id = "grin-a",
                authorId = uidA,
                kind = "text",
                body = "Grin privé de A",
                createdAt = "2026-01-01T00:00:00Z",
                expiresAt = "2099-01-01T00:00:00Z"
            )
        )

        val postedByToken = mutableListOf<Pair<String?, String>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/logout?scope=local" -> MockResponse().setResponseCode(204).setBody("")
                    "/auth/v1/token?grant_type=password" -> {
                        val reqBody = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        val em = reqBody["email"]?.jsonPrimitive?.content
                        if (em == "b@ogrin.app") {
                            MockResponse().setResponseCode(200).setBody(sessionJson(uidB, "b@ogrin.app", jwtB, "rt_b"))
                        } else {
                            MockResponse().setResponseCode(200).setBody(sessionJson(uidA, "a@ogrin.app", jwtA, "rt_a2"))
                        }
                    }
                    "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"user","factors":[]}""")
                    "/rest/v1/messages" -> {
                        postedByToken += request.getHeader("Authorization") to request.body.readUtf8()
                        MockResponse().setResponseCode(201).setBody("[]")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()

        // 1) A logs out: A's Room rows, PENDING message, and attachment must survive!
        repo.signOut()
        assertNull(sessionStore.getSession())
        assertEquals(1, dao.getPendingMessages(uidA).size)
        assertTrue(aAttachmentFile.exists())

        // 2) B logs in: B must see ZERO data from A
        val bSignIn = repo.signIn("b@ogrin.app", "passwordB")
        assertTrue(bSignIn.isSuccess)

        assertTrue(repo.observeChatSummaries(uidB).first().isEmpty())
        assertTrue(repo.observeChatDetail(uidB, "conv-shared-id").first().notFound)
        assertTrue(repo.observeGrinGroups(uidB).first().isEmpty())
        assertTrue(repo.getSentFiles(uidB).isEmpty())
        val bExport = repo.exportPersonalArchiveJson(uidB).getOrThrow()
        assertFalse(bExport.readText().contains("Message secret de A"))
        assertFalse(bExport.readText().contains("Message hors ligne de A"))
        assertFalse(repo.canAccessLocalFile(uidB, aAttachmentUri))
        assertTrue(repo.readAuthorizedAttachmentBytes(uidB, aAttachmentUri).exceptionOrNull() is PermissionDeniedException)

        // 3) Flushing while B is active MUST NOT send or touch A's PENDING message!
        repo.flushPendingMessages()
        assertTrue("B must never send A's pending messages", postedByToken.isEmpty())
        assertEquals("PENDING", dao.getMessageById(uidA, "msg-a-pending")?.sendStatus)

        // Attempt to retry A's message under B's scope must do nothing
        repo.retrySendMessage("msg-a-pending", uidB)
        assertTrue(postedByToken.isEmpty())
        assertEquals("PENDING", dao.getMessageById(uidA, "msg-a-pending")?.sendStatus)

        // 4) B logs out and A logs back in: A regains all own data and flushes A's PENDING message
        repo.signOut()
        val aSignIn = repo.signIn("a@ogrin.app", "passwordA")
        assertTrue(aSignIn.isSuccess)

        val aChats = repo.observeChatSummaries(uidA).first()
        assertEquals(1, aChats.size)
        val aDetail = repo.observeChatDetail(uidA, "conv-shared-id").first()
        assertEquals(2, aDetail.messages.size)
        assertEquals(1, repo.observeGrinGroups(uidA).first().size)
        val readA = repo.readAuthorizedAttachmentBytes(uidA, aAttachmentUri)
        assertEquals("CONFIDENTIAL_A_BYTES", String(readA.getOrThrow()))

        repo.flushPendingMessages()
        assertEquals(1, postedByToken.size)
        assertEquals("Bearer $jwtA", postedByToken.first().first)
        assertTrue(postedByToken.first().second.contains("cli-a-pending"))
        assertEquals("CONFIRMED", dao.getMessageById(uidA, "msg-a-pending")?.sendStatus)
    }

    @Test
    fun `11_interrupted session switch mid-flush never sends A pending messages under B`() = runBlocking {
        val uidA = "user-a"
        val uidB = "user-b"
        val jwtB = makeJwt(sub = uidB, aal = "aal1", tag = "jwtB")

        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uidA,
                id = "msg-a-pending",
                clientId = "cli-a",
                conversationId = "conv-1",
                senderId = uidA,
                body = "Pending A",
                createdAt = "2026-01-01T00:00:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )

        // Simulate abrupt session overwrite (e.g. crash/interrupted switch directly to B)
        sessionStore.saveSession(
            UserSession(uidB, "b@ogrin.app", jwtB, "rt_b", nowEpochSec + 3600, isRemote = true, mfaGatePassed = true)
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody("[]")
            }
        }

        val repo = createRepository()
        repo.flushPendingMessages()

        // No /rest/v1/messages call should be emitted when B flushes
        val recordedPaths = (0 until server.requestCount).map { server.takeRequest().path }
        assertFalse(recordedPaths.any { it == "/rest/v1/messages" })
        assertEquals("PENDING", dao.getMessageById(uidA, "msg-a-pending")?.sendStatus)
    }

    @Test
    fun `12_room MIGRATION_1_2 preserves existing v1 pending messages and isolates under ownerUserId`(): Unit = runBlocking {
        val dbName = "migration_step2_test.db"
        context.deleteDatabase(dbName)

        // Build complete SQLite v1 schema before MIGRATION_1_2 -> MIGRATION_2_3
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `profiles` (`id` TEXT NOT NULL, `username` TEXT NOT NULL, `displayName` TEXT NOT NULL, `avatarUrl` TEXT, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `account_details` (`userId` TEXT NOT NULL, `firstName` TEXT NOT NULL, `lastName` TEXT NOT NULL, `phone` TEXT NOT NULL, `bio` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `conversations` (`id` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `lastMessageAt` TEXT NOT NULL, `messagesLocked` INTEGER NOT NULL, `disappearSeconds` INTEGER NOT NULL, `isGroup` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_members` (`conversationId` TEXT NOT NULL, `userId` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `lastReadAt` TEXT NOT NULL, PRIMARY KEY(`conversationId`, `userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_preferences` (`userId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `archived` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `muted` INTEGER NOT NULL, PRIMARY KEY(`userId`, `conversationId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `messages` (`id` TEXT NOT NULL, `clientId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `senderId` TEXT NOT NULL, `body` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `attachmentPath` TEXT, `attachmentKind` TEXT, `attachmentName` TEXT, `attachmentSize` INTEGER, `viewOnce` INTEGER NOT NULL, `kind` TEXT NOT NULL, `deletedAt` TEXT, `expiresAt` TEXT, `sendStatus` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `message_reactions` (`messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `emoji` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`messageId`, `userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `message_views` (`messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `viewedAt` TEXT NOT NULL, PRIMARY KEY(`messageId`, `userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `message_hidden` (`messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `hiddenAt` TEXT NOT NULL, PRIMARY KEY(`messageId`, `userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `notification_reads` (`userId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `readAt` TEXT NOT NULL, `markedUnread` INTEGER NOT NULL, PRIMARY KEY(`userId`, `conversationId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `daily_grins` (`id` TEXT NOT NULL, `authorId` TEXT NOT NULL, `kind` TEXT NOT NULL, `mediaPath` TEXT, `body` TEXT NOT NULL, `bg` TEXT NOT NULL, `textColor` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `expiresAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `grin_views` (`grinId` TEXT NOT NULL, `viewerId` TEXT NOT NULL, `viewedAt` TEXT NOT NULL, PRIMARY KEY(`grinId`, `viewerId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `grin_reactions` (`id` TEXT NOT NULL, `grinId` TEXT NOT NULL, `userId` TEXT NOT NULL, `emoji` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `grin_privacy` (`userId` TEXT NOT NULL, `mode` TEXT NOT NULL, `userIdsJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `user_blocks` (`blockerId` TEXT NOT NULL, `blockedId` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`blockerId`, `blockedId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `user_reports` (`id` TEXT NOT NULL, `reporterId` TEXT NOT NULL, `reportedId` TEXT NOT NULL, `conversationId` TEXT, `reason` TEXT NOT NULL, `details` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `support_requests` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `subject` TEXT NOT NULL, `details` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `personal_archives` (`userId` TEXT NOT NULL, `archiveJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `user_preferences` (`userId` TEXT NOT NULL, `preferencesJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `local_credentials` (`email` TEXT NOT NULL, `userId` TEXT NOT NULL, `passwordHash` TEXT NOT NULL, PRIMARY KEY(`email`))")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val v1Db = v1Helper.writableDatabase
        v1Db.execSQL("INSERT INTO `profiles` VALUES ('user-a', 'alice', 'Alice', NULL, '2026-01-01T00:00:00Z')")
        v1Db.execSQL("INSERT INTO `conversations` VALUES ('conv-1', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
        v1Db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-1', 'user-a', 1, '2026-01-01T00:00:00Z')")
        v1Db.execSQL(
            "INSERT INTO `messages` VALUES ('msg-v1', 'cli-v1', 'conv-1', 'user-a', 'Pending avant migration', '2026-01-01T00:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'PENDING')"
        )
        v1Db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-v1', 'user-a', 'text', NULL, 'Grin v1', '#FF5A1F', '#FFFFFF', '2026-01-01T00:00:00Z', '2099-01-01T00:00:00Z')")
        v1Db.execSQL("INSERT INTO `user_blocks` VALUES ('user-a', 'user-z', '2026-01-01T00:00:00Z')")
        v1Helper.close()

        val migratedRoomDb = Room.databaseBuilder(context, OGrinDatabase::class.java, dbName)
            .addMigrations(OGrinDatabase.MIGRATION_1_2, OGrinDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedDao = migratedRoomDb.dao()
            val pendingA = migratedDao.getPendingMessages("user-a")
            assertEquals(1, pendingA.size)
            assertEquals("msg-v1", pendingA.first().id)
            assertEquals("Pending avant migration", pendingA.first().body)
            assertEquals("user-a", pendingA.first().ownerUserId)

            assertTrue(migratedDao.getPendingMessages("user-b").isEmpty())
            assertTrue(migratedDao.getAllNonDeletedMessages("user-b").isEmpty())
            assertNotNull(migratedDao.getProfile("user-a", "user-a"))
            assertNull(migratedDao.getProfile("user-b", "user-a"))
        } finally {
            migratedRoomDb.close()
        }
        Unit
    }

    // =========================================================================
    // 4. ÉTAPE 2C — FULL SENSITIVE MFA COVERAGE & POST-REFRESH DOWNGRADE GUARD
    // =========================================================================

    @Test
    fun `13_all conversation, grin, block and preference sensitive operations require AAL2 when MFA enrolled`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true, mfaGatePassed = false)
        )
        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid, isAdmin = true))
        dao.upsertGrin(
            DailyGrinEntity(uid, "grin-1", uid, "text", body = "Hi", createdAt = "2026-01-01T00:00:00Z", expiresAt = "2099-01-01T00:00:00Z")
        )

        var sensitiveCalled = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/user" -> MockResponse().setResponseCode(200)
                        .setBody("""{"id":"$uid","factors":[{"id":"f1","factor_type":"totp","status":"verified"}]}""")
                    else -> {
                        sensitiveCalled = true
                        MockResponse().setResponseCode(200).setBody("[]")
                    }
                }
            }
        }

        val repo = createRepository()
        assertTrue(repo.setMessagesLocked(uid, "conv-1", true).exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.setDisappearSeconds("conv-1", 86400, uid).exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.toggleBlock(uid, "user-b", true).exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.deleteGrin("grin-1", uid).exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.saveGrinPrivacy(uid, GrinPrivacySettings("only", listOf("user-b"))).exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.toggleConversationPreference(uid, "conv-1", "pinned").exceptionOrNull() is MfaRequiredException)
        assertTrue(repo.searchContacts(uid, "bob").exceptionOrNull() is MfaRequiredException)
        assertFalse("No sensitive REST/RPC call may leave client at AAL1 when MFA is enrolled", sensitiveCalled)
    }

    @Test
    fun `14_post refresh AAL downgrade from aal2 to aal1 aborts sensitive request cleanly`() = runBlocking {
        val uid = "user-a"
        // Session has an expiring aal2 JWT that forces proactive refresh
        val expiringAal2 = makeJwt(sub = uid, aal = "aal2", exp = nowEpochSec + 10, tag = "expiring_aal2")
        val downgradedAal1 = makeJwt(sub = uid, aal = "aal1", exp = nowEpochSec + 3600, tag = "downgraded_aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", expiringAal2, "rt_1", nowEpochSec + 10, aal = "aal2", isRemote = true, mfaGatePassed = true)
        )
        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid, isAdmin = true))

        var sensitiveCalledAfterDowngrade = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/user" -> MockResponse().setResponseCode(200)
                        .setBody("""{"id":"$uid","factors":[{"id":"f1","factor_type":"totp","status":"verified"}]}""")
                    "/auth/v1/token?grant_type=refresh_token" -> MockResponse().setResponseCode(200)
                        .setBody(sessionJson(uid, "a@ogrin.app", downgradedAal1, "rt_2_aal1"))
                    else -> {
                        sensitiveCalledAfterDowngrade = true
                        MockResponse().setResponseCode(200).setBody("[]")
                    }
                }
            }
        }

        val repo = createRepository()
        val res = repo.setMessagesLocked(uid, "conv-1", true)
        assertTrue(res.exceptionOrNull() is MfaRequiredException)
        assertFalse("Sensitive RPC must be aborted when refresh downgrades aal2 to aal1", sensitiveCalledAfterDowngrade)
        assertEquals("aal1", sessionStore.getSession()?.aal)
        assertFalse(sessionStore.getSession()?.mfaGatePassed ?: true)
    }

    @Test
    fun `15_offline remote updatePreferences, toggleConversationPreference and assurance check never bypass server`() = runBlocking {
        val uid = "user-a"
        val jwtAal1 = makeJwt(sub = uid, aal = "aal1")
        sessionStore.saveSession(
            UserSession(uid, "a@ogrin.app", jwtAal1, "rt_1", nowEpochSec + 3600, aal = "aal1", isRemote = true, mfaGatePassed = true)
        )

        val repo = createRepository(online = { false })
        val eval = repo.evaluateAssuranceState()
        assertEquals(AssuranceStatus.UNAVAILABLE, eval.status)

        val prefRes = repo.updatePreferences(uid) { it.copy(notifications = false) }
        val convPrefRes = repo.toggleConversationPreference(uid, "conv-1", "archived")
        val searchRes = repo.searchContacts(uid, "amina")

        assertTrue(prefRes.isFailure)
        assertTrue(convPrefRes.isFailure)
        assertTrue(searchRes.isFailure)
        assertNull(dao.getUserPreferences(uid))
        assertNull(dao.getConversationPreference(uid, "conv-1"))
    }
}
