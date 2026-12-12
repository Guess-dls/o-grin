package com.ogrin.app.data.local

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import com.ogrin.app.data.model.*
import com.ogrin.app.data.remote.SupabaseRestClient
import com.ogrin.app.data.repository.OGrinRepository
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
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalFileIsolationStep2BTest {

    private lateinit var context: Context
    private lateinit var db: OGrinDatabase
    private lateinit var dao: OGrinDao
    private lateinit var sessionStore: SessionPreferencesStore
    private lateinit var server: MockWebServer

    private val uidA = "user-a-2b"
    private val uidB = "user-b-2b"
    private val convId = "conv-ab-2b"
    private val publishableKey = "sb_publishable_step2b_key"
    private val nowEpochSec = 1_800_000_000L

    private class FakePickerContentProvider(
        private val backingDir: File
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val file = File(backingDir, uri.lastPathSegment ?: "picker.bin")
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val cursor = MatrixCursor(cols)
            val row = Array<Any?>(cols.size) { index ->
                when (cols[index]) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            }
            cursor.addRow(row)
            return cursor
        }

        override fun getType(uri: Uri): String {
            val name = uri.lastPathSegment.orEmpty().lowercase()
            return when {
                name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
                name.endsWith(".png") -> "image/png"
                name.endsWith(".json") -> "application/json"
                name.endsWith(".m4a") -> "audio/mp4"
                else -> "application/octet-stream"
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File(backingDir, uri.lastPathSegment ?: "picker.bin")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    private lateinit var externalPickerDir: File

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, OGrinDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        sessionStore = SessionPreferencesStore(context)
        sessionStore.saveSession(null)

        externalPickerDir = File(context.cacheDir, "external_picker_test_files").apply {
            deleteRecursively()
            mkdirs()
        }
        File(context.filesDir, "ogrin_media").deleteRecursively()
        File(context.cacheDir, "voice_notes").deleteRecursively()
        File(context.cacheDir, "ogrin_exports").deleteRecursively()
        File(context.cacheDir, "coil_cache").deleteRecursively()
        File(context.cacheDir, "image_cache").deleteRecursively()

        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/auth/v1/logout") -> MockResponse().setResponseCode(204)
                    path.startsWith("/auth/v1/user") -> MockResponse().setResponseCode(200).setBody("""{"id":"u","factors":[]}""")
                    path.startsWith("/storage/v1/object/") -> MockResponse().setResponseCode(200).setBody("{}")
                    path.startsWith("/rest/v1/") -> MockResponse().setResponseCode(200).setBody("[]")
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        sessionStore.saveSession(null)
        db.close()
        server.shutdown()
        externalPickerDir.deleteRecursively()
        File(context.filesDir, "ogrin_media").deleteRecursively()
        File(context.cacheDir, "voice_notes").deleteRecursively()
        File(context.cacheDir, "ogrin_exports").deleteRecursively()
        File(context.cacheDir, "coil_cache").deleteRecursively()
        File(context.cacheDir, "image_cache").deleteRecursively()
        Unit
    }

    private fun makeJwt(sub: String, aal: String = "aal1"): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"$sub","exp":${nowEpochSec + 3600},"aal":"$aal"}""".toByteArray())
        return "$header.$payload.sig_$sub"
    }

    private fun createClient(configured: Boolean = true): SupabaseRestClient {
        val directHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .build()
        val baseUrl = if (configured) server.url("/").toString().trimEnd('/') else ""
        return SupabaseRestClient(
            rawBaseUrl = baseUrl,
            publishableKey = if (configured) publishableKey else "",
            clockSeconds = { nowEpochSec },
            httpClient = directHttp
        )
    }

    private fun createRepository(
        configured: Boolean = true,
        online: () -> Boolean = { true }
    ): OGrinRepository {
        return OGrinRepository(
            context = context,
            dao = dao,
            sessionStore = sessionStore,
            supabase = createClient(configured),
            isOnlineOverride = online
        )
    }

    private suspend fun setSessionFor(userId: String, remote: Boolean = true) {
        sessionStore.saveSession(
            UserSession(
                userId = userId,
                email = "$userId@ogrin.app",
                accessToken = makeJwt(userId, "aal2"),
                refreshToken = "rt_$userId",
                expiresAtEpochSec = nowEpochSec + 3600,
                aal = "aal2",
                isRemote = remote,
                mfaGatePassed = true
            )
        )
    }

    private fun registerExternalProvider(authority: String = "com.android.providers.media.documents") {
        val provider = FakePickerContentProvider(externalPickerDir)
        val info = android.content.pm.ProviderInfo().apply {
            this.authority = authority
            this.packageName = "com.android.providers.media"
            this.exported = true
        }
        provider.attachInfo(context, info)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private suspend fun seedUserMedia(
        ownerId: String,
        sendStatus: MessageSendStatus = MessageSendStatus.CONFIRMED,
        useAbsolutePath: Boolean = false
    ): Triple<File, File, File> {
        val now = Instant.now().toString()
        dao.upsertProfile(ProfileEntity(ownerId, ownerId, ownerId, "User $ownerId", null, now))
        dao.upsertConversation(ConversationEntity(ownerId, convId, now, now))
        dao.upsertMember(ConversationMemberEntity(ownerId, convId, ownerId, isAdmin = true, lastReadAt = now))

        val avatarFile = File(context.filesDir, "ogrin_media/avatars/$ownerId/avatar.jpg").apply {
            parentFile?.mkdirs()
            writeText("avatar-$ownerId")
        }.canonicalFile
        val avatarRef = if (useAbsolutePath) avatarFile.path else avatarFile.toURI().toString()
        dao.upsertProfile(ProfileEntity(ownerId, ownerId, ownerId, "User $ownerId", avatarRef, now))

        val attachFile = File(context.filesDir, "ogrin_media/attachments/$convId/$ownerId/doc-$sendStatus.jpg").apply {
            parentFile?.mkdirs()
            writeText("attach-$ownerId")
        }.canonicalFile
        val attachRef = if (useAbsolutePath) attachFile.path else attachFile.toURI().toString()
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = ownerId,
                id = "msg-$ownerId",
                clientId = "client-$ownerId",
                conversationId = convId,
                senderId = ownerId,
                body = "",
                createdAt = now,
                attachmentPath = attachRef,
                attachmentKind = "image",
                attachmentName = attachFile.name,
                attachmentSize = attachFile.length(),
                sendStatus = sendStatus.name
            )
        )

        val grinFile = File(context.filesDir, "ogrin_media/grins/$ownerId/grin.jpg").apply {
            parentFile?.mkdirs()
            writeText("grin-$ownerId")
        }.canonicalFile
        val grinRef = if (useAbsolutePath) grinFile.path else grinFile.toURI().toString()
        dao.upsertGrin(
            DailyGrinEntity(
                ownerUserId = ownerId,
                id = "grin-$ownerId",
                authorId = ownerId,
                kind = "image",
                mediaPath = grinRef,
                createdAt = now,
                expiresAt = Instant.now().plusSeconds(3600).toString()
            )
        )
        return Triple(avatarFile, attachFile, grinFile)
    }

    @Test
    fun `1_account A cannot access or read account B files`() = runBlocking {
        val repo = createRepository()
        val (bAvatar, bAttach, bGrin) = seedUserMedia(uidB)
        seedUserMedia(uidA)
        setSessionFor(uidA)

        assertFalse(repo.canAccessLocalFile(uidA, bAvatar.toURI().toString()))
        assertFalse(repo.canAccessLocalFile(uidA, bAttach.path))
        assertFalse(repo.canAccessLocalFile(uidA, bGrin.toURI().toString()))
        assertNull(repo.resolveAuthorizedLocalFile(uidA, bAttach.toURI().toString()))

        val readAttempt = repo.readAuthorizedAttachmentBytes(uidA, bAttach.toURI().toString())
        assertTrue(readAttempt.isFailure)
        assertTrue(readAttempt.exceptionOrNull() is PermissionDeniedException)

        assertNull(repo.buildAuthorizedImageRequest(uidA, bAvatar.toURI().toString()))
        assertNull(repo.buildAuthorizedImageRequest(uidA, bGrin.path))

        assertFalse(repo.canAccessLocalFile(uidB, bAttach.toURI().toString()))
        assertNull(repo.buildAuthorizedImageRequest(uidB, bAvatar.toURI().toString()))
    }

    @Test
    fun `2_logged out user cannot access or read any private local file`() = runBlocking {
        val repo = createRepository()
        val (aAvatar, aAttach, aGrin) = seedUserMedia(uidA)
        val aVoice = File(context.cacheDir, "voice_notes/$uidA/note.m4a").apply {
            parentFile?.mkdirs()
            writeText("voice-a")
        }
        val aExport = File(context.cacheDir, "ogrin_exports/$uidA/ogrin-conversations.json").apply {
            parentFile?.mkdirs()
            writeText("{}")
        }

        sessionStore.saveSession(null)

        assertFalse(repo.canAccessLocalFile(uidA, aAvatar.toURI().toString()))
        assertFalse(repo.canAccessLocalFile(uidA, aAttach.path))
        assertFalse(repo.canAccessLocalFile(uidA, aGrin.toURI().toString()))
        assertFalse(repo.canAccessLocalFile(uidA, aVoice.toURI().toString()))
        assertFalse(repo.canShareExportFile(uidA, aExport))
        assertNull(repo.resolveAuthorizedLocalFile(uidA, aAttach.toURI().toString()))
        assertNull(repo.buildAuthorizedImageRequest(uidA, aAvatar.toURI().toString()))
        assertTrue(repo.readAuthorizedAttachmentBytes(uidA, aAttach.path).isFailure)
        assertTrue(repo.exportPersonalArchiveJson(uidA).isFailure)
        assertTrue(repo.createVoiceNoteTempFile(uidA).isFailure)
    }

    @Test
    fun `3_absolute paths outside authorized directories and spoofed schemes are denied`() = runBlocking {
        val repo = createRepository()
        val (aAvatar, _, _) = seedUserMedia(uidA)
        setSessionFor(uidA)

        assertTrue(repo.canAccessLocalFile(uidA, aAvatar.toURI().toString()))
        assertTrue(repo.canAccessLocalFile(uidA, aAvatar.path))

        val unreferencedInAvatars = File(context.filesDir, "ogrin_media/avatars/$uidA/orphan.jpg").apply {
            parentFile?.mkdirs()
            writeText("orphan")
        }
        val forbiddenPaths = listOf(
            "/etc/passwd",
            "/data/local/tmp/leak.txt",
            context.getDatabasePath("ogrin_database.db").absolutePath,
            "FILE://${unreferencedInAvatars.absolutePath}",
            unreferencedInAvatars.absolutePath,
            "ogrin_media/avatars/$uidA/avatar.jpg"
        )

        for (p in forbiddenPaths) {
            assertTrue("Should be classified as local path: $p", repo.isLocalPathReference(p))
            assertFalse("Should deny access to: $p", repo.canAccessLocalFile(uidA, p))
            assertNull("Should deny Coil request for: $p", repo.buildAuthorizedImageRequest(uidA, p))
            assertTrue("Should deny byte read for: $p", repo.readAuthorizedAttachmentBytes(uidA, p).isFailure)
        }
    }

    @Test
    fun `4_path traversal with dotdot and encoded sequences is denied`() = runBlocking {
        val repo = createRepository()
        seedUserMedia(uidA)
        val (bAvatar, bAttach, _) = seedUserMedia(uidB)
        setSessionFor(uidA)

        val traversalCandidates = listOf(
            "${context.filesDir}/ogrin_media/avatars/$uidA/../$uidB/${bAvatar.name}",
            "file://${context.filesDir}/ogrin_media/avatars/$uidA/../$uidB/${bAvatar.name}",
            "file://${context.filesDir}/ogrin_media/attachments/$convId/$uidA/../$uidB/${bAttach.name}",
            "file://${context.filesDir}/ogrin_media/avatars/$uidA/%2e%2e/$uidB/${bAvatar.name}",
            "file://${context.filesDir}/ogrin_media/avatars/$uidA/%2E%2E/$uidA/avatar.jpg",
            "${context.filesDir}/ogrin_media/avatars/$uidA/sub/../avatar.jpg",
            "file://localhost${context.filesDir}/ogrin_media/avatars/$uidA/avatar.jpg"
        )

        for (candidate in traversalCandidates) {
            assertNull("Canonical resolution must fail for $candidate", LocalFileGuard.resolveCanonicalLocalFile(context, candidate))
            assertFalse("Access must fail for $candidate", repo.canAccessLocalFile(uidA, candidate))
            assertNull("ImageRequest must fail for $candidate", repo.buildAuthorizedImageRequest(uidA, candidate))
        }
    }

    @Test
    fun `5_coil image loader isolates caches per user and invalidates on session change`() = runBlocking {
        val repo = createRepository(configured = false)
        val (aAvatar, _, _) = seedUserMedia(uidA)
        val (bAvatar, _, _) = seedUserMedia(uidB)

        val legacyCache = File(context.cacheDir, "image_cache").apply { mkdirs() }
        File(legacyCache, "legacy_entry").writeText("stale")

        val loaderA = repo.getScopedImageLoader(uidA)
        val loaderB = repo.getScopedImageLoader(uidB)
        assertNotSame(loaderA, loaderB)
        assertTrue(File(context.cacheDir, "coil_cache/$uidA").exists())
        assertTrue(File(context.cacheDir, "coil_cache/$uidB").exists())

        setSessionFor(uidA, remote = false)
        val localReqA = repo.buildAuthorizedImageRequest(uidA, aAvatar.toURI().toString())
        assertNotNull(localReqA)
        assertEquals("$uidA::${aAvatar.canonicalPath}", localReqA!!.memoryCacheKey?.key)
        assertEquals(CachePolicy.DISABLED, localReqA.diskCachePolicy)

        val remoteUrl = "https://cdn.ogrin.app/storage/v1/object/sign/avatars/shared.jpg?token=1"
        val remoteReqA = repo.buildAuthorizedImageRequest(uidA, remoteUrl)
        assertNotNull(remoteReqA)
        assertEquals("$uidA::$remoteUrl", remoteReqA!!.memoryCacheKey?.key)
        assertEquals("$uidA::$remoteUrl", remoteReqA.diskCacheKey)

        val markerA = File(context.cacheDir, "coil_cache/$uidA/entry_a.tmp").apply { writeText("cached-a") }
        assertTrue(markerA.exists())

        val credBHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest("password123".toByteArray())
            .joinToString("") { "%02x".format(it) }
        dao.upsertCredential(LocalCredentialEntity("b@ogrin.app", uidB, credBHash))

        val signInRes = repo.signIn("b@ogrin.app", "password123")
        assertTrue(signInRes.isSuccess)
        assertFalse("Account A Coil cache must be cleared on switch", File(context.cacheDir, "coil_cache/$uidA").exists())
        assertFalse("Legacy shared image_cache must be removed", legacyCache.exists())

        val remoteReqB = repo.buildAuthorizedImageRequest(uidB, remoteUrl)
        assertNotNull(remoteReqB)
        assertEquals("$uidB::$remoteUrl", remoteReqB!!.memoryCacheKey?.key)
        assertNotEquals(remoteReqA.memoryCacheKey?.key, remoteReqB.memoryCacheKey?.key)
        assertNull("Account B must not load Account A local avatar", repo.buildAuthorizedImageRequest(uidB, aAvatar.toURI().toString()))
        assertNotNull(repo.buildAuthorizedImageRequest(uidB, bAvatar.toURI().toString()))
    }

    @Test
    fun `6_voice notes are isolated per userId validated on send and cleaned on logout`() = runBlocking {
        val repo = createRepository()
        seedUserMedia(uidA)
        seedUserMedia(uidB)
        setSessionFor(uidA)

        val voiceA = repo.createVoiceNoteTempFile(uidA).getOrThrow()
        assertTrue(voiceA.canonicalPath.startsWith(File(context.cacheDir, "voice_notes/$uidA").canonicalPath + File.separator))
        voiceA.writeBytes("audio-a".toByteArray())

        assertTrue(repo.createVoiceNoteTempFile(uidB).isFailure)

        val voiceB = File(context.cacheDir, "voice_notes/$uidB/secret.m4a").apply {
            parentFile?.mkdirs()
            writeBytes("audio-b".toByteArray())
        }
        val outsideVoice = File(context.cacheDir, "outside.m4a").apply { writeBytes("outside".toByteArray()) }

        assertTrue(repo.sendRecordedAudioFile(uidA, convId, voiceB).isFailure)
        assertTrue(repo.sendRecordedAudioFile(uidA, convId, outsideVoice).isFailure)

        val sendRes = repo.sendRecordedAudioFile(uidA, convId, voiceA)
        assertTrue("Sending owned voice note should succeed: ${sendRes.exceptionOrNull()}", sendRes.isSuccess)
        assertFalse("Temp voice note should be deleted after send", voiceA.exists())
        val persistedAttachments = File(context.filesDir, "ogrin_media/attachments/$convId/$uidA").listFiles()?.toList().orEmpty()
        assertTrue(persistedAttachments.any { it.name.startsWith("vocal-") })

        val unsentVoiceA = repo.createVoiceNoteTempFile(uidA).getOrThrow().apply { writeBytes("draft".toByteArray()) }
        val legacyRootVoice = File(context.cacheDir, "voice_notes/legacy.m4a").apply {
            parentFile?.mkdirs()
            writeBytes("legacy".toByteArray())
        }
        repo.signOut()

        assertFalse(unsentVoiceA.exists())
        assertFalse(File(context.cacheDir, "voice_notes/$uidA").exists())
        assertFalse(legacyRootVoice.exists())
        assertTrue("Account B voice dir must not be deleted by Account A logout", voiceB.exists())
    }

    @Test
    fun `7_legitimate external content URIs work and dangerous URIs plus broad FileProvider fail`() = runBlocking {
        registerExternalProvider("com.android.providers.media.documents")
        val repo = createRepository()
        seedUserMedia(uidA)
        setSessionFor(uidA)

        val imgFile = File(externalPickerDir, "photo.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val archiveFile = File(externalPickerDir, "backup.json").apply {
            writeText("""{"format":"ogrin-personal-archive","version":1,"exported_at":"2026-01-01T00:00:00Z","messages":[{"id":"m1","conversation_id":"$convId","body":"Salut","created_at":"2026-01-01T00:00:00Z","sender_id":"$uidA"}]}""")
        }
        val externalImgUri = Uri.parse("content://com.android.providers.media.documents/document/${imgFile.name}")
        val externalArchiveUri = Uri.parse("content://com.android.providers.media.documents/document/${archiveFile.name}")

        assertTrue(repo.updateAvatar(uidA, externalImgUri).isSuccess)
        assertTrue(repo.sendAttachmentUri(uidA, convId, externalImgUri, "image/jpeg", false).isSuccess)
        assertTrue(repo.publishMediaGrin(uidA, "image", null, externalImgUri, "Hi", "#FFFFFF").isSuccess)
        assertTrue(repo.restorePersonalArchive(uidA, externalArchiveUri).isSuccess)

        val privateSecret = File(context.filesDir, "ogrin_media/avatars/$uidB/secret.jpg").apply {
            parentFile?.mkdirs()
            writeText("secret")
        }
        val exportFile = repo.exportPersonalArchiveJson(uidA).getOrThrow()
        val exportUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportFile)

        val dangerousUris = listOf(
            Uri.fromFile(privateSecret),
            exportUri,
            Uri.parse("content://com.android.providers.media.documents/../$uidB/photo.jpg"),
            Uri.parse("content://com.android.providers.media.documents/%2e%2e/photo.jpg")
        )
        for (badUri in dangerousUris) {
            assertTrue("updateAvatar must reject $badUri", repo.updateAvatar(uidA, badUri).isFailure)
            assertTrue("sendAttachmentUri must reject $badUri", repo.sendAttachmentUri(uidA, convId, badUri, "image/jpeg", false).isFailure)
            assertTrue("publishMediaGrin must reject $badUri", repo.publishMediaGrin(uidA, "image", null, badUri, "Hi", "#FFFFFF").isFailure)
            assertTrue("restorePersonalArchive must reject $badUri", repo.restorePersonalArchive(uidA, badUri).isFailure)
        }

        assertTrue(repo.canShareExportFile(uidA, exportFile))
        val unsharedVoice = File(context.cacheDir, "voice_notes/$uidA/v.m4a").apply { parentFile?.mkdirs(); writeText("v") }
        val voiceProviderErr = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", unsharedVoice)
        }
        assertTrue("FileProvider must refuse voice_notes path", voiceProviderErr.exceptionOrNull() is IllegalArgumentException)
        val mediaProviderErr = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", privateSecret)
        }
        assertTrue("FileProvider must refuse filesDir/ogrin_media path", mediaProviderErr.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `8_pending and failed attachments remain intact across deleteSentFile and account switch`() = runBlocking {
        val repo = createRepository(configured = false)
        val (_, pendingFile, _) = seedUserMedia(uidA, sendStatus = MessageSendStatus.PENDING)
        assertTrue(pendingFile.exists())

        setSessionFor(uidA, remote = false)
        val pendingItem = SentFileItem("msg-$uidA", pendingFile.name, pendingFile.length(), pendingFile.toURI().toString(), convId)
        val delRes = repo.deleteSentFile(pendingItem, uidA)
        assertTrue("PENDING attachment must not be deleted", delRes.isFailure)
        assertTrue("Disk file of PENDING attachment must survive", pendingFile.exists())
        assertNotNull(dao.getMessageById(uidA, "msg-$uidA")?.attachmentPath)

        dao.upsertMessage(dao.getMessageById(uidA, "msg-$uidA")!!.copy(sendStatus = MessageSendStatus.FAILED.name))
        assertTrue(repo.deleteSentFile(pendingItem, uidA).isFailure)
        assertTrue(pendingFile.exists())

        repo.signOut()
        setSessionFor(uidB, remote = false)
        assertTrue("Logout / switching account must preserve PENDING/FAILED attachment on disk", pendingFile.exists())
        assertNotNull("Room row for A must remain isolated and intact", dao.getMessageById(uidA, "msg-$uidA")?.attachmentPath)
    }

    @Test
    fun `9_deleteSentFile deletes owned confirmed files even with raw path and never touches other accounts or outside files`() = runBlocking {
        val repo = createRepository(configured = false)
        val (_, aAttachAbs, _) = seedUserMedia(uidA, sendStatus = MessageSendStatus.CONFIRMED, useAbsolutePath = true)
        val (_, bAttach, _) = seedUserMedia(uidB, sendStatus = MessageSendStatus.CONFIRMED)
        val outsideFile = File(context.cacheDir, "system_outside_file.txt").apply { writeText("keep-me") }

        setSessionFor(uidA, remote = false)

        val forgedItemB = SentFileItem("msg-$uidB", bAttach.name, bAttach.length(), bAttach.toURI().toString(), convId)
        assertTrue(repo.deleteSentFile(forgedItemB, uidA).isFailure)
        assertTrue(bAttach.exists())

        val dupMsg = dao.getMessageById(uidA, "msg-$uidA")!!.copy(id = "msg-a-dup", clientId = "client-a-dup")
        dao.upsertMessage(dupMsg)

        val forgedPathForMsgA = SentFileItem("msg-$uidA", aAttachAbs.name, aAttachAbs.length(), outsideFile.absolutePath, convId)
        assertTrue(repo.deleteSentFile(forgedPathForMsgA, uidA).isSuccess)
        assertTrue("Outside file in forged SentFileItem must never be touched", outsideFile.exists())
        assertTrue("Shared file still referenced by msg-a-dup must stay on disk", aAttachAbs.exists())

        val dupItem = SentFileItem("msg-a-dup", aAttachAbs.name, aAttachAbs.length(), aAttachAbs.path, convId)
        assertTrue(repo.deleteSentFile(dupItem, uidA).isSuccess)
        assertFalse("Last reference cleared -> local confirmed file must be deleted from disk", aAttachAbs.exists())
        assertTrue("Account B file must still exist", bAttach.exists())
    }

    @Test
    fun `10_switching accounts leaves zero stale private media or exports visible and restores own on return`() = runBlocking {
        val repo = createRepository(configured = false)
        val (aAvatar, aAttach, aGrin) = seedUserMedia(uidA, sendStatus = MessageSendStatus.PENDING)
        val (bAvatar, bAttach, bGrin) = seedUserMedia(uidB, sendStatus = MessageSendStatus.CONFIRMED)

        setSessionFor(uidA, remote = false)
        val aExport = repo.exportPersonalArchiveJson(uidA).getOrThrow()
        val aVoice = repo.createVoiceNoteTempFile(uidA).getOrThrow().apply { writeText("a-voice") }
        repo.getScopedImageLoader(uidA)
        assertTrue(aExport.exists())
        assertTrue(aVoice.exists())
        assertNotNull(repo.buildAuthorizedImageRequest(uidA, aAvatar.toURI().toString()))

        repo.signOut()
        setSessionFor(uidB, remote = false)

        assertFalse(aExport.exists())
        assertFalse(aVoice.exists())
        assertFalse(File(context.cacheDir, "coil_cache/$uidA").exists())

        assertNull(repo.buildAuthorizedImageRequest(uidB, aAvatar.toURI().toString()))
        assertNull(repo.buildAuthorizedImageRequest(uidB, aAttach.toURI().toString()))
        assertNull(repo.buildAuthorizedImageRequest(uidB, aGrin.toURI().toString()))
        assertFalse(repo.canAccessLocalFile(uidB, aAttach.toURI().toString()))

        assertNotNull(repo.buildAuthorizedImageRequest(uidB, bAvatar.toURI().toString()))
        assertNotNull(repo.buildAuthorizedImageRequest(uidB, bAttach.toURI().toString()))
        assertNotNull(repo.buildAuthorizedImageRequest(uidB, bGrin.toURI().toString()))
        val bGrins = repo.observeGrinGroups(uidB).first()
        assertEquals(listOf(uidB), bGrins.map { it.author.id })

        repo.signOut()
        setSessionFor(uidA, remote = false)
        assertTrue(aAttach.exists())
        assertTrue(repo.canAccessLocalFile(uidA, aAttach.toURI().toString()))
        assertNotNull(repo.buildAuthorizedImageRequest(uidA, aAttach.toURI().toString()))
    }
}
