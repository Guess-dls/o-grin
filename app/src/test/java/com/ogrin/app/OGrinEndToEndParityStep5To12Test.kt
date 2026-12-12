package com.ogrin.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.AssuranceStatus
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.data.model.UserSession
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.notifications.OGrinNotificationManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OGrinEndToEndParityStep5To12Test {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer
    private var online = true

    private val nowEpochSec = 1_800_000_000L
    private val publishableKey = "sb_publishable_step5_12"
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
        online = true
        createdRepos.clear()
        File(context.cacheDir, "ogrin_remote_media").deleteRecursively()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        createdRepos.forEach { runCatching { it.realtimeClient.shutdown() } }
        createdRepos.clear()
        File(context.cacheDir, "ogrin_remote_media").deleteRecursively()
        sessionStore.saveSession(null)
        db.close()
        runCatching { server.shutdown() }
        Unit
    }

    private fun makeJwt(sub: String, exp: Long = nowEpochSec + 3600): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":$exp,"aal":"aal1"}""".toByteArray())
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

    private fun createRepository(client: SupabaseRestClient = createClient()): OGrinRepository {
        return OGrinRepository(
            context = context,
            dao = dao,
            sessionStore = sessionStore,
            supabase = client,
            isOnlineOverride = { online }
        ).also { createdRepos += it }
    }

    @Test
    fun `step5_resetPassword fails when offline with configured Supabase and startDirectConversation fetches partner profile`(): Unit = runBlocking {
        val myUid = "user-step5-a"
        val partnerUid = "user-step5-b"
        val convUuid = "conv-uuid-5555"

        var fetchedProfile = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/rest/v1/rpc/start_direct_conversation" ->
                        MockResponse().setResponseCode(200).setBody("\"$convUuid\"")
                    p.startsWith("/rest/v1/profiles") && p.contains("id=eq.$partnerUid") -> {
                        fetchedProfile = true
                        MockResponse().setResponseCode(200).setBody(
                            """[{"id":"$partnerUid","username":"camille","display_name":"Camille","avatar_url":null,"created_at":"2026-01-01T00:00:00Z"}]"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = createRepository()
        online = false
        val offlineReset = repo.resetPassword("user@example.com")
        assertTrue(offlineReset.isFailure)

        online = true
        sessionStore.saveSession(
            UserSession(myUid, "me@example.com", makeJwt(myUid), "rt-1", nowEpochSec + 3600, "aal1", true, true)
        )
        val res = repo.startDirectConversation(myUid, partnerUid)
        assertTrue(res.isSuccess)
        assertEquals(convUuid, res.getOrNull())
        assertTrue("Partner profile should be fetched when starting remote DM", fetchedProfile)
        val storedPartner = dao.getProfile(myUid, partnerUid)
        assertNotNull(storedPartner)
        assertEquals("Camille", storedPartner?.displayName)
    }

    @Test
    fun `step6_private storage download caches per user, enforces fallback, builds scoped image requests, and wipes on account change`(): Unit = runBlocking {
        val uidA = "user-media-a"
        val uidB = "user-media-b"
        val remoteAttachmentKey = "conv-1/secret-photo.jpg"
        val remoteGrinKey = "$uidB/grin-clip.mp4"
        val fakeJpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val fakeMp4 = byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70)

        val attachmentDownloadCount = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/storage/v1/object/sign/attachments/$remoteAttachmentKey" ->
                        MockResponse().setResponseCode(200)
                            .setBody("""{"signedURL":"/object/sign/attachments/$remoteAttachmentKey?token=signed-abc"}""")
                    p.startsWith("/storage/v1/object/sign/attachments/$remoteAttachmentKey?token=signed-abc") -> {
                        attachmentDownloadCount.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(String(fakeJpg, Charsets.ISO_8859_1))
                    }
                    p == "/storage/v1/object/sign/grins/$remoteGrinKey" ->
                        MockResponse().setResponseCode(400).setBody("""{"error":"sign unavailable"}""")
                    p == "/storage/v1/object/authenticated/grins/$remoteGrinKey" -> {
                        val auth = request.getHeader("Authorization").orEmpty()
                        if (auth.startsWith("Bearer ")) {
                            MockResponse().setResponseCode(200).setBody(String(fakeMp4, Charsets.ISO_8859_1))
                        } else {
                            MockResponse().setResponseCode(401)
                        }
                    }
                    p.startsWith("/auth/v1/user") ->
                        MockResponse().setResponseCode(200).setBody("""{"id":"$uidB"}""")
                    p.startsWith("/auth/v1/factors") ->
                        MockResponse().setResponseCode(200).setBody("[]")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        sessionStore.saveSession(
            UserSession(uidA, "a@example.com", makeJwt(uidA), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        )

        val firstFile = repo.resolvePrivateMediaFile(uidA, "attachments", remoteAttachmentKey).getOrThrow()
        assertTrue(firstFile.exists())
        assertTrue(firstFile.canonicalPath.contains("ogrin_remote_media${File.separator}$uidA${File.separator}attachments"))
        assertEquals(1, attachmentDownloadCount.get())

        val secondFile = repo.resolvePrivateMediaFile(uidA, "attachments", remoteAttachmentKey).getOrThrow()
        assertEquals(firstFile.canonicalPath, secondFile.canonicalPath)
        assertEquals("Second fetch must hit per-user disk cache", 1, attachmentDownloadCount.get())

        val peeked = repo.peekCachedPrivateMediaFile(uidA, "attachments", remoteAttachmentKey)
        assertNotNull(peeked)

        assertTrue(repo.resolvePrivateMediaFile(uidA, "attachments", "../escape.jpg").isFailure)
        assertTrue(repo.resolvePrivateMediaFile(uidA, "attachments", "ogrin_media/avatars/other.jpg").isFailure)

        val shareable = repo.prepareShareableMediaFile(uidA, "attachments", remoteAttachmentKey, "Vacances 2026.jpg").getOrThrow()
        assertTrue(LocalFileGuard.isIsolatedCachePath(context, shareable, uidA))
        assertTrue(shareable.exists())

        val fallbackFile = repo.resolvePrivateMediaFile(uidA, "grins", remoteGrinKey).getOrThrow()
        assertTrue(fallbackFile.exists())
        assertArrayEquals(fakeMp4, fallbackFile.readBytes())

        val coilReq = repo.buildAuthorizedImageRequest(uidA, remoteAttachmentKey, bucket = "attachments")
        assertNotNull(coilReq)

        sessionStore.saveSession(
            UserSession(uidB, "b@example.com", makeJwt(uidB), "rt-b", nowEpochSec + 3600, "aal1", true, true)
        )
        assertNull(repo.peekCachedPrivateMediaFile(uidA, "attachments", remoteAttachmentKey))
        assertTrue(repo.resolvePrivateMediaFile(uidA, "attachments", remoteAttachmentKey).isFailure)

        sessionStore.saveSession(
            UserSession(uidA, "a@example.com", makeJwt(uidA), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        )
        assertTrue(firstFile.exists())
        repo.signOut()
        assertFalse(firstFile.exists())
    }

    @Test
    fun `step7_grins filter expired dynamically, sort unseen first, and track views and reactions`(): Unit = runBlocking {
        val me = "user-grin-me"
        val friendUnseen = "user-grin-unseen"
        val friendSeen = "user-grin-seen"
        val repo = createRepository()

        sessionStore.saveSession(UserSession(me, "me@local", isRemote = false, mfaGatePassed = true))
        val now = Instant.now().toString()
        dao.upsertProfile(ProfileEntity(me, me, "me", "Moi", createdAt = now))
        dao.upsertProfile(ProfileEntity(me, friendUnseen, "alice", "Alice", createdAt = now))
        dao.upsertProfile(ProfileEntity(me, friendSeen, "bob", "Bob", createdAt = now))

        val future = Instant.now().plus(6, ChronoUnit.HOURS).toString()
        val past = Instant.now().minus(1, ChronoUnit.HOURS).toString()

        dao.upsertGrin(DailyGrinEntity(me, "g-unseen", friendUnseen, "text", null, "Unseen hello", "#FF5A1F", "#FFFFFF", now, future))
        dao.upsertGrin(DailyGrinEntity(me, "g-seen", friendSeen, "text", null, "Seen hello", "#FF5A1F", "#FFFFFF", now, future))
        dao.upsertGrin(DailyGrinEntity(me, "g-expired", friendSeen, "text", null, "Expired", "#FF5A1F", "#FFFFFF", past, past))
        dao.insertGrinView(GrinViewEntity(me, "g-seen", me, now))

        assertTrue(repo.publishTextGrin(me, "Mon Grin du jour", "#FF5A1F", "#FFFFFF").isSuccess)

        val groups = repo.observeGrinGroups(me).first()
        assertEquals(3, groups.size)
        assertEquals(me, groups[0].author.id)
        assertEquals(friendUnseen, groups[1].author.id)
        assertTrue(groups[1].unseen)
        assertEquals(friendSeen, groups[2].author.id)
        assertFalse(groups[2].unseen)
        assertTrue(groups[2].grins.none { it.id == "g-expired" })

        repo.recordGrinView(me, "g-unseen")
        assertTrue(repo.reactToGrin(me, "g-unseen", "🔥").isSuccess)

        val afterGroups = repo.observeGrinGroups(me).first()
        assertFalse(afterGroups.first { it.author.id == friendUnseen }.unseen)

        val details = repo.observeGrinViews(grinId = "g-unseen", ownerUserId = me).first()
        assertEquals(1, details.size)
        assertEquals(listOf("🔥"), details.first().emojis)
    }

    @Test
    fun `step9_notification manager enforces prefs, mute, archive, active screen, previews redaction, MFA gate, and dedup`() {
        val nm = OGrinNotificationManager(context)
        val uid = "user-notif-1"
        val convId = "conv-1"
        val incoming = MessageEntity(
            ownerUserId = uid,
            id = "msg-100",
            clientId = "msg-100",
            conversationId = convId,
            senderId = "friend-1",
            body = "Rendez-vous secret à 18h",
            createdAt = "2026-06-01T12:00:00Z"
        )
        val enabledPrefs = UserPreferences(notifications = true, previews = true, dnd = false, sound = true, vibration = true)

        assertNull(nm.evaluateNotificationContent(null, true, incoming, "Alice", enabledPrefs, false, false))
        assertNull(nm.evaluateNotificationContent(uid, false, incoming, "Alice", enabledPrefs, false, false))

        assertNull(nm.evaluateNotificationContent("other-user", true, incoming, "Alice", enabledPrefs, false, false))
        assertNull(nm.evaluateNotificationContent(uid, true, incoming.copy(senderId = uid), "Moi", enabledPrefs, false, false))

        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs.copy(notifications = false), false, false))
        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs.copy(dnd = true), false, false))
        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs, true, false))
        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs, false, true))

        nm.activeConversationId = convId
        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs, false, false))
        nm.activeConversationId = "other-conv"

        val redacted = nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs.copy(previews = false), false, false)
        assertEquals("O'Grin" to "Nouveau message privé", redacted)

        assertNull(nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs, false, false))

        nm.cancelAll()
        val full = nm.evaluateNotificationContent(uid, true, incoming, "Alice", enabledPrefs, false, false)
        assertEquals("Alice" to "Rendez-vous secret à 18h", full)
    }

    @Test
    fun `regression_fetchTotpFactors uses GET auth v1 user instead of 405 GET factors and normalizes baseUrl`(): Unit = runBlocking {
        assertEquals(
            "https://demo.supabase.co",
            SupabaseRestClient.normalizeBaseUrl("  \"http://demo.supabase.co/auth/v1/\"  ")
        )
        assertEquals(
            "https://demo.supabase.co",
            SupabaseRestClient.normalizeBaseUrl("demo.supabase.co/rest/v1")
        )
        assertEquals(
            "http://127.0.0.1:54321",
            SupabaseRestClient.normalizeBaseUrl("http://127.0.0.1:54321/")
        )

        val uid = "user-405-check"
        val jwt = makeJwt(uid)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path == "/auth/v1/factors" && request.method == "GET" ->
                        MockResponse().setResponseCode(405).setBody("""{"error":"Method Not Allowed"}""")
                    request.path == "/auth/v1/user" && request.method == "GET" ->
                        MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":null}""")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository()
        sessionStore.saveSession(
            UserSession(uid, "u@example.com", jwt, "rt-405", nowEpochSec + 3600, "aal1", true, false)
        )
        val eval = repo.evaluateAssuranceState()
        assertEquals(AssuranceStatus.NO_MFA_ENROLLED, eval.status)
    }
}
