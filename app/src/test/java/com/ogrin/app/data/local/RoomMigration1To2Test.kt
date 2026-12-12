package com.ogrin.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.ogrin.app.data.model.UserSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomMigration1To2Test {

    private lateinit var context: Context
    private lateinit var sessionStore: SessionPreferencesStore
    private val createdDbs = mutableListOf<String>()

    private val migratedTables = listOf(
        "profiles",
        "conversations",
        "conversation_members",
        "messages",
        "message_reactions",
        "message_views",
        "daily_grins",
        "grin_views",
        "grin_reactions",
        "user_blocks"
    )

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        sessionStore = SessionPreferencesStore(context)
        sessionStore.saveSession(null)
        Unit
    }

    @After
    fun tearDown(): Unit = runBlocking {
        sessionStore.saveSession(null)
        createdDbs.forEach { context.deleteDatabase(it) }
        createdDbs.clear()
        Unit
    }

    private fun createV1Database(dbName: String, seed: (SupportSQLiteDatabase) -> Unit): Map<String, Int> {
        createdDbs.add(dbName)
        context.deleteDatabase(dbName)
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

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        return try {
            val db = helper.writableDatabase
            seed(db)
            countRows(db)
        } finally {
            helper.close()
        }
    }

    private fun countRows(db: SupportSQLiteDatabase): Map<String, Int> {
        return migratedTables.associateWith { table ->
            db.query("SELECT COUNT(*) FROM `$table`").use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }
    }

    private fun distinctOwnerIds(db: SupportSQLiteDatabase, table: String): Set<String> {
        val result = linkedSetOf<String>()
        db.query("SELECT DISTINCT `ownerUserId` FROM `$table`").use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0))
            }
        }
        return result
    }

    private fun openMigratedRoomDb(dbName: String): OGrinDatabase {
        return Room.databaseBuilder(context, OGrinDatabase::class.java, dbName)
            .addMigrations(OGrinDatabase.createMigration1To2(context), OGrinDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
    }

    @Test
    fun `scenarios_1_to_8_and_10_single_account_migration_preserves_all_data_and_survives_restart`(): Unit = runBlocking {
        val uidA = "11111111-1111-4111-8111-111111111111"
        val uidX = "22222222-2222-4222-8222-222222222222"
        val uidY = "33333333-3333-4333-8333-333333333333"
        val uidNadia = "44444444-4444-4444-8444-444444444444"
        val uidB = "99999999-9999-4999-8999-999999999999"
        val dbName = "step2a_scenarios_1_to_8_10.db"

        sessionStore.saveSession(
            UserSession(
                userId = uidA,
                email = "a@ogrin.app",
                accessToken = "jwt_a",
                refreshToken = "rt_a",
                expiresAtEpochSec = 1_900_000_000L,
                aal = "aal1",
                isRemote = true,
                mfaGatePassed = false
            )
        )

        val beforeCounts = createV1Database(dbName) { db ->
            db.execSQL("INSERT INTO `account_details` VALUES ('$uidA', 'Alice', 'Dupont', '+33600000001', 'Bio Alice')")
            db.execSQL("INSERT INTO `user_preferences` VALUES ('$uidA', '{}', '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `local_credentials` VALUES ('a@ogrin.app', '$uidA', 'hash_a')")

            db.execSQL("INSERT INTO `profiles` VALUES ('$uidA', 'alice', 'Alice', 'av/a.jpg', '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidX', 'xavier', 'Xavier', 'av/x.jpg', '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidY', 'yanis', 'Yanis', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidNadia', 'nadia_b', 'Nadia B', NULL, '2026-01-01T00:00:00Z')")

            db.execSQL("INSERT INTO `conversations` VALUES ('conv-ax', '2026-01-01T09:00:00Z', '2026-01-01T10:05:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-ay', '2026-01-01T09:30:00Z', '2026-01-01T10:10:00Z', 1, 300, 0)")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ax', '$uidA', 1, '2026-01-01T10:02:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ax', '$uidX', 0, '2026-01-01T10:01:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ay', '$uidA', 1, '2026-01-01T10:10:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ay', '$uidY', 0, '2026-01-01T10:09:00Z')")

            db.execSQL(
                "INSERT INTO `messages` VALUES ('msg-a-to-x', 'cli-1', 'conv-ax', '$uidA', 'Salut Xavier', '2026-01-01T10:00:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')"
            )
            db.execSQL(
                "INSERT INTO `messages` VALUES ('msg-x-to-a', 'cli-2', 'conv-ax', '$uidX', 'Salut Alice !', '2026-01-01T10:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')"
            )
            db.execSQL(
                "INSERT INTO `messages` VALUES ('local-pending-1', 'cli-pending-1', 'conv-ax', '$uidA', 'Photo en attente', '2026-01-01T10:04:00Z', '/data/local/pending.jpg', 'image/jpeg', 'pending.jpg', 204800, 0, 'user', NULL, NULL, 'PENDING')"
            )
            db.execSQL(
                "INSERT INTO `messages` VALUES ('local-failed-1', 'cli-failed-1', 'conv-ay', '$uidA', 'Echec reseau', '2026-01-01T10:10:00Z', '/data/local/doc.pdf', 'application/pdf', 'doc.pdf', 512000, 0, 'user', NULL, NULL, 'FAILED')"
            )
            db.execSQL("INSERT INTO `message_reactions` VALUES ('msg-x-to-a', '$uidA', '❤️', '2026-01-01T10:02:00Z')")
            db.execSQL("INSERT INTO `message_views` VALUES ('msg-x-to-a', '$uidA', '2026-01-01T10:02:00Z')")
            db.execSQL("INSERT INTO `message_hidden` VALUES ('msg-a-to-x', '$uidA', '2026-01-01T10:03:00Z')")

            db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-by-x', '$uidX', 'text', NULL, 'Grin de X', '#FF5A1F', '#FFFFFF', '2026-01-01T08:00:00Z', '2099-01-01T08:00:00Z')")
            db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-by-a', '$uidA', 'text', NULL, 'Grin de A', '#112233', '#FFFFFF', '2026-01-01T08:30:00Z', '2099-01-01T08:30:00Z')")
            db.execSQL("INSERT INTO `grin_views` VALUES ('grin-by-x', '$uidA', '2026-01-01T09:00:00Z')")
            db.execSQL("INSERT INTO `grin_reactions` VALUES ('greact-1', 'grin-by-x', '$uidA', '🔥', '2026-01-01T09:01:00Z')")

            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidA', '$uidX', '2026-01-01T11:00:00Z')")
            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidY', '$uidA', '2026-01-01T11:05:00Z')")
        }

        val dbV3 = openMigratedRoomDb(dbName)
        try {
            val sqliteV3 = dbV3.openHelper.writableDatabase
            assertEquals(3, sqliteV3.version)

            val afterCounts = countRows(sqliteV3)
            assertEquals(beforeCounts, afterCounts)
            assertEquals(4, afterCounts["profiles"])
            assertEquals(2, afterCounts["conversations"])
            assertEquals(4, afterCounts["conversation_members"])
            assertEquals(4, afterCounts["messages"])
            assertEquals(1, afterCounts["message_reactions"])
            assertEquals(1, afterCounts["message_views"])
            assertEquals(2, afterCounts["daily_grins"])
            assertEquals(1, afterCounts["grin_views"])
            assertEquals(1, afterCounts["grin_reactions"])
            assertEquals(2, afterCounts["user_blocks"])

            migratedTables.forEach { table ->
                val owners = distinctOwnerIds(sqliteV3, table)
                assertEquals("Unexpected owners in $table: $owners", setOf(uidA), owners)
            }

            val dao = dbV3.dao()

            // Verify MIGRATION_2_3 added message_hidden.pendingSync with default 0
            val hiddenRows = dao.observeHiddenMessages(uidA).first()
            assertEquals(1, hiddenRows.size)
            assertFalse(hiddenRows.first().pendingSync)

            val convAxMsgs = dao.observeMessagesForConversation(uidA, "conv-ax").first()
            assertEquals(3, convAxMsgs.size)
            assertEquals(setOf("msg-a-to-x", "msg-x-to-a", "local-pending-1"), convAxMsgs.map { it.id }.toSet())
            val msgXToA = convAxMsgs.first { it.id == "msg-x-to-a" }
            assertEquals(uidX, msgXToA.senderId)
            assertEquals(uidA, msgXToA.ownerUserId)

            val pendingAndFailed = dao.getPendingMessages(uidA)
            assertEquals(2, pendingAndFailed.size)
            val pending = pendingAndFailed.first { it.id == "local-pending-1" }
            assertEquals("PENDING", pending.sendStatus)
            assertEquals("cli-pending-1", pending.clientId)
            assertEquals("2026-01-01T10:04:00Z", pending.createdAt)
            assertEquals("/data/local/pending.jpg", pending.attachmentPath)
            assertEquals("image/jpeg", pending.attachmentKind)
            assertEquals("pending.jpg", pending.attachmentName)
            assertEquals(204800L, pending.attachmentSize)

            val failed = pendingAndFailed.first { it.id == "local-failed-1" }
            assertEquals("FAILED", failed.sendStatus)
            assertEquals("cli-failed-1", failed.clientId)
            assertEquals("2026-01-01T10:10:00Z", failed.createdAt)
            assertEquals("/data/local/doc.pdf", failed.attachmentPath)
            assertEquals("application/pdf", failed.attachmentKind)
            assertEquals("doc.pdf", failed.attachmentName)
            assertEquals(512000L, failed.attachmentSize)

            val activeGrins = dao.observeActiveGrins(uidA, "2026-01-01T09:30:00Z").first()
            assertEquals(setOf("grin-by-x", "grin-by-a"), activeGrins.map { it.id }.toSet())
            val myViews = dao.observeMyGrinViews(uidA).first()
            assertEquals(listOf("grin-by-x"), myViews.map { it.grinId })
            val grinReacts = dao.observeGrinReactionsForGrin(uidA, "grin-by-x").first()
            assertEquals(listOf("🔥"), grinReacts.map { it.emoji })

            val blocks = dao.observeUserBlocks(uidA).first()
            assertEquals(2, blocks.size)
            assertTrue(blocks.any { it.blockerId == uidA && it.blockedId == uidX })
            assertTrue(blocks.any { it.blockerId == uidY && it.blockedId == uidA })

            val nadia = dao.getProfile(uidA, uidNadia)
            assertNotNull(nadia)
            assertEquals("nadia_b", nadia?.username)

            val memberships = dao.getMyMemberships(uidA)
            assertEquals(setOf("conv-ax", "conv-ay"), memberships.map { it.conversationId }.toSet())

            assertTrue(dao.getMyMemberships(uidB).isEmpty())
            assertTrue(dao.getPendingMessages(uidB).isEmpty())
            assertNull(dao.getProfile(uidB, uidA))
            assertTrue(dao.getMyMemberships(uidX).isEmpty())
        } finally {
            dbV3.close()
        }

        val reopenedDb = openMigratedRoomDb(dbName)
        try {
            val reopenedSqlite = reopenedDb.openHelper.readableDatabase
            assertEquals(3, reopenedSqlite.version)
            assertEquals(beforeCounts, countRows(reopenedSqlite))

            val daoAfterRestart = reopenedDb.dao()
            assertEquals(2, daoAfterRestart.getPendingMessages(uidA).size)
            assertEquals(2, daoAfterRestart.observeUserBlocks(uidA).first().size)
            assertNotNull(daoAfterRestart.getProfile(uidA, uidNadia))
            assertEquals(1, daoAfterRestart.observeMyGrinViews(uidA).first().size)
            assertTrue(daoAfterRestart.getMyMemberships(uidB).isEmpty())
        } finally {
            reopenedDb.close()
        }
        Unit
    }

    @Test
    fun `scenario_9a_orphan_rows_in_single_account_db_are_quarantined_without_deletion_or_leak`(): Unit = runBlocking {
        val uidA = "11111111-1111-4111-8111-111111111111"
        val uidX = "22222222-2222-4222-8222-222222222222"
        val uidY = "33333333-3333-4333-8333-333333333333"
        val dbName = "step2a_scenario_9a_orphans.db"

        sessionStore.saveSession(
            UserSession(userId = uidA, email = "a@ogrin.app", isRemote = true)
        )

        val beforeCounts = createV1Database(dbName) { db ->
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidA', 'alice', 'Alice', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-valid', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-no-members', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-foreign', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-valid', '$uidA', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-valid', '$uidX', 0, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-foreign', '$uidX', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-foreign', '$uidY', 0, '2026-01-01T00:00:00Z')")

            db.execSQL("INSERT INTO `messages` VALUES ('msg-valid', 'c1', 'conv-valid', '$uidX', 'Valid msg', '2026-01-01T00:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-orphan-conv', 'c2', 'conv-ghost', '$uidX', 'Orphan msg', '2026-01-01T00:02:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-foreign', 'c3', 'conv-foreign', '$uidY', 'Foreign msg', '2026-01-01T00:03:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-a-pending-orphan-conv', 'c4', 'conv-ghost', '$uidA', 'Pending local', '2026-01-01T00:04:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'PENDING')")

            db.execSQL("INSERT INTO `message_reactions` VALUES ('msg-ghost', '$uidA', '👍', '2026-01-01T00:05:00Z')")
            db.execSQL("INSERT INTO `message_views` VALUES ('msg-ghost', '$uidA', '2026-01-01T00:05:00Z')")
            db.execSQL("INSERT INTO `grin_views` VALUES ('grin-ghost', '$uidA', '2026-01-01T00:05:00Z')")
            db.execSQL("INSERT INTO `grin_reactions` VALUES ('gr-ghost', 'grin-ghost', '$uidA', '😂', '2026-01-01T00:05:00Z')")
            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidX', '$uidY', '2026-01-01T00:05:00Z')")
        }

        val dbV3 = openMigratedRoomDb(dbName)
        try {
            val sqliteV3 = dbV3.openHelper.writableDatabase
            val afterCounts = countRows(sqliteV3)
            assertEquals(beforeCounts, afterCounts)

            val dao = dbV3.dao()
            assertEquals(listOf("conv-valid"), dao.getMyMemberships(uidA).map { it.conversationId })
            val aMessages = dao.getAllNonDeletedMessages(uidA).map { it.id }.toSet()
            assertEquals(setOf("msg-valid", "msg-a-pending-orphan-conv"), aMessages)

            assertTrue(dao.getMyMemberships(uidX).isEmpty())
            assertTrue(dao.getMyMemberships(uidY).isEmpty())
            assertTrue(dao.observeUserBlocks(uidA).first().isEmpty())
            assertTrue(dao.observeUserBlocks(uidX).first().isEmpty())
            assertTrue(dao.observeMyGrinViews(uidA).first().isEmpty())

            sqliteV3.query(
                "SELECT `id` FROM `conversations` WHERE `ownerUserId` = ?",
                arrayOf<Any>(OGrinDatabase.UNCLAIMED_OWNER_ID)
            ).use { c ->
                val ids = mutableSetOf<String>()
                while (c.moveToNext()) ids.add(c.getString(0))
                assertEquals(setOf("conv-no-members", "conv-foreign"), ids)
            }
            sqliteV3.query(
                "SELECT `id` FROM `messages` WHERE `ownerUserId` = ?",
                arrayOf<Any>(OGrinDatabase.UNCLAIMED_OWNER_ID)
            ).use { c ->
                val ids = mutableSetOf<String>()
                while (c.moveToNext()) ids.add(c.getString(0))
                assertEquals(setOf("msg-orphan-conv", "msg-foreign"), ids)
            }
        } finally {
            dbV3.close()
        }
        Unit
    }

    @Test
    fun `scenario_9b_ambiguous_db_without_session_or_local_proof_never_uses_senderId_or_authorId_and_quarantines_all`(): Unit = runBlocking {
        val uidA = "11111111-1111-4111-8111-111111111111"
        val uidX = "22222222-2222-4222-8222-222222222222"
        val dbName = "step2a_scenario_9b_unprovable.db"

        sessionStore.saveSession(null)

        val beforeCounts = createV1Database(dbName) { db ->
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidA', 'alice', 'Alice', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidX', 'xavier', 'Xavier', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-1', '2026-01-01T00:00:00Z', '2026-01-01T00:05:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-1', '$uidA', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-1', '$uidX', 0, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-1', 'c1', 'conv-1', '$uidA', 'Hello', '2026-01-01T00:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-2', 'c2', 'conv-1', '$uidX', 'Hi', '2026-01-01T00:02:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `message_reactions` VALUES ('msg-2', '$uidA', '👍', '2026-01-01T00:03:00Z')")
            db.execSQL("INSERT INTO `message_views` VALUES ('msg-2', '$uidA', '2026-01-01T00:03:00Z')")
            db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-x', '$uidX', 'text', NULL, 'Grin X', '#FF5A1F', '#FFFFFF', '2026-01-01T00:00:00Z', '2099-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `grin_views` VALUES ('grin-x', '$uidA', '2026-01-01T00:04:00Z')")
            db.execSQL("INSERT INTO `grin_reactions` VALUES ('gr-1', 'grin-x', '$uidA', '🔥', '2026-01-01T00:04:00Z')")
            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidA', '$uidX', '2026-01-01T00:05:00Z')")
        }

        val dbV3 = openMigratedRoomDb(dbName)
        try {
            val sqliteV3 = dbV3.openHelper.writableDatabase
            assertEquals(beforeCounts, countRows(sqliteV3))

            migratedTables.forEach { table ->
                assertEquals(
                    "Table $table must stay strictly unclaimed when no local proof exists",
                    setOf(OGrinDatabase.UNCLAIMED_OWNER_ID),
                    distinctOwnerIds(sqliteV3, table)
                )
            }

            val dao = dbV3.dao()
            assertTrue(dao.getMyMemberships(uidA).isEmpty())
            assertTrue(dao.getMyMemberships(uidX).isEmpty())
            assertTrue(dao.getAllNonDeletedMessages(uidA).isEmpty())
            assertTrue(dao.getAllNonDeletedMessages(uidX).isEmpty())
            assertNull(dao.getProfile(uidA, uidA))
            assertNull(dao.getProfile(uidX, uidX))
        } finally {
            dbV3.close()
        }
        Unit
    }

    @Test
    fun `scenario_9c_multi_local_owners_in_v1_separates_exclusive_rows_and_quarantines_ambiguous_rows`(): Unit = runBlocking {
        val uidA = "11111111-1111-4111-8111-111111111111"
        val uidB = "55555555-5555-4555-8555-555555555555"
        val uidX = "22222222-2222-4222-8222-222222222222"
        val uidY = "33333333-3333-4333-8333-333333333333"
        val dbName = "step2a_scenario_9c_multi_owners.db"

        val beforeCounts = createV1Database(dbName) { db ->
            db.execSQL("INSERT INTO `local_credentials` VALUES ('a@ogrin.app', '$uidA', 'hash_a')")
            db.execSQL("INSERT INTO `local_credentials` VALUES ('b@ogrin.app', '$uidB', 'hash_b')")

            db.execSQL("INSERT INTO `profiles` VALUES ('$uidA', 'alice', 'Alice', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidB', 'bob', 'Bob', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidX', 'xavier', 'Xavier', NULL, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `profiles` VALUES ('$uidY', 'yanis', 'Yanis', NULL, '2026-01-01T00:00:00Z')")

            db.execSQL("INSERT INTO `conversations` VALUES ('conv-ax', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-by', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversations` VALUES ('conv-ab', '2026-01-01T00:00:00Z', '2026-01-01T00:01:00Z', 0, 0, 0)")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ax', '$uidA', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ax', '$uidX', 0, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-by', '$uidB', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-by', '$uidY', 0, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ab', '$uidA', 1, '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `conversation_members` VALUES ('conv-ab', '$uidB', 0, '2026-01-01T00:00:00Z')")

            db.execSQL("INSERT INTO `messages` VALUES ('msg-ax', 'c1', 'conv-ax', '$uidX', 'Hi Alice', '2026-01-01T00:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-by', 'c2', 'conv-by', '$uidY', 'Hi Bob', '2026-01-01T00:01:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-ab-pending', 'c3', 'conv-ab', '$uidA', 'Pending A in AB', '2026-01-01T00:02:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'PENDING')")
            db.execSQL("INSERT INTO `messages` VALUES ('msg-ab-confirmed', 'c4', 'conv-ab', '$uidB', 'Confirmed B->A', '2026-01-01T00:03:00Z', NULL, NULL, NULL, NULL, 0, 'user', NULL, NULL, 'CONFIRMED')")

            db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-a', '$uidA', 'text', NULL, 'A', '#FF5A1F', '#FFFFFF', '2026-01-01T00:00:00Z', '2099-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `daily_grins` VALUES ('grin-x', '$uidX', 'text', NULL, 'X', '#FF5A1F', '#FFFFFF', '2026-01-01T00:00:00Z', '2099-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidA', '$uidX', '2026-01-01T00:00:00Z')")
            db.execSQL("INSERT INTO `user_blocks` VALUES ('$uidA', '$uidB', '2026-01-01T00:00:00Z')")
        }

        val dbV3 = openMigratedRoomDb(dbName)
        try {
            val sqliteV3 = dbV3.openHelper.writableDatabase
            assertEquals(beforeCounts, countRows(sqliteV3))

            val dao = dbV3.dao()
            assertEquals(listOf("conv-ax"), dao.getMyMemberships(uidA).map { it.conversationId })
            assertEquals(setOf("msg-ax", "msg-ab-pending"), dao.getAllNonDeletedMessages(uidA).map { it.id }.toSet())
            assertEquals(listOf("conv-by"), dao.getMyMemberships(uidB).map { it.conversationId })
            assertEquals(listOf("msg-by"), dao.getAllNonDeletedMessages(uidB).map { it.id })

            assertTrue(dao.getMyMemberships(uidX).isEmpty())
            assertTrue(dao.getMyMemberships(uidY).isEmpty())

            assertEquals(listOf(uidX), dao.getBlockedByMe(uidA).map { it.blockedId })
            assertTrue(dao.getBlockedByMe(uidB).isEmpty())
        } finally {
            dbV3.close()
        }
        Unit
    }
}
