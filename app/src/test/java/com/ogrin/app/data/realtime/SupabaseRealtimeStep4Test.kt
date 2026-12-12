package com.ogrin.app.data.realtime

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.MessageSendStatus
import com.ogrin.app.data.model.UserSession
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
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
import java.net.Proxy
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SupabaseRealtimeStep4Test {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val publishableKey = "sb_publishable_step4_rt"
    private val nowEpochSec = 1_800_000_000L
    private val json = Json { ignoreUnknownKeys = true }

    private val createdRepos = mutableListOf<OGrinRepository>()

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OGrinDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        sessionStore = SessionPreferencesStore(context)
        sessionStore.saveSession(null)
        createdRepos.clear()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        createdRepos.forEach { runCatching { it.realtimeClient.shutdown() } }
        createdRepos.clear()
        sessionStore.saveSession(null)
        db.close()
        runCatching { server.shutdown() }
        Unit
    }

    private fun makeJwt(sub: String = "user-a", exp: Long = nowEpochSec + 3600, tag: String = "1"): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":$exp,"aal":"aal1","tag":"$tag"}""".toByteArray())
        return "$header.$payload.sig_$tag"
    }

    private fun createClient(clock: () -> Long = { nowEpochSec }): SupabaseRestClient {
        val directHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .build()
        return SupabaseRestClient(
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
            publishableKey = publishableKey,
            clockSeconds = clock,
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
        ).also { createdRepos += it }
    }

    @Test
    fun `1_realtime joins db and unread topics, pushes access_token on refresh, and disconnects cleanly`(): Unit = runBlocking {
        val uid = "user-rt-1"
        val initialJwt = makeJwt(uid, exp = nowEpochSec + 20, tag = "old")
        val freshJwt = makeJwt(uid, exp = nowEpochSec + 3600, tag = "fresh")

        sessionStore.saveSession(
            UserSession(uid, "rt@example.com", initialJwt, "rt-tok-1", nowEpochSec + 20, "aal1", true, true)
        )

        val receivedFrames = Collections.synchronizedList(mutableListOf<String>())
        val joinLatch = CountDownLatch(2)
        val tokenPushLatch = CountDownLatch(2)
        val closedLatch = CountDownLatch(1)
        var capturedWsPath: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/realtime/v1/websocket") -> {
                        capturedWsPath = p
                        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onMessage(webSocket: WebSocket, text: String) {
                                receivedFrames += text
                                val obj = json.parseToJsonElement(text).jsonObject
                                val ev = obj["event"]?.jsonPrimitive?.content
                                if (ev == "phx_join") joinLatch.countDown()
                                if (ev == "access_token") tokenPushLatch.countDown()
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(code, reason)
                            }

                            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                                closedLatch.countDown()
                            }
                        })
                    }
                    p == "/auth/v1/token?grant_type=refresh_token" -> MockResponse().setResponseCode(200).setBody(
                        """{"access_token":"$freshJwt","refresh_token":"rt-tok-2","expires_at":${nowEpochSec + 3600},"user":{"id":"$uid","email":"rt@example.com"}}"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val client = createClient()
        val repo = createRepository(client)
        repo.realtimeClient.connect(uid, initialJwt)
        assertTrue("Expected two phx_join frames", joinLatch.await(5, TimeUnit.SECONDS))
        assertTrue(capturedWsPath!!.contains("apikey=$publishableKey"))
        assertTrue(capturedWsPath!!.contains("vsn=1.0.0"))

        val joins = receivedFrames.filter { it.contains("phx_join") }
        assertTrue(joins.any { it.contains("realtime:ogrin-db-$uid") && it.contains("\"table\":\"messages\"") })
        assertTrue(joins.any { it.contains("realtime:unread:$uid") && it.contains("\"private\":true") })

        val res = repo.executeAuthenticated { token -> client.restGet("profiles?id=eq.$uid", token) }
        assertTrue(res.success)
        assertTrue("Expected access_token frames on WS", tokenPushLatch.await(5, TimeUnit.SECONDS))
        val tokenFrames = receivedFrames.filter { it.contains("\"event\":\"access_token\"") }
        assertTrue(tokenFrames.any { it.contains(freshJwt) })

        repo.signOut()
        assertTrue("signOut must close WebSocket cleanly", closedLatch.await(5, TimeUnit.SECONDS))
        assertNull(repo.realtimeClient.activeUserId)
    }

    @Test
    fun `2_realtime postgres_changes upsert, confirm pending client_id, emit incoming, and handle delete`(): Unit = runBlocking {
        val uid = "user-rt-2"
        val senderId = "partner-2"
        val jwt = makeJwt(uid)
        sessionStore.saveSession(
            UserSession(uid, "u2@example.com", jwt, "rt-2", nowEpochSec + 3600, "aal1", true, true)
        )
        dao.upsertProfile(ProfileEntity(uid, senderId, "bob", "Bob", null, "2026-01-01T00:00:00Z"))
        dao.upsertConversation(ConversationEntity(uid, "conv-rt", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-rt", uid))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-rt", senderId))

        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "temp-pending-rt",
                clientId = "cli-rt-echo",
                conversationId = "conv-rt",
                senderId = uid,
                body = "Mon envoi",
                createdAt = "2026-02-01T10:00:00Z",
                sendStatus = MessageSendStatus.PENDING.name
            )
        )

        var serverWs: WebSocket? = null
        val readyLatch = CountDownLatch(2)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path.orEmpty().startsWith("/realtime/v1/websocket")) {
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            serverWs = webSocket
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("phx_join")) readyLatch.countDown()
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }
                    })
                } else {
                    MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        repo.startRealtimeIfReady()
        assertTrue(readyLatch.await(5, TimeUnit.SECONDS))
        val ws = serverWs!!

        ws.send(
            """{
                "topic":"realtime:ogrin-db-$uid",
                "event":"postgres_changes",
                "payload":{
                    "data":{
                        "type":"INSERT",
                        "table":"messages",
                        "record":{
                            "id":"srv-msg-echo",
                            "client_id":"cli-rt-echo",
                            "conversation_id":"conv-rt",
                            "sender_id":"$uid",
                            "body":"Mon envoi",
                            "created_at":"2026-02-01T10:00:01Z",
                            "view_once":false,
                            "kind":"user"
                        }
                    }
                },
                "ref":null
            }"""
        )

        val incomingFuture = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            repo.incomingMessagesFlow.first()
        }

        ws.send(
            """{
                "topic":"realtime:ogrin-db-$uid",
                "event":"postgres_changes",
                "payload":{
                    "data":{
                        "type":"INSERT",
                        "table":"messages",
                        "record":{
                            "id":"srv-msg-in",
                            "client_id":"cli-partner-1",
                            "conversation_id":"conv-rt",
                            "sender_id":"$senderId",
                            "body":"Coucou en temps réel !",
                            "created_at":"2026-02-01T10:05:00Z",
                            "view_once":false,
                            "kind":"user"
                        }
                    }
                },
                "ref":null
            }"""
        )

        val emitted = kotlinx.coroutines.withTimeout(5000L) { incomingFuture.await() }
        assertEquals("srv-msg-in", emitted.id)
        assertEquals("Coucou en temps réel !", emitted.body)

        var confirmedEcho: MessageEntity? = null
        repeat(20) {
            confirmedEcho = dao.getMessageById(uid, "srv-msg-echo")
            if (confirmedEcho != null) return@repeat
            kotlinx.coroutines.delay(50)
        }
        assertNull("Temp local row must be replaced", dao.getMessageById(uid, "temp-pending-rt"))
        assertNotNull(confirmedEcho)
        assertEquals(MessageSendStatus.CONFIRMED.name, confirmedEcho!!.sendStatus)

        ws.send(
            """{
                "topic":"realtime:ogrin-db-$uid",
                "event":"postgres_changes",
                "payload":{
                    "data":{
                        "type":"INSERT",
                        "table":"daily_grins",
                        "record":{
                            "id":"grin-rt-1",
                            "author_id":"$senderId",
                            "kind":"text",
                            "body":"Live Grin!",
                            "bg":"#008751",
                            "text_color":"#FFFFFF",
                            "created_at":"2026-02-01T11:00:00Z",
                            "expires_at":"2099-02-02T11:00:00Z"
                        }
                    }
                },
                "ref":null
            }"""
        )
        repeat(20) {
            if (dao.getAllGrins(uid).any { it.id == "grin-rt-1" }) return@repeat
            kotlinx.coroutines.delay(50)
        }
        assertEquals(1, dao.getAllGrins(uid).size)

        ws.send(
            """{
                "topic":"realtime:ogrin-db-$uid",
                "event":"postgres_changes",
                "payload":{
                    "data":{
                        "type":"DELETE",
                        "table":"daily_grins",
                        "old_record":{"id":"grin-rt-1"}
                    }
                },
                "ref":null
            }"""
        )
        repeat(20) {
            if (dao.getAllGrins(uid).isEmpty()) return@repeat
            kotlinx.coroutines.delay(50)
        }
        assertTrue(dao.getAllGrins(uid).isEmpty())

        sessionStore.saveSession(
            UserSession("other-user", "other@example.com", makeJwt("other-user"), "rt-o", nowEpochSec + 3600, "aal1", true, true)
        )
        repo.applyRealtimePostgresChange(
            ownerUserId = uid,
            table = "messages",
            eventType = "INSERT",
            record = json.parseToJsonElement(
                """{"id":"late-msg","client_id":"late-cli","conversation_id":"conv-rt","sender_id":"$senderId","body":"Fuite tardive","created_at":"2026-02-01T12:00:00Z"}"""
            ).jsonObject,
            oldRecord = null
        )
        assertNull(dao.getMessageById(uid, "late-msg"))
        assertNull(dao.getMessageById("other-user", "late-msg"))

        repo.stopRealtime()
    }
}
