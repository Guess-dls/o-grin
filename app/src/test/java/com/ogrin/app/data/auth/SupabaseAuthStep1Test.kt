package com.ogrin.app.data.auth

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.ConversationEntity
import com.ogrin.app.data.local.ConversationMemberEntity
import com.ogrin.app.data.local.MessageEntity
import com.ogrin.app.data.local.OGrinDao
import com.ogrin.app.data.local.OGrinDatabase
import com.ogrin.app.data.local.SessionPreferencesStore
import com.ogrin.app.data.model.UserSession
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SupabaseAuthStep1Test {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val publishableKey = "sb_publishable_test_key_12345"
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
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = runBlocking {
        sessionStore.saveSession(null)
        db.close()
        server.shutdown()
    }

    private fun createClient(clockSec: () -> Long = { nowEpochSec }): SupabaseRestClient {
        val directHttp = okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY)
            .build()
        return SupabaseRestClient(
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
            publishableKey = publishableKey,
            clockSeconds = clockSec,
            httpClient = directHttp
        )
    }

    private fun createRepository(client: SupabaseRestClient = createClient()): OGrinRepository {
        return OGrinRepository(
            context = context,
            dao = dao,
            sessionStore = sessionStore,
            supabase = client,
            isOnlineOverride = { true }
        )
    }

    private fun makeJwt(
        sub: String = "user-uuid-1",
        exp: Long = nowEpochSec + 3600,
        aal: String = "aal1",
        tag: String = "v1"
    ): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":$exp,"aal":"$aal","tag":"$tag"}""".toByteArray())
        return "$header.$payload.sig_$tag"
    }

    private fun authSuccessJson(
        accessToken: String,
        refreshToken: String,
        expiresAt: Long,
        userId: String = "user-uuid-1",
        email: String = "user@example.com"
    ): String {
        return """
            {
              "access_token": "$accessToken",
              "token_type": "bearer",
              "expires_in": ${expiresAt - nowEpochSec},
              "expires_at": $expiresAt,
              "refresh_token": "$refreshToken",
              "user": {
                "id": "$userId",
                "email": "$email"
              }
            }
        """.trimIndent()
    }

    private suspend fun seedPendingMessage(
        userId: String = "user-uuid-1",
        messageId: String = "local-msg-1",
        clientId: String = "client-uuid-1"
    ) {
        dao.upsertConversation(
            ConversationEntity(
                ownerUserId = userId,
                id = "conv-1",
                createdAt = "2026-01-01T00:00:00Z",
                lastMessageAt = "2026-01-01T00:00:00Z"
            )
        )
        dao.upsertMember(
            ConversationMemberEntity(
                ownerUserId = userId,
                conversationId = "conv-1",
                userId = userId
            )
        )
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = userId,
                id = messageId,
                clientId = clientId,
                conversationId = "conv-1",
                senderId = userId,
                body = "Message hors ligne en attente",
                createdAt = "2026-01-01T00:00:00Z",
                sendStatus = "PENDING"
            )
        )
    }

    @Test
    fun `1_signIn without prior JWT sends only apikey and no Authorization header`() = runBlocking {
        val jwt = makeJwt(exp = nowEpochSec + 3600, aal = "aal1", tag = "signin")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/token?grant_type=password" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(authSuccessJson(jwt, "rt_initial", nowEpochSec + 3600))
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        val result = repo.signIn("User@Example.com", "secret123")
        assertTrue(result.isSuccess)

        val loginReq = server.takeRequest()
        assertEquals("/auth/v1/token?grant_type=password", loginReq.path)
        assertEquals(publishableKey, loginReq.getHeader("apikey"))
        assertNull("SignIn must not send Authorization header", loginReq.getHeader("Authorization"))

        val factorsReq = server.takeRequest()
        assertEquals("/auth/v1/user", factorsReq.path)
        assertEquals(publishableKey, factorsReq.getHeader("apikey"))
        assertEquals("Bearer $jwt", factorsReq.getHeader("Authorization"))

        val profileReq = server.takeRequest()
        assertEquals("/rest/v1/profiles?id=eq.user-uuid-1&select=*", profileReq.path)
        assertEquals(publishableKey, profileReq.getHeader("apikey"))
        assertEquals("Bearer $jwt", profileReq.getHeader("Authorization"))

        val saved = sessionStore.getSession()
        assertNotNull(saved)
        assertEquals(jwt, saved!!.accessToken)
        assertEquals("rt_initial", saved.refreshToken)
        assertEquals(nowEpochSec + 3600, saved.expiresAtEpochSec)
        assertEquals("aal1", saved.aal)
    }

    @Test
    fun `2_authenticated requests use distinct apikey and user JWT and never fallback to publishableKey`() = runBlocking {
        val client = createClient()

        // Blank / null JWT must fail locally without issuing any HTTP call
        val noJwtGet = client.restGet("profiles?select=*", null)
        val blankJwtPost = client.restPost("profiles", buildJsonObject { put("id", "1") }, "   ")
        val blankJwtRpc = client.rpc("start_direct_conversation", buildJsonObject {}, "")
        val blankJwtUpload = client.uploadStorageObject("avatars", "a.jpg", byteArrayOf(1, 2), "image/jpeg", null)

        assertFalse(noJwtGet.success)
        assertEquals(401, noJwtGet.statusCode)
        assertFalse(blankJwtPost.success)
        assertEquals(401, blankJwtPost.statusCode)
        assertFalse(blankJwtRpc.success)
        assertEquals(401, blankJwtRpc.statusCode)
        assertFalse(blankJwtUpload.success)
        assertEquals(401, blankJwtUpload.statusCode)
        assertEquals(0, server.requestCount)

        // Valid JWT sends distinct apikey and Authorization: Bearer <jwt>, preserving headers
        val userJwt = makeJwt(tag = "distinct")
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
        }

        val getRes = client.restGet("conversations?select=id", userJwt)
        val postRes = client.restPost("messages", buildJsonObject { put("body", "hi") }, userJwt, prefer = "return=representation")
        val uploadRes = client.uploadStorageObject("chat-attachments", "conv/msg.jpg", byteArrayOf(7, 8), "image/jpeg", userJwt)

        assertTrue(getRes.success)
        assertTrue(postRes.success)
        assertTrue(uploadRes.success)

        val r1 = server.takeRequest()
        assertEquals(publishableKey, r1.getHeader("apikey"))
        assertEquals("Bearer $userJwt", r1.getHeader("Authorization"))
        assertEquals("application/json", r1.getHeader("Accept"))

        val r2 = server.takeRequest()
        assertEquals(publishableKey, r2.getHeader("apikey"))
        assertEquals("Bearer $userJwt", r2.getHeader("Authorization"))
        assertEquals("return=representation", r2.getHeader("Prefer"))
        assertTrue(r2.getHeader("Content-Type")?.startsWith("application/json") == true)

        val r3 = server.takeRequest()
        assertEquals(publishableKey, r3.getHeader("apikey"))
        assertEquals("Bearer $userJwt", r3.getHeader("Authorization"))
        assertEquals("image/jpeg", r3.getHeader("Content-Type"))
    }

    @Test
    fun `3_valid session makes no unnecessary refresh call`() = runBlocking {
        val validJwt = makeJwt(exp = nowEpochSec + 3600, tag = "valid")
        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = validJwt,
                refreshToken = "rt_valid",
                expiresAtEpochSec = nowEpochSec + 3600,
                aal = "aal1",
                isRemote = true
            )
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""[{"id":"user-uuid-1"}]"""))

        val client = createClient()
        val repo = createRepository(client)
        val res = repo.executeAuthenticated { token -> client.restGet("profiles?select=id", token) }

        assertTrue(res.success)
        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("/rest/v1/profiles?select=id", req.path)
        assertEquals("Bearer $validJwt", req.getHeader("Authorization"))
    }

    @Test
    fun `4_session expiring within 60s triggers proactive refresh and rotates refresh token`() = runBlocking {
        val nearExpiryJwt = makeJwt(exp = nowEpochSec + 30, tag = "expiring")
        val freshJwt = makeJwt(exp = nowEpochSec + 3600, aal = "aal2", tag = "fresh")

        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = nearExpiryJwt,
                refreshToken = "rt_old",
                expiresAtEpochSec = nowEpochSec + 30,
                aal = "aal1",
                isRemote = true
            )
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(authSuccessJson(freshJwt, "rt_rotated", nowEpochSec + 3600))
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""[{"ok":true}]"""))

        val client = createClient()
        val repo = createRepository(client)
        val res = repo.executeAuthenticated { token -> client.restGet("profiles?select=id", token) }

        assertTrue(res.success)
        assertEquals(2, server.requestCount)

        val refreshReq = server.takeRequest()
        assertEquals("/auth/v1/token?grant_type=refresh_token", refreshReq.path)
        assertEquals(publishableKey, refreshReq.getHeader("apikey"))
        assertNull("Refresh token request must not carry Authorization header", refreshReq.getHeader("Authorization"))
        val refreshBody = json.parseToJsonElement(refreshReq.body.readUtf8()).jsonObject
        assertEquals("rt_old", refreshBody["refresh_token"]?.jsonPrimitive?.content)

        val apiReq = server.takeRequest()
        assertEquals("/rest/v1/profiles?select=id", apiReq.path)
        assertEquals("Bearer $freshJwt", apiReq.getHeader("Authorization"))

        val updated = sessionStore.getSession()
        assertNotNull(updated)
        assertEquals(freshJwt, updated!!.accessToken)
        assertEquals("rt_rotated", updated.refreshToken)
        assertEquals("aal2", updated.aal)
    }

    @Test
    fun `5_two simultaneous requests perform only one proactive refresh`() = runBlocking {
        val nearExpiryJwt = makeJwt(exp = nowEpochSec + 20, tag = "expiring")
        val freshJwt = makeJwt(exp = nowEpochSec + 3600, tag = "fresh_once")

        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = nearExpiryJwt,
                refreshToken = "rt_1",
                expiresAtEpochSec = nowEpochSec + 20,
                aal = "aal1",
                isRemote = true
            )
        )

        val refreshCalls = AtomicInteger(0)
        val seenRefreshTokens = mutableListOf<String>()
        val restAuthHeaders = mutableListOf<String?>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/token?grant_type=refresh_token" -> {
                        val count = refreshCalls.incrementAndGet()
                        val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        synchronized(seenRefreshTokens) {
                            seenRefreshTokens += body["refresh_token"]?.jsonPrimitive?.content.orEmpty()
                        }
                        Thread.sleep(60)
                        if (count == 1) {
                            MockResponse().setResponseCode(200)
                                .setBody(authSuccessJson(freshJwt, "rt_2", nowEpochSec + 3600))
                        } else {
                            MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""")
                        }
                    }
                    else -> {
                        synchronized(restAuthHeaders) {
                            restAuthHeaders += request.getHeader("Authorization")
                        }
                        MockResponse().setResponseCode(200).setBody("[]")
                    }
                }
            }
        }

        val client = createClient()
        val repo = createRepository(client)

        val results = listOf(
            async(Dispatchers.IO) { repo.executeAuthenticated { client.restGet("profiles?id=1", it) } },
            async(Dispatchers.IO) { repo.executeAuthenticated { client.restGet("conversations?id=2", it) } }
        ).awaitAll()

        assertTrue(results.all { it.success })
        assertEquals("Concurrent proactive refresh must happen only once", 1, refreshCalls.get())
        assertEquals(listOf("rt_1"), seenRefreshTokens)
        assertEquals(listOf("Bearer $freshJwt", "Bearer $freshJwt"), restAuthHeaders)
        assertEquals("rt_2", sessionStore.getSession()?.refreshToken)
    }

    @Test
    fun `5b_two simultaneous 401 responses trigger only one refresh and never reuse old refresh token`() = runBlocking {
        val oldJwt = makeJwt(exp = nowEpochSec + 3600, tag = "revoked_early")
        val freshJwt = makeJwt(exp = nowEpochSec + 7200, tag = "fresh_after_401")

        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = oldJwt,
                refreshToken = "rt_1",
                expiresAtEpochSec = nowEpochSec + 3600,
                aal = "aal1",
                isRemote = true
            )
        )

        val refreshCalls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/token?grant_type=refresh_token" -> {
                        val count = refreshCalls.incrementAndGet()
                        Thread.sleep(60)
                        if (count == 1) {
                            MockResponse().setResponseCode(200)
                                .setBody(authSuccessJson(freshJwt, "rt_2", nowEpochSec + 7200))
                        } else {
                            MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""")
                        }
                    }
                    else -> {
                        val auth = request.getHeader("Authorization")
                        if (auth == "Bearer $freshJwt") {
                            MockResponse().setResponseCode(200).setBody("[]")
                        } else {
                            MockResponse().setResponseCode(401).setBody("""{"message":"JWT expired"}""")
                        }
                    }
                }
            }
        }

        val client = createClient()
        val repo = createRepository(client)

        val results = listOf(
            async(Dispatchers.IO) { repo.executeAuthenticated { client.restGet("profiles", it) } },
            async(Dispatchers.IO) { repo.executeAuthenticated { client.restGet("messages", it) } }
        ).awaitAll()

        assertTrue(results.all { it.success })
        assertEquals("Simultaneous 401 must trigger exactly 1 refresh", 1, refreshCalls.get())
        assertEquals("rt_2", sessionStore.getSession()?.refreshToken)
    }

    @Test
    fun `6_http 401 triggers single refresh and single replay without infinite loop`() = runBlocking {
        val oldJwt = makeJwt(exp = nowEpochSec + 3600, tag = "old401")
        val freshJwt = makeJwt(exp = nowEpochSec + 3600, tag = "still_401")

        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = oldJwt,
                refreshToken = "rt_1",
                expiresAtEpochSec = nowEpochSec + 3600,
                aal = "aal1",
                isRemote = true
            )
        )

        val refreshCalls = AtomicInteger(0)
        val restCalls = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/auth/v1/token?grant_type=refresh_token" -> {
                        refreshCalls.incrementAndGet()
                        MockResponse().setResponseCode(200)
                            .setBody(authSuccessJson(freshJwt, "rt_2", nowEpochSec + 3600))
                    }
                    else -> {
                        restCalls.incrementAndGet()
                        MockResponse().setResponseCode(401).setBody("""{"message":"Unauthorized"}""")
                    }
                }
            }
        }

        val client = createClient()
        val repo = createRepository(client)
        val res = repo.executeAuthenticated { client.restGet("profiles", it) }

        assertFalse(res.success)
        assertEquals(401, res.statusCode)
        assertEquals("Should only refresh once on persistent 401", 1, refreshCalls.get())
        assertEquals("Should replay request exactly once (2 REST calls total)", 2, restCalls.get())
        assertEquals(freshJwt, sessionStore.getSession()?.accessToken)
    }

    @Test
    fun `7_network error or 5xx during refresh preserves session and Room pending messages`() = runBlocking {
        val nearExpiryJwt = makeJwt(exp = nowEpochSec + 10, tag = "expiring_net")
        val initialSession = UserSession(
            userId = "user-uuid-1",
            email = "user@example.com",
            accessToken = nearExpiryJwt,
            refreshToken = "rt_keep",
            expiresAtEpochSec = nowEpochSec + 10,
            aal = "aal1",
            isRemote = true
        )
        sessionStore.saveSession(initialSession)
        seedPendingMessage()

        // Subcase A: temporary 503 server error
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"message":"Service Unavailable"}"""))
        val client = createClient()
        val repo = createRepository(client)
        val res503 = repo.executeAuthenticated { client.restGet("profiles", it) }

        assertFalse(res503.success)
        assertEquals(503, res503.statusCode)
        assertEquals(initialSession, sessionStore.getSession())
        assertEquals(1, dao.getPendingMessages("user-uuid-1").size)
        assertEquals("PENDING", dao.getPendingMessages("user-uuid-1").first().sendStatus)

        // Subcase B: real socket connection failure (server unreachable / network drop)
        val offlineServer = MockWebServer()
        offlineServer.start()
        val offlineUrl = offlineServer.url("/").toString().trimEnd('/')
        offlineServer.shutdown()
        val offlineClient = SupabaseRestClient(
            rawBaseUrl = offlineUrl,
            publishableKey = publishableKey,
            clockSeconds = { nowEpochSec },
            httpClient = okhttp3.OkHttpClient.Builder()
                .proxy(java.net.Proxy.NO_PROXY)
                .retryOnConnectionFailure(false)
                .build()
        )
        val offlineRepo = createRepository(offlineClient)
        val resNet = offlineRepo.executeAuthenticated { offlineClient.restGet("profiles", it) }

        assertFalse(resNet.success)
        assertEquals("Unexpected error: ${resNet.errorMessage}", 0, resNet.statusCode)
        assertEquals("Session must remain intact after network failure", initialSession, sessionStore.getSession())
        val pendingAfter = dao.getPendingMessages("user-uuid-1")
        assertEquals(1, pendingAfter.size)
        assertEquals("local-msg-1", pendingAfter.first().id)
        assertEquals("PENDING", pendingAfter.first().sendStatus)
    }

    @Test
    fun `8_definitive invalid refresh token clears session cleanly while preserving Room pending messages`() = runBlocking {
        val nearExpiryJwt = makeJwt(exp = nowEpochSec + 5, tag = "expiring_revoked")
        sessionStore.saveSession(
            UserSession(
                userId = "user-uuid-1",
                email = "user@example.com",
                accessToken = nearExpiryJwt,
                refreshToken = "rt_revoked",
                expiresAtEpochSec = nowEpochSec + 5,
                aal = "aal1",
                isRemote = true
            )
        )
        seedPendingMessage()

        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":"invalid_grant","error_description":"Invalid Refresh Token: Already Used"}""")
        )

        val client = createClient()
        val repo = createRepository(client)
        val res = repo.executeAuthenticated { client.restGet("profiles", it) }

        assertFalse(res.success)
        assertEquals(401, res.statusCode)
        assertNull("Definitive invalid_grant must clear session", sessionStore.getSession())

        val pending = dao.getPendingMessages("user-uuid-1")
        assertEquals("Pending offline messages in Room must remain intact", 1, pending.size)
        assertEquals("local-msg-1", pending.first().id)
        assertEquals("client-uuid-1", pending.first().clientId)
        assertEquals("PENDING", pending.first().sendStatus)
    }
}
