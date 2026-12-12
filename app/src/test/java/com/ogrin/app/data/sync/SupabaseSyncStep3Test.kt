package com.ogrin.app.data.sync

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.MessageSendStatus
import com.ogrin.app.data.model.UserSession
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
class SupabaseSyncStep3Test {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val publishableKey = "sb_publishable_step3_key"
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
        Unit
    }

    private fun makeJwt(sub: String = "user-a", aal: String = "aal1"): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":${nowEpochSec + 3600},"aal":"$aal"}""".toByteArray())
        return "$header.$payload.sig"
    }

    private fun createClient(): SupabaseRestClient {
        val directHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .build()
        return SupabaseRestClient(
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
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

    @Test
    fun `1_syncFromRemote populates all 17 tables isolated per ownerUserId`() = runBlocking {
        val uid = "user-a"
        val partnerId = "user-b"
        val blockedId = "user-c"
        val viewerId = "user-d"
        val session = UserSession(
            userId = uid,
            email = "a@example.com",
            accessToken = makeJwt(uid),
            refreshToken = "rt-a",
            expiresAtEpochSec = nowEpochSec + 3600,
            aal = "aal1",
            isRemote = true,
            mfaGatePassed = true
        )
        sessionStore.saveSession(session)

        dao.upsertProfile(ProfileEntity("other-owner", "other-owner", "other", "Other User", null, "2026-01-01T00:00:00Z"))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/rest/v1/profiles?id=eq.$uid") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"$uid","username":"alice","display_name":"Alice A","avatar_url":"$uid/av.jpg","created_at":"2026-01-01T00:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/account_details") -> MockResponse().setResponseCode(200).setBody(
                        """[{"user_id":"$uid","first_name":"Alice","last_name":"Martin","phone":"+336000000","bio":"Salut"}]"""
                    )
                    p.startsWith("/rest/v1/user_preferences") -> MockResponse().setResponseCode(200).setBody(
                        """[{"user_id":"$uid","preferences":{"translation":true,"language":"en","outgoingLanguage":"fr","disappear":3600,"wallpaper":"peach"},"updated_at":"2026-01-02T00:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/conversations?") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"conv-1","created_at":"2026-01-01T00:00:00Z","last_message_at":"2026-02-01T10:00:00Z","messages_locked":true,"disappear_seconds":86400,"is_group":false}]"""
                    )
                    p.startsWith("/rest/v1/conversation_members") -> MockResponse().setResponseCode(200).setBody(
                        """[
                            {"conversation_id":"conv-1","user_id":"$uid","is_admin":true,"last_read_at":"2026-02-01T09:00:00Z"},
                            {"conversation_id":"conv-1","user_id":"$partnerId","is_admin":true,"last_read_at":"2026-02-01T09:30:00Z"}
                        ]"""
                    )
                    p.startsWith("/rest/v1/conversation_preferences") -> MockResponse().setResponseCode(200).setBody(
                        """[{"user_id":"$uid","conversation_id":"conv-1","archived":false,"pinned":true,"muted":true}]"""
                    )
                    p.startsWith("/rest/v1/messages?") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"srv-msg-1","client_id":"cli-1","conversation_id":"conv-1","sender_id":"$partnerId","body":"Bonjour Alice","created_at":"2026-02-01T10:00:00Z","view_once":false,"kind":"user"}]"""
                    )
                    p.startsWith("/rest/v1/message_reactions") -> MockResponse().setResponseCode(200).setBody(
                        """[{"message_id":"srv-msg-1","user_id":"$uid","emoji":"❤️","created_at":"2026-02-01T10:01:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/message_views") -> MockResponse().setResponseCode(200).setBody(
                        """[{"message_id":"srv-msg-1","user_id":"$uid","viewed_at":"2026-02-01T10:02:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/message_hidden") -> MockResponse().setResponseCode(200).setBody(
                        """[{"message_id":"srv-msg-hidden","user_id":"$uid","hidden_at":"2026-02-01T10:03:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/notification_reads") -> MockResponse().setResponseCode(200).setBody(
                        """[{"user_id":"$uid","conversation_id":"conv-1","read_at":"2026-02-01T09:00:00Z","marked_unread":false}]"""
                    )
                    p.startsWith("/rest/v1/daily_grins") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"srv-grin-1","author_id":"$partnerId","kind":"text","body":"Grin distant","bg":"#FF5A1F","text_color":"#FFFFFF","created_at":"2026-02-01T08:00:00Z","expires_at":"2099-02-02T08:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/grin_views") -> MockResponse().setResponseCode(200).setBody(
                        """[{"grin_id":"srv-grin-1","viewer_id":"$viewerId","viewed_at":"2026-02-01T08:10:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/grin_reactions") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"srv-gr-1","grin_id":"srv-grin-1","user_id":"$viewerId","emoji":"🔥","created_at":"2026-02-01T08:11:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/grin_privacy") -> MockResponse().setResponseCode(200).setBody(
                        """[{"user_id":"$uid","mode":"except","user_ids":["$blockedId"],"updated_at":"2026-02-01T07:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/user_blocks") -> MockResponse().setResponseCode(200).setBody(
                        """[{"blocker_id":"$uid","blocked_id":"$blockedId","created_at":"2026-01-15T00:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/profiles?id=in.") -> MockResponse().setResponseCode(200).setBody(
                        """[
                            {"id":"$partnerId","username":"bob","display_name":"Bob","avatar_url":null,"created_at":"2026-01-01T00:00:00Z"},
                            {"id":"$viewerId","username":"dina","display_name":"Dina","avatar_url":null,"created_at":"2026-01-01T00:00:00Z"},
                            {"id":"$blockedId","username":"charlie","display_name":"Charlie","avatar_url":null,"created_at":"2026-01-01T00:00:00Z"}
                        ]"""
                    )
                    else -> MockResponse().setResponseCode(404).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        val syncRes = repo.syncFromRemote(session)
        assertTrue(syncRes.isSuccess)

        assertEquals("Alice A", dao.getProfile(uid, uid)?.displayName)
        assertEquals("Bob", dao.getProfile(uid, partnerId)?.displayName)
        assertEquals("Dina", dao.getProfile(uid, viewerId)?.displayName)
        assertEquals("Martin", dao.getAccountDetails(uid)?.lastName)
        val prefs = repo.observePreferences(uid).first()
        assertTrue(prefs.translation)
        assertEquals("peach", prefs.wallpaper)
        assertEquals(3600, prefs.disappear)

        val conv = dao.getConversation(uid, "conv-1")
        assertNotNull(conv)
        assertTrue(conv!!.messagesLocked)
        assertEquals(86400, conv.disappearSeconds)
        assertEquals(2, dao.getMembersForConversation(uid, "conv-1").size)
        assertTrue(dao.getConversationPreference(uid, "conv-1")?.pinned == true)

        val msgs = dao.observeMessagesForConversation(uid, "conv-1").first()
        assertEquals(1, msgs.size)
        assertEquals("srv-msg-1", msgs.first().id)
        assertEquals(MessageSendStatus.CONFIRMED.name, msgs.first().sendStatus)

        assertEquals("❤️", dao.observeReactionsForConversation(uid, "conv-1").first().firstOrNull()?.emoji)
        assertEquals(1, dao.observeViewsForConversation(uid, "conv-1").first().size)
        assertTrue(dao.observeHiddenMessages(uid).first().any { it.messageId == "srv-msg-hidden" })
        assertEquals(1, dao.observeNotificationReads(uid).first().size)

        val grins = dao.getAllGrins(uid)
        assertEquals(1, grins.size)
        assertEquals("srv-grin-1", grins.first().id)
        val grinViewDetails = repo.observeGrinViews("srv-grin-1", uid).first()
        assertEquals(1, grinViewDetails.size)
        assertEquals(listOf("🔥"), grinViewDetails.first().emojis)
        val privacy = repo.getGrinPrivacy(uid)
        assertEquals("except", privacy.mode)
        assertEquals(listOf(blockedId), privacy.userIds)
        assertEquals(listOf(blockedId), dao.getBlockedByMe(uid).map { it.blockedId })

        assertEquals("Other User", dao.getProfile("other-owner", "other-owner")?.displayName)
        assertNull(dao.getConversation("other-owner", "conv-1"))
    }

    @Test
    fun `2_syncFromRemote preserves PENDING and FAILED messages while confirming matching client_id`() = runBlocking {
        val uid = "user-a"
        val session = UserSession(uid, "a@example.com", makeJwt(uid), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        sessionStore.saveSession(session)

        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid))

        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "temp-still-pending",
                clientId = "cli-still-pending",
                conversationId = "conv-1",
                senderId = uid,
                body = "Encore hors ligne",
                createdAt = "2026-02-01T09:00:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "temp-failed",
                clientId = "cli-failed",
                conversationId = "conv-1",
                senderId = uid,
                body = "Échec précédent",
                createdAt = "2026-02-01T09:05:00Z",
                sendStatus = MessageSendStatus.FAILED.name
            )
        )
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "temp-now-on-server",
                clientId = "cli-arrived",
                conversationId = "conv-1",
                senderId = uid,
                body = "Déjà arrivé",
                createdAt = "2026-02-01T09:10:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )
        dao.upsertReaction(MessageReactionEntity(uid, "temp-now-on-server", uid, "👍", "2026-02-01T09:10:30Z"))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/rest/v1/messages?") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"server-uuid-arrived","client_id":"cli-arrived","conversation_id":"conv-1","sender_id":"$uid","body":"Déjà arrivé","created_at":"2026-02-01T09:10:05Z","view_once":false,"kind":"user"}]"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        assertTrue(repo.syncFromRemote(session).isSuccess)

        val messages = dao.observeMessagesForConversation(uid, "conv-1").first()
        assertEquals(3, messages.size)
        assertNotNull(dao.getMessageById(uid, "temp-still-pending"))
        assertEquals(MessageSendStatus.PENDING.name, dao.getMessageById(uid, "temp-still-pending")!!.sendStatus)
        assertNotNull(dao.getMessageById(uid, "temp-failed"))
        assertEquals(MessageSendStatus.FAILED.name, dao.getMessageById(uid, "temp-failed")!!.sendStatus)

        assertNull(dao.getMessageById(uid, "temp-now-on-server"))
        val confirmed = dao.getMessageById(uid, "server-uuid-arrived")
        assertNotNull(confirmed)
        assertEquals("cli-arrived", confirmed!!.clientId)
        assertEquals("2026-02-01T09:10:05Z", confirmed.createdAt)
        assertEquals(MessageSendStatus.CONFIRMED.name, confirmed.sendStatus)

        val reactions = dao.observeReactionsForConversation(uid, "conv-1").first()
        assertEquals(1, reactions.size)
        assertEquals("server-uuid-arrived", reactions.first().messageId)
    }

    @Test
    fun `3_sendTextMessage, sendAttachmentUri, publishTextGrin, publishMediaGrin and reactToGrin adopt server UUIDs`(): Unit = runBlocking {
        val uid = "user-a"
        val session = UserSession(uid, "a@example.com", makeJwt(uid), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        sessionStore.saveSession(session)
        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid))

        var capturedTextPrefer: String? = null
        var capturedGrinPrefer: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/rest/v1/messages" && request.method == "POST" -> {
                        capturedTextPrefer = request.getHeader("Prefer")
                        val reqBody = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        val clientId = reqBody["client_id"]?.jsonPrimitive?.content.orEmpty()
                        val bodyText = reqBody["body"]?.jsonPrimitive?.content.orEmpty()
                        val attach = reqBody["attachment_path"]?.jsonPrimitive?.content
                        val isText = attach == null
                        val srvId = if (isText) "srv-uuid-msg-1" else "srv-uuid-att-1"
                        val srvTime = if (isText) "2026-02-02T12:00:00Z" else "2026-02-02T12:05:00Z"
                        MockResponse().setResponseCode(201).setBody(
                            """[{"id":"$srvId","client_id":"$clientId","conversation_id":"conv-1","sender_id":"$uid","body":"$bodyText","created_at":"$srvTime","attachment_path":${if (attach != null) "\"$attach\"" else "null"},"attachment_kind":${if (attach != null) "\"image\"" else "null"},"view_once":false,"kind":"user"}]"""
                        )
                    }
                    p.startsWith("/storage/v1/object/attachments/") -> MockResponse().setResponseCode(200).setBody("""{"Key":"ok"}""")
                    p.startsWith("/storage/v1/object/grins/") -> MockResponse().setResponseCode(200).setBody("""{"Key":"ok"}""")
                    p == "/rest/v1/daily_grins" && request.method == "POST" -> {
                        capturedGrinPrefer = request.getHeader("Prefer")
                        val reqBody = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        val kind = reqBody["kind"]?.jsonPrimitive?.content ?: "text"
                        val srvId = if (kind == "text") "srv-uuid-grin-text" else "srv-uuid-grin-media"
                        val media = reqBody["media_path"]?.jsonPrimitive?.content
                        MockResponse().setResponseCode(201).setBody(
                            """[{"id":"$srvId","author_id":"$uid","kind":"$kind","media_path":${if (media != null) "\"$media\"" else "null"},"body":"hello","bg":"#FF5A1F","text_color":"#FFFFFF","created_at":"2026-02-02T13:00:00Z","expires_at":"2026-02-03T13:00:00Z"}]"""
                        )
                    }
                    p == "/rest/v1/grin_reactions" && request.method == "POST" -> MockResponse().setResponseCode(201).setBody(
                        """[{"id":"srv-uuid-grin-react","grin_id":"srv-uuid-grin-text","user_id":"$uid","emoji":"🔥","created_at":"2026-02-02T13:05:00Z"}]"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()

        val sentMsgRes = repo.sendTextMessage(uid, "conv-1", "Salut serveur")
        assertTrue(sentMsgRes.isSuccess)
        assertEquals("return=representation", capturedTextPrefer)
        val sentMsg = sentMsgRes.getOrThrow()
        assertEquals("srv-uuid-msg-1", sentMsg.id)
        assertEquals("2026-02-02T12:00:00Z", sentMsg.createdAt)
        assertNotNull(dao.getMessageById(uid, "srv-uuid-msg-1"))

        val inputDir = File(context.cacheDir, "picker_temp").apply { mkdirs() }
        val inputImg = File(inputDir, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val pickerProvider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
            override fun getType(uri: Uri) = "image/jpeg"
            override fun insert(uri: Uri, values: android.content.ContentValues?) = null
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun update(uri: Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor =
                android.os.ParcelFileDescriptor.open(inputImg, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val info = android.content.pm.ProviderInfo().apply {
            authority = "com.step3.picker"
            exported = false
        }
        pickerProvider.attachInfo(context, info)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.step3.picker", pickerProvider)
        val contentUri = Uri.parse("content://com.step3.picker/photo.jpg")
        val attRes = repo.sendAttachmentUri(uid, "conv-1", contentUri, "image/jpeg", viewOnce = false)
        assertTrue("sendAttachmentUri failed: ${attRes.exceptionOrNull()}", attRes.isSuccess)
        val attMsg = dao.getMessageById(uid, "srv-uuid-att-1")
        assertNotNull(attMsg)
        assertTrue("Local file URI should be kept when local copy exists", attMsg!!.attachmentPath!!.startsWith("file:"))

        assertTrue(repo.publishTextGrin(uid, "Mon Grin Texte", "#FF5A1F", "#FFFFFF").isSuccess)
        assertEquals("return=representation", capturedGrinPrefer)
        assertTrue(repo.publishMediaGrin(uid, "image", byteArrayOf(5, 6, 7), null, "Photo Grin", "#FFFFFF").isSuccess)
        val grins = dao.getAllGrins(uid).map { it.id }.toSet()
        assertEquals(setOf("srv-uuid-grin-text", "srv-uuid-grin-media"), grins)

        assertTrue(repo.reactToGrin(uid, "srv-uuid-grin-text", "🔥").isSuccess)
        val grinReacts = dao.observeGrinReactionsForGrin(uid, "srv-uuid-grin-text").first()
        assertEquals("srv-uuid-grin-react", grinReacts.single().id)
        inputDir.deleteRecursively()
        Unit
    }

    @Test
    fun `4_duplicate client_id 409 or 23505 resolves server UUID without creating duplicates`() = runBlocking {
        val uid = "user-a"
        val session = UserSession(uid, "a@example.com", makeJwt(uid), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        sessionStore.saveSession(session)
        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid))
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "local-temp-retry",
                clientId = "cli-dup-409",
                conversationId = "conv-1",
                senderId = uid,
                body = "Déjà créé côté serveur",
                createdAt = "2026-02-02T14:00:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )

        var lookupCalled = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/rest/v1/messages" && request.method == "POST" -> MockResponse()
                        .setResponseCode(409)
                        .setBody("""{"code":"23505","message":"duplicate key value violates unique constraint messages_client_id_key"}""")
                    p == "/rest/v1/messages?client_id=eq.cli-dup-409&select=*" && request.method == "GET" -> {
                        lookupCalled = true
                        MockResponse().setResponseCode(200).setBody(
                            """[{"id":"srv-resolved-409","client_id":"cli-dup-409","conversation_id":"conv-1","sender_id":"$uid","body":"Déjà créé côté serveur","created_at":"2026-02-02T14:00:02Z","view_once":false,"kind":"user"}]"""
                        )
                    }
                    p == "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":[]}""")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        repo.flushPendingMessages()

        assertTrue("Duplicate client_id must trigger GET lookup by client_id", lookupCalled)
        assertNull("Local temp UUID must be replaced", dao.getMessageById(uid, "local-temp-retry"))
        val resolved = dao.getMessageById(uid, "srv-resolved-409")
        assertNotNull(resolved)
        assertEquals("cli-dup-409", resolved!!.clientId)
        assertEquals(MessageSendStatus.CONFIRMED.name, resolved.sendStatus)
        assertEquals(1, dao.observeMessagesForConversation(uid, "conv-1").first().size)
    }
}
