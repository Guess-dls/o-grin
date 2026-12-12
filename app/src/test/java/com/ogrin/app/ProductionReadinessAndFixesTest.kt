package com.ogrin.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.unit.IntSize
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.MessageSendStatus
import com.ogrin.app.data.model.PermissionDeniedException
import com.ogrin.app.data.model.SentFileItem
import com.ogrin.app.data.model.UserSession
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.screens.grins.MediaGrinRenderer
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
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.net.Proxy
import java.util.Base64
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProductionReadinessAndFixesTest {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val publishableKey = "sb_publishable_prod_test_key"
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
        File(context.cacheDir, "render_test").deleteRecursively()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        sessionStore.saveSession(null)
        sessionStore.clearUserScopedPreferences("user-a")
        sessionStore.clearUserScopedPreferences("user-b")
        db.close()
        server.shutdown()
        File(context.filesDir, "ogrin_media").deleteRecursively()
        File(context.cacheDir, "ogrin_exports").deleteRecursively()
        File(context.cacheDir, "render_test").deleteRecursively()
        Unit
    }

    private fun makeJwt(sub: String = "user-a", aal: String = "aal1"): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":${nowEpochSec + 3600},"aal":"$aal"}""".toByteArray())
        return "$header.$payload.sig"
    }

    private fun createConfiguredClient(): SupabaseRestClient {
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

    private fun createUnconfiguredClient(): SupabaseRestClient {
        val directHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .build()
        return SupabaseRestClient(
            rawBaseUrl = "",
            publishableKey = "",
            clockSeconds = { nowEpochSec },
            httpClient = directHttp
        )
    }

    private fun createRepository(
        client: SupabaseRestClient = createConfiguredClient(),
        online: () -> Boolean = { true },
        demoModeAllowed: Boolean = false
    ): OGrinRepository {
        return OGrinRepository(
            context = context,
            dao = dao,
            sessionStore = sessionStore,
            supabase = client,
            isOnlineOverride = online,
            demoModeAllowed = demoModeAllowed
        )
    }

    @Test
    fun `1_no_demo_fallback_when_release_or_supabase_configured_fails`() = runBlocking {
        // A. Production mode (demoModeAllowed = false) with unconfigured Supabase refuses signIn/signUp/resetPassword
        val prodUnconfiguredRepo = createRepository(
            client = createUnconfiguredClient(),
            online = { true },
            demoModeAllowed = false
        )

        val signUpUnconf = prodUnconfiguredRepo.signUp("alice@ogrin.app", "Password123!", "alice_ogrin")
        val signInUnconf = prodUnconfiguredRepo.signIn("alice@ogrin.app", "Password123!")
        val resetUnconf = prodUnconfiguredRepo.resetPassword("alice@ogrin.app")

        assertTrue("signUp must fail without Supabase in production", signUpUnconf.isFailure)
        assertTrue("signIn must fail without Supabase in production", signInUnconf.isFailure)
        assertTrue("resetPassword must fail without Supabase in production", resetUnconf.isFailure)
        assertNull("No session must be saved on unconfigured production auth", sessionStore.getSession())
        assertNull("No demo/local credential may be seeded", dao.getCredentialByEmail("alice@ogrin.app"))

        // B. Even if demoModeAllowed = true (debug), configured Supabase offline NEVER silently falls back to local/demo
        val offlineConfiguredRepo = createRepository(
            client = createConfiguredClient(),
            online = { false },
            demoModeAllowed = true
        )

        val offlineSignUp = offlineConfiguredRepo.signUp("bob@ogrin.app", "Password123!", "bob_ogrin")
        val offlineSignIn = offlineConfiguredRepo.signIn("bob@ogrin.app", "Password123!")
        val offlineReset = offlineConfiguredRepo.resetPassword("bob@ogrin.app")

        assertTrue(offlineSignUp.isFailure)
        assertTrue(offlineSignIn.isFailure)
        assertTrue(offlineReset.isFailure)
        assertNull(sessionStore.getSession())
        assertNull(dao.getCredentialByEmail("bob@ogrin.app"))

        // C. Configured Supabase 500 failure must fail without saving a demo session or seeding demo chats
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(500).setBody("""{"message":"upstream failure"}""")
            }
        }
        val onlineConfiguredRepo = createRepository(
            client = createConfiguredClient(),
            online = { true },
            demoModeAllowed = true
        )
        val serverErrSignIn = onlineConfiguredRepo.signIn("bob@ogrin.app", "Password123!")
        assertTrue("HTTP 500 must fail instead of falling back to demo", serverErrSignIn.isFailure)
        assertNull(sessionStore.getSession())
    }

    @Test
    fun `2_migration_2_3_and_deferred_offline_hide_and_clear_sync`() = runBlocking {
        val dbName = "mig_v2_to_v3_${UUID.randomUUID()}.db"
        val callback = object : SupportSQLiteOpenHelper.Callback(2) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `profiles` (`ownerUserId` TEXT NOT NULL, `id` TEXT NOT NULL, `username` TEXT NOT NULL, `displayName` TEXT NOT NULL, `avatarUrl` TEXT, `createdAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `account_details` (`userId` TEXT NOT NULL, `firstName` TEXT NOT NULL, `lastName` TEXT NOT NULL, `phone` TEXT NOT NULL, `bio` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `conversations` (`ownerUserId` TEXT NOT NULL, `id` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `lastMessageAt` TEXT NOT NULL, `messagesLocked` INTEGER NOT NULL, `disappearSeconds` INTEGER NOT NULL, `isGroup` INTEGER NOT NULL, PRIMARY KEY(`ownerUserId`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_members` (`ownerUserId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `userId` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `lastReadAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `conversationId`, `userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_preferences` (`userId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `archived` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `muted` INTEGER NOT NULL, PRIMARY KEY(`userId`, `conversationId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `messages` (`ownerUserId` TEXT NOT NULL, `id` TEXT NOT NULL, `clientId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `senderId` TEXT NOT NULL, `body` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `attachmentPath` TEXT, `attachmentKind` TEXT, `attachmentName` TEXT, `attachmentSize` INTEGER, `viewOnce` INTEGER NOT NULL, `kind` TEXT NOT NULL, `deletedAt` TEXT, `expiresAt` TEXT, `sendStatus` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `message_reactions` (`ownerUserId` TEXT NOT NULL, `messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `emoji` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `messageId`, `userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `message_views` (`ownerUserId` TEXT NOT NULL, `messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `viewedAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `messageId`, `userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `message_hidden` (`messageId` TEXT NOT NULL, `userId` TEXT NOT NULL, `hiddenAt` TEXT NOT NULL, PRIMARY KEY(`messageId`, `userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `notification_reads` (`userId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `readAt` TEXT NOT NULL, `markedUnread` INTEGER NOT NULL, PRIMARY KEY(`userId`, `conversationId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `daily_grins` (`ownerUserId` TEXT NOT NULL, `id` TEXT NOT NULL, `authorId` TEXT NOT NULL, `kind` TEXT NOT NULL, `mediaPath` TEXT, `body` TEXT NOT NULL, `bg` TEXT NOT NULL, `textColor` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `expiresAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `grin_views` (`ownerUserId` TEXT NOT NULL, `grinId` TEXT NOT NULL, `viewerId` TEXT NOT NULL, `viewedAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `grinId`, `viewerId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `grin_reactions` (`ownerUserId` TEXT NOT NULL, `id` TEXT NOT NULL, `grinId` TEXT NOT NULL, `userId` TEXT NOT NULL, `emoji` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `grin_privacy` (`userId` TEXT NOT NULL, `mode` TEXT NOT NULL, `userIdsJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `user_blocks` (`ownerUserId` TEXT NOT NULL, `blockerId` TEXT NOT NULL, `blockedId` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`ownerUserId`, `blockerId`, `blockedId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `user_reports` (`id` TEXT NOT NULL, `reporterId` TEXT NOT NULL, `reportedId` TEXT NOT NULL, `conversationId` TEXT, `reason` TEXT NOT NULL, `details` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `support_requests` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `subject` TEXT NOT NULL, `details` TEXT NOT NULL, `createdAt` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `personal_archives` (`userId` TEXT NOT NULL, `archiveJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `user_preferences` (`userId` TEXT NOT NULL, `preferencesJson` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, PRIMARY KEY(`userId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `local_credentials` (`email` TEXT NOT NULL, `userId` TEXT NOT NULL, `passwordHash` TEXT NOT NULL, PRIMARY KEY(`email`))")
                db.execSQL(
                    "INSERT INTO `message_hidden` (`messageId`, `userId`, `hiddenAt`) VALUES ('old-msg-1', 'user-a', '2026-01-01T00:00:00Z')"
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        )
        helper.writableDatabase.close()
        helper.close()

        val migratedDb = Room.databaseBuilder(context, OGrinDatabase::class.java, dbName)
            .addMigrations(OGrinDatabase.MIGRATION_1_2, OGrinDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val migratedHidden = migratedDb.dao().observeHiddenMessages("user-a").first()
            assertEquals(1, migratedHidden.size)
            assertEquals("old-msg-1", migratedHidden.single().messageId)
            assertFalse("Existing hidden rows from v2 must default to pendingSync = false", migratedHidden.single().pendingSync)
            assertTrue(migratedDb.dao().getPendingHiddenMessages("user-a").isEmpty())
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }

        // Deferred offline hideMessageForMe + clearConversationForMe + PENDING->CONFIRMED remap
        val uid = "user-a"
        val session = UserSession(uid, "a@ogrin.app", makeJwt(uid), "rt-a", nowEpochSec + 3600, "aal1", true, true)
        sessionStore.saveSession(session)

        dao.upsertConversation(ConversationEntity(uid, "conv-1", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"))
        dao.upsertMember(ConversationMemberEntity(uid, "conv-1", uid))
        dao.upsertMessage(
            MessageEntity(uid, "srv-msg-1", "cli-1", "conv-1", "user-b", "Message 1", "2026-02-01T10:00:00Z", sendStatus = MessageSendStatus.CONFIRMED.name)
        )
        dao.upsertMessage(
            MessageEntity(uid, "srv-msg-2", "cli-2", "conv-1", "user-b", "Message 2", "2026-02-01T10:01:00Z", sendStatus = MessageSendStatus.CONFIRMED.name)
        )
        dao.upsertMessage(
            MessageEntity(uid, "local-temp-3", "cli-pending-3", "conv-1", uid, "Message hors ligne", "2026-02-01T10:02:00Z", sendStatus = MessageSendStatus.PENDING.name)
        )

        var isOnline = false
        val rpcHiddenIds = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/rest/v1/rpc/hide_message_for_me" && request.method == "POST" -> {
                        val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        val msgId = body["_msg"]?.jsonPrimitive?.content.orEmpty()
                        rpcHiddenIds += msgId
                        MockResponse().setResponseCode(200).setBody("null")
                    }
                    p == "/rest/v1/messages" && request.method == "POST" -> {
                        val reqBody = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        val clientId = reqBody["client_id"]?.jsonPrimitive?.content.orEmpty()
                        MockResponse().setResponseCode(201).setBody(
                            """[{"id":"srv-confirmed-3","client_id":"$clientId","conversation_id":"conv-1","sender_id":"$uid","body":"Message hors ligne","created_at":"2026-02-01T10:02:05Z","view_once":false,"kind":"user"}]"""
                        )
                    }
                    p.startsWith("/rest/v1/profiles?id=eq.$uid") -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"$uid","username":"alice","display_name":"Alice","avatar_url":null,"created_at":"2026-01-01T00:00:00Z"}]"""
                    )
                    p.startsWith("/rest/v1/message_hidden") -> MockResponse().setResponseCode(200).setBody("[]")
                    p == "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":[]}""")
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository(online = { isOnline }, demoModeAllowed = false)

        // While offline, hide confirmed + clear messages + hide pending message
        repo.clearConversationForMe(uid, listOf("srv-msg-1", "srv-msg-2"))
        repo.hideMessageForMe(uid, "local-temp-3")

        assertTrue("No RPC should be called while offline", rpcHiddenIds.isEmpty())
        val pendingOffline = dao.getPendingHiddenMessages(uid).map { it.messageId }.toSet()
        assertEquals(setOf("srv-msg-1", "srv-msg-2", "local-temp-3"), pendingOffline)

        // Even before remote returns them in syncFromRemote, pending rows survive and get flushed once online
        isOnline = true
        val syncRes = repo.syncFromRemote(session)
        assertTrue(syncRes.isSuccess)
        // srv-msg-1 and srv-msg-2 are CONFIRMED so syncFromRemote -> flushPendingHiddenMessages syncs them immediately,
        // while local-temp-3 stays pending until flushPendingMessages() confirms its server UUID!
        assertEquals(setOf("srv-msg-1", "srv-msg-2"), rpcHiddenIds.toSet())
        assertEquals(setOf("local-temp-3"), dao.getPendingHiddenMessages(uid).map { it.messageId }.toSet())

        // Flush pending messages confirms local-temp-3 -> srv-confirmed-3 and flushes its deferred hide RPC
        repo.flushPendingMessages()
        assertEquals(setOf("srv-msg-1", "srv-msg-2", "srv-confirmed-3"), rpcHiddenIds.toSet())
        assertTrue("All deferred hides should be synced after flush", dao.getPendingHiddenMessages(uid).isEmpty())
        assertTrue(dao.observeHiddenMessages(uid).first().any { it.messageId == "srv-confirmed-3" && !it.pendingSync })
    }

    @Test
    fun `3_deleteSentFile_enforces_remote_patch_and_storage_ref_coherence`() = runBlocking {
        val uid = "user-a"
        val convId = "conv-1"
        val session = UserSession(uid, "a@ogrin.app", makeJwt(uid, "aal2"), "rt-a", nowEpochSec + 3600, "aal2", true, true)
        sessionStore.saveSession(session)

        dao.upsertConversation(ConversationEntity(uid, convId, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", messagesLocked = false))
        dao.upsertMember(ConversationMemberEntity(uid, convId, uid))

        val attachDir = File(context.filesDir, "ogrin_media/attachments/$convId/$uid").apply { mkdirs() }
        val localFile = File(attachDir, "doc.jpg").apply { writeBytes(byteArrayOf(10, 20, 30, 40)) }
        val localUriStr = Uri.fromFile(localFile).toString()
        val remoteStoragePath = "$convId/$uid/doc.jpg"

        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "msg-att-1",
                clientId = "cli-att-1",
                conversationId = convId,
                senderId = uid,
                body = "",
                createdAt = "2026-02-01T11:00:00Z",
                attachmentPath = localUriStr,
                attachmentKind = "image",
                attachmentName = "doc.jpg",
                attachmentSize = 4L,
                sendStatus = MessageSendStatus.CONFIRMED.name
            )
        )
        val item = SentFileItem("msg-att-1", "doc.jpg", 4L, localUriStr, convId)

        var patchMode = "empty_rls" // empty_rls | referenced | unreferenced
        val deletedStoragePaths = mutableListOf<String>()
        var lastStorageAuthHeader: String? = null
        var lastStorageApikeyHeader: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":[]}""")
                    p.startsWith("/rest/v1/messages?id=eq.msg-att-1") && request.method == "GET" -> {
                        MockResponse().setResponseCode(200).setBody(
                            """[{"id":"msg-att-1","attachment_path":"$remoteStoragePath"}]"""
                        )
                    }
                    p.startsWith("/rest/v1/messages?id=eq.msg-att-1") && request.method == "PATCH" -> {
                        if (patchMode == "empty_rls") {
                            MockResponse().setResponseCode(200).setBody("[]")
                        } else {
                            MockResponse().setResponseCode(200).setBody("""[{"id":"msg-att-1","attachment_path":null}]""")
                        }
                    }
                    p.startsWith("/rest/v1/messages?attachment_path=eq.") && request.method == "GET" -> {
                        if (patchMode == "referenced") {
                            MockResponse().setResponseCode(200).setBody("""[{"id":"msg-att-other"}]""")
                        } else {
                            MockResponse().setResponseCode(200).setBody("[]")
                        }
                    }
                    p.startsWith("/storage/v1/object/attachments/") && request.method == "DELETE" -> {
                        deletedStoragePaths += p.removePrefix("/storage/v1/object/attachments/")
                        lastStorageAuthHeader = request.getHeader("Authorization")
                        lastStorageApikeyHeader = request.getHeader("apikey")
                        MockResponse().setResponseCode(200).setBody("""{"message":"deleted"}""")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }

        val repo = createRepository(demoModeAllowed = false)

        // Subcase A: Empty RLS array on PATCH -> PermissionDeniedException, Room & local file untouched, no storage DELETE
        val rlsDeniedRes = repo.deleteSentFile(item, uid)
        assertTrue(rlsDeniedRes.isFailure)
        assertTrue(rlsDeniedRes.exceptionOrNull() is PermissionDeniedException)
        assertEquals(localUriStr, dao.getMessageById(uid, "msg-att-1")?.attachmentPath)
        assertTrue("Local file must remain intact if PATCH denied", localFile.exists())
        assertTrue("Storage DELETE must not be called when PATCH fails", deletedStoragePaths.isEmpty())

        // Subcase B: PATCH succeeds, but another remote message still references the storage object -> keep remote storage object
        patchMode = "referenced"
        val referencedRes = repo.deleteSentFile(item, uid)
        assertTrue(referencedRes.isSuccess)
        assertNull("Room attachmentPath must be cleared", dao.getMessageById(uid, "msg-att-1")?.attachmentPath)
        assertTrue("Storage object must NOT be deleted while referenced remotely", deletedStoragePaths.isEmpty())
        assertFalse("Unreferenced local file is removed once Room has 0 refs", localFile.exists())

        // Re-seed for Subcase C: PATCH succeeds and 0 remote refs -> Storage DELETE executes & local file removed
        val localFile2 = File(attachDir, "doc2.jpg").apply { writeBytes(byteArrayOf(50, 60, 70)) }
        val localUri2 = Uri.fromFile(localFile2).toString()
        val remoteStoragePath2 = "$convId/$uid/doc2.jpg"
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = uid,
                id = "msg-att-2",
                clientId = "cli-att-2",
                conversationId = convId,
                senderId = uid,
                body = "",
                createdAt = "2026-02-01T11:05:00Z",
                attachmentPath = localUri2,
                attachmentKind = "image",
                attachmentName = "doc2.jpg",
                attachmentSize = 3L,
                sendStatus = MessageSendStatus.CONFIRMED.name
            )
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p == "/auth/v1/user" -> MockResponse().setResponseCode(200).setBody("""{"id":"$uid","factors":[]}""")
                    p.startsWith("/rest/v1/messages?id=eq.msg-att-2") && request.method == "GET" ->
                        MockResponse().setResponseCode(200).setBody("""[{"id":"msg-att-2","attachment_path":"$remoteStoragePath2"}]""")
                    p.startsWith("/rest/v1/messages?id=eq.msg-att-2") && request.method == "PATCH" ->
                        MockResponse().setResponseCode(200).setBody("""[{"id":"msg-att-2","attachment_path":null}]""")
                    p.startsWith("/rest/v1/messages?attachment_path=eq.") && request.method == "GET" ->
                        MockResponse().setResponseCode(200).setBody("[]")
                    p.startsWith("/storage/v1/object/attachments/") && request.method == "DELETE" -> {
                        deletedStoragePaths += p.removePrefix("/storage/v1/object/attachments/")
                        lastStorageAuthHeader = request.getHeader("Authorization")
                        lastStorageApikeyHeader = request.getHeader("apikey")
                        MockResponse().setResponseCode(200).setBody("""{"message":"deleted"}""")
                    }
                    else -> MockResponse().setResponseCode(200).setBody("[]")
                }
            }
        }
        patchMode = "unreferenced"
        val fullDeleteRes = repo.deleteSentFile(SentFileItem("msg-att-2", "doc2.jpg", 3L, localUri2, convId), uid)
        assertTrue(fullDeleteRes.isSuccess)
        assertEquals(listOf(remoteStoragePath2), deletedStoragePaths)
        assertEquals(publishableKey, lastStorageApikeyHeader)
        assertTrue(lastStorageAuthHeader?.startsWith("Bearer ") == true)
        assertNull(dao.getMessageById(uid, "msg-att-2")?.attachmentPath)
        assertFalse(localFile2.exists())
    }

    @Test
    fun `4_media_grin_renderer_and_per_user_grin_notifs_isolation`() = runBlocking {
        // Part A: MediaGrinRenderer bakes aspect, EXIF rotation, zoom, pan, and stickers into JPEG
        val renderDir = File(context.cacheDir, "render_test").apply { mkdirs() }
        val srcFile = File(renderDir, "exif_sample.jpg")
        val rawBmp = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val c = Canvas(rawBmp)
        c.drawColor(Color.BLUE)
        val topPaint = Paint().apply { color = Color.RED }
        c.drawRect(0f, 0f, 80f, 20f, topPaint)
        srcFile.outputStream().use { out ->
            rawBmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        rawBmp.recycle()

        val exif = ExifInterface(srcFile.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()

        val testProvider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
            override fun getType(uri: Uri) = "image/jpeg"
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                val target = if (uri.lastPathSegment == "missing.jpg") {
                    throw IllegalStateException("missing")
                } else {
                    srcFile
                }
                return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }
        val info = ProviderInfo().apply {
            authority = "com.ogrin.test.renderer"
            exported = false
        }
        testProvider.attachInfo(context, info)
        ShadowContentResolver.registerProviderInternal("com.ogrin.test.renderer", testProvider)

        val validUri = Uri.parse("content://com.ogrin.test.renderer/exif_sample.jpg")
        val preview = IntSize(360, 640)

        val res916 = MediaGrinRenderer.renderCroppedImageGrin(
            context = context,
            sourceUri = validUri,
            aspect = "9:16",
            zoom = 1.8f,
            panX = -15f,
            panY = 20f,
            previewSize = preview,
            stickers = listOf("✨", "🎉")
        )
        assertTrue("9:16 render should succeed: ${res916.exceptionOrNull()}", res916.isSuccess)
        val bytes916 = res916.getOrThrow()
        assertTrue(bytes916.size > 100)
        assertEquals(0xFF.toByte(), bytes916[0])
        assertEquals(0xD8.toByte(), bytes916[1])
        val bmp916 = BitmapFactory.decodeByteArray(bytes916, 0, bytes916.size)
        assertNotNull(bmp916)
        assertEquals(1080, bmp916.width)
        assertEquals(1920, bmp916.height)
        bmp916.recycle()

        val res1x1 = MediaGrinRenderer.renderCroppedImageGrin(context, validUri, "1:1", 1f, 0f, 0f, preview)
        assertTrue(res1x1.isSuccess)
        val bmp1x1 = BitmapFactory.decodeByteArray(res1x1.getOrThrow(), 0, res1x1.getOrThrow().size)
        assertEquals(1080, bmp1x1.width)
        assertEquals(1080, bmp1x1.height)
        bmp1x1.recycle()

        val resOrig = MediaGrinRenderer.renderCroppedImageGrin(context, validUri, "orig", 1f, 0f, 0f, preview)
        assertTrue(resOrig.isSuccess)
        val bmpOrig = BitmapFactory.decodeByteArray(resOrig.getOrThrow(), 0, resOrig.getOrThrow().size)
        assertEquals(1080, bmpOrig.width)
        assertEquals(1440, bmpOrig.height)
        bmpOrig.recycle()

        val invalidRes = MediaGrinRenderer.renderCroppedImageGrin(
            context,
            Uri.parse("content://com.ogrin.test.renderer/missing.jpg"),
            "9:16",
            1f,
            0f,
            0f,
            preview
        )
        assertTrue("Invalid source URI must fail cleanly", invalidRes.isFailure)

        // Part B: Per-user grinNotifsFlow isolation and cleanup on local account deletion
        val repo = createRepository(client = createUnconfiguredClient(), demoModeAllowed = true)
        assertFalse("Logged-out grinNotifsFlow must be false", repo.grinNotifsFlow.first())

        val sessA = UserSession("user-a", "a@ogrin.app", isRemote = false, mfaGatePassed = true)
        val sessB = UserSession("user-b", "b@ogrin.app", isRemote = false, mfaGatePassed = true)

        sessionStore.saveSession(sessA)
        repo.setGrinNotifs("user-a", true)
        assertTrue(repo.grinNotifsFlow.first())

        // Cross-account write for user-b while user-a is active is ignored
        repo.setGrinNotifs("user-b", true)
        assertFalse(sessionStore.observeGrinNotifs("user-b").first())

        // Switch to user-b -> false by default
        sessionStore.saveSession(sessB)
        assertFalse("User B must not inherit User A's grin notification setting", repo.grinNotifsFlow.first())

        // Switch back to user-a -> still true
        sessionStore.saveSession(sessA)
        assertTrue(repo.grinNotifsFlow.first())

        // Local deleteMyAccount for user-a clears user-a's scoped DataStore keys
        assertTrue(repo.deleteMyAccount().isSuccess)
        assertFalse(repo.grinNotifsFlow.first())
        assertFalse(sessionStore.observeGrinNotifs("user-a").first())
    }
}
