package com.ogrin.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.runBlocking

@Database(
    entities = [
        ProfileEntity::class,
        AccountDetailsEntity::class,
        ConversationEntity::class,
        ConversationMemberEntity::class,
        ConversationPreferenceEntity::class,
        MessageEntity::class,
        MessageReactionEntity::class,
        MessageViewEntity::class,
        MessageHiddenEntity::class,
        NotificationReadEntity::class,
        DailyGrinEntity::class,
        GrinViewEntity::class,
        GrinReactionEntity::class,
        GrinPrivacyEntity::class,
        UserBlockEntity::class,
        UserReportEntity::class,
        SupportRequestEntity::class,
        PersonalArchiveEntity::class,
        UserPreferencesEntity::class,
        LocalCredentialEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class OGrinDatabase : RoomDatabase() {
    abstract fun dao(): OGrinDao

    companion object {
        const val UNCLAIMED_OWNER_ID = "__ogrin_unclaimed_v1__"

        @Volatile
        private var INSTANCE: OGrinDatabase? = null

        val MIGRATION_1_2: Migration = createMigration1To2 { null }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `message_hidden` ADD COLUMN `pendingSync` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        fun createMigration1To2(context: Context): Migration {
            val appContext = context.applicationContext
            return createMigration1To2 {
                runCatching {
                    runBlocking {
                        SessionPreferencesStore(appContext).getSession()?.userId
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                    }
                }.getOrNull()
            }
        }

        fun createMigration1To2(sessionUserIdProvider: () -> String?): Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    migrateV1ToV2(db, sessionUserIdProvider)
                }
            }

        private fun migrateV1ToV2(
            db: SupportSQLiteDatabase,
            sessionUserIdProvider: () -> String?
        ) {
            val provenOwners = resolveProvenLocalOwners(db, sessionUserIdProvider)
            val soleOwner = provenOwners.singleOrNull()

            db.execSQL("DROP TABLE IF EXISTS `_mig_proven_owners`")
            db.execSQL("DROP TABLE IF EXISTS `_mig_conv_owner`")
            db.execSQL("DROP TABLE IF EXISTS `_mig_profile_owner`")

            db.execSQL(
                "CREATE TABLE `_mig_proven_owners` (`userId` TEXT NOT NULL PRIMARY KEY)"
            )
            for (owner in provenOwners) {
                db.execSQL(
                    "INSERT OR IGNORE INTO `_mig_proven_owners` (`userId`) VALUES (?)",
                    arrayOf<Any>(owner)
                )
            }

            // Build deterministic conversation -> owner mapping without creating partitions for remote contacts
            val membersByConv = linkedMapOf<String, LinkedHashSet<String>>()
            if (tableExists(db, "conversation_members")) {
                db.query("SELECT `conversationId`, `userId` FROM `conversation_members`").use { cursor ->
                    while (cursor.moveToNext()) {
                        val convId = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        val uid = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                        membersByConv.getOrPut(convId) { linkedSetOf() }.add(uid)
                    }
                }
            }
            val allConvIds = linkedSetOf<String>()
            allConvIds.addAll(membersByConv.keys)
            if (tableExists(db, "conversations")) {
                db.query("SELECT `id` FROM `conversations`").use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { allConvIds.add(it) }
                    }
                }
            }

            db.execSQL(
                "CREATE TABLE `_mig_conv_owner` (`conversationId` TEXT NOT NULL PRIMARY KEY, `ownerUserId` TEXT NOT NULL)"
            )
            val convOwnerMap = linkedMapOf<String, String>()
            for (convId in allConvIds) {
                val members = membersByConv[convId].orEmpty()
                val owner = when {
                    soleOwner != null -> if (soleOwner in members) soleOwner else UNCLAIMED_OWNER_ID
                    provenOwners.size > 1 -> {
                        val provenInConv = members.intersect(provenOwners)
                        if (provenInConv.size == 1) provenInConv.first() else UNCLAIMED_OWNER_ID
                    }
                    else -> UNCLAIMED_OWNER_ID
                }
                convOwnerMap[convId] = owner
                db.execSQL(
                    "INSERT OR REPLACE INTO `_mig_conv_owner` (`conversationId`, `ownerUserId`) VALUES (?, ?)",
                    arrayOf<Any>(convId, owner)
                )
            }

            // 1. profiles -> composite PK (ownerUserId, id)
            db.execSQL(
                "CREATE TABLE `_mig_profile_owner` (`id` TEXT NOT NULL PRIMARY KEY, `ownerUserId` TEXT NOT NULL)"
            )
            if (tableExists(db, "profiles")) {
                val convsByUser = linkedMapOf<String, MutableSet<String>>()
                for ((convId, members) in membersByConv) {
                    val cOwner = convOwnerMap[convId]
                    if (cOwner != null && cOwner != UNCLAIMED_OWNER_ID) {
                        for (m in members) {
                            convsByUser.getOrPut(m) { linkedSetOf() }.add(cOwner)
                        }
                    }
                }
                db.query("SELECT `id` FROM `profiles`").use { cursor ->
                    while (cursor.moveToNext()) {
                        val pid = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        val owner = when {
                            soleOwner != null -> soleOwner
                            provenOwners.size > 1 -> {
                                if (pid in provenOwners) {
                                    pid
                                } else {
                                    val candidateOwners = convsByUser[pid].orEmpty()
                                    if (candidateOwners.size == 1) candidateOwners.first() else UNCLAIMED_OWNER_ID
                                }
                            }
                            else -> UNCLAIMED_OWNER_ID
                        }
                        db.execSQL(
                            "INSERT OR REPLACE INTO `_mig_profile_owner` (`id`, `ownerUserId`) VALUES (?, ?)",
                            arrayOf<Any>(pid, owner)
                        )
                    }
                }
            }
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `profiles_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `username` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `avatarUrl` TEXT,
                    `createdAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `profiles_new` (`ownerUserId`, `id`, `username`, `displayName`, `avatarUrl`, `createdAt`)
                SELECT COALESCE(po.`ownerUserId`, ?), p.`id`, p.`username`, p.`displayName`, p.`avatarUrl`, p.`createdAt`
                FROM `profiles` p
                LEFT JOIN `_mig_profile_owner` po ON po.`id` = p.`id`
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `profiles`")
            db.execSQL("ALTER TABLE `profiles_new` RENAME TO `profiles`")

            // 2. conversations -> composite PK (ownerUserId, id)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `conversations_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    `lastMessageAt` TEXT NOT NULL,
                    `messagesLocked` INTEGER NOT NULL,
                    `disappearSeconds` INTEGER NOT NULL,
                    `isGroup` INTEGER NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `conversations_new` (`ownerUserId`, `id`, `createdAt`, `lastMessageAt`, `messagesLocked`, `disappearSeconds`, `isGroup`)
                SELECT COALESCE(co.`ownerUserId`, ?), c.`id`, c.`createdAt`, c.`lastMessageAt`, c.`messagesLocked`, c.`disappearSeconds`, c.`isGroup`
                FROM `conversations` c
                LEFT JOIN `_mig_conv_owner` co ON co.`conversationId` = c.`id`
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `conversations`")
            db.execSQL("ALTER TABLE `conversations_new` RENAME TO `conversations`")

            // 3. conversation_members -> composite PK (ownerUserId, conversationId, userId)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `conversation_members_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `conversationId` TEXT NOT NULL,
                    `userId` TEXT NOT NULL,
                    `isAdmin` INTEGER NOT NULL,
                    `lastReadAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `conversationId`, `userId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `conversation_members_new` (`ownerUserId`, `conversationId`, `userId`, `isAdmin`, `lastReadAt`)
                SELECT COALESCE(co.`ownerUserId`, ?), cm.`conversationId`, cm.`userId`, cm.`isAdmin`, cm.`lastReadAt`
                FROM `conversation_members` cm
                LEFT JOIN `_mig_conv_owner` co ON co.`conversationId` = cm.`conversationId`
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `conversation_members`")
            db.execSQL("ALTER TABLE `conversation_members_new` RENAME TO `conversation_members`")

            // 4. messages -> composite PK (ownerUserId, id), preserving all sent, received, PENDING & FAILED messages
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `messages_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `clientId` TEXT NOT NULL,
                    `conversationId` TEXT NOT NULL,
                    `senderId` TEXT NOT NULL,
                    `body` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    `attachmentPath` TEXT,
                    `attachmentKind` TEXT,
                    `attachmentName` TEXT,
                    `attachmentSize` INTEGER,
                    `viewOnce` INTEGER NOT NULL,
                    `kind` TEXT NOT NULL,
                    `deletedAt` TEXT,
                    `expiresAt` TEXT,
                    `sendStatus` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `messages_new` (
                    `ownerUserId`, `id`, `clientId`, `conversationId`, `senderId`, `body`, `createdAt`,
                    `attachmentPath`, `attachmentKind`, `attachmentName`, `attachmentSize`,
                    `viewOnce`, `kind`, `deletedAt`, `expiresAt`, `sendStatus`
                )
                SELECT
                    CASE
                        WHEN m.`sendStatus` IN ('PENDING', 'FAILED')
                             AND EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = m.`senderId`)
                            THEN m.`senderId`
                        WHEN co.`ownerUserId` IS NOT NULL
                             AND EXISTS (SELECT 1 FROM `conversations` c WHERE c.`id` = m.`conversationId`)
                            THEN co.`ownerUserId`
                        ELSE ?
                    END,
                    m.`id`, m.`clientId`, m.`conversationId`, m.`senderId`, m.`body`, m.`createdAt`,
                    m.`attachmentPath`, m.`attachmentKind`, m.`attachmentName`, m.`attachmentSize`,
                    m.`viewOnce`, m.`kind`, m.`deletedAt`, m.`expiresAt`, m.`sendStatus`
                FROM `messages` m
                LEFT JOIN `_mig_conv_owner` co ON co.`conversationId` = m.`conversationId`
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `messages`")
            db.execSQL("ALTER TABLE `messages_new` RENAME TO `messages`")

            // 5. message_reactions -> composite PK (ownerUserId, messageId, userId)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `message_reactions_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `messageId` TEXT NOT NULL,
                    `userId` TEXT NOT NULL,
                    `emoji` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `messageId`, `userId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `message_reactions_new` (`ownerUserId`, `messageId`, `userId`, `emoji`, `createdAt`)
                SELECT COALESCE((SELECT m.`ownerUserId` FROM `messages` m WHERE m.`id` = r.`messageId` LIMIT 1), ?),
                       r.`messageId`, r.`userId`, r.`emoji`, r.`createdAt`
                FROM `message_reactions` r
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `message_reactions`")
            db.execSQL("ALTER TABLE `message_reactions_new` RENAME TO `message_reactions`")

            // 6. message_views -> composite PK (ownerUserId, messageId, userId)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `message_views_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `messageId` TEXT NOT NULL,
                    `userId` TEXT NOT NULL,
                    `viewedAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `messageId`, `userId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR IGNORE INTO `message_views_new` (`ownerUserId`, `messageId`, `userId`, `viewedAt`)
                SELECT COALESCE((SELECT m.`ownerUserId` FROM `messages` m WHERE m.`id` = v.`messageId` LIMIT 1), ?),
                       v.`messageId`, v.`userId`, v.`viewedAt`
                FROM `message_views` v
                """.trimIndent(),
                arrayOf<Any>(UNCLAIMED_OWNER_ID)
            )
            db.execSQL("DROP TABLE `message_views`")
            db.execSQL("ALTER TABLE `message_views_new` RENAME TO `message_views`")

            // 7. daily_grins -> composite PK (ownerUserId, id)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `daily_grins_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `authorId` TEXT NOT NULL,
                    `kind` TEXT NOT NULL,
                    `mediaPath` TEXT,
                    `body` TEXT NOT NULL,
                    `bg` TEXT NOT NULL,
                    `textColor` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    `expiresAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `id`)
                )
                """.trimIndent()
            )
            when {
                soleOwner != null -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `daily_grins_new` (`ownerUserId`, `id`, `authorId`, `kind`, `mediaPath`, `body`, `bg`, `textColor`, `createdAt`, `expiresAt`)
                        SELECT ?, g.`id`, g.`authorId`, g.`kind`, g.`mediaPath`, g.`body`, g.`bg`, g.`textColor`, g.`createdAt`, g.`expiresAt`
                        FROM `daily_grins` g
                        """.trimIndent(),
                        arrayOf<Any>(soleOwner)
                    )
                }
                provenOwners.size > 1 -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `daily_grins_new` (`ownerUserId`, `id`, `authorId`, `kind`, `mediaPath`, `body`, `bg`, `textColor`, `createdAt`, `expiresAt`)
                        SELECT CASE
                                   WHEN EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = g.`authorId`)
                                       THEN g.`authorId`
                                   ELSE ?
                               END,
                               g.`id`, g.`authorId`, g.`kind`, g.`mediaPath`, g.`body`, g.`bg`, g.`textColor`, g.`createdAt`, g.`expiresAt`
                        FROM `daily_grins` g
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
                else -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `daily_grins_new` (`ownerUserId`, `id`, `authorId`, `kind`, `mediaPath`, `body`, `bg`, `textColor`, `createdAt`, `expiresAt`)
                        SELECT ?, g.`id`, g.`authorId`, g.`kind`, g.`mediaPath`, g.`body`, g.`bg`, g.`textColor`, g.`createdAt`, g.`expiresAt`
                        FROM `daily_grins` g
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
            }
            db.execSQL("DROP TABLE `daily_grins`")
            db.execSQL("ALTER TABLE `daily_grins_new` RENAME TO `daily_grins`")

            // 8. grin_views -> composite PK (ownerUserId, grinId, viewerId)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `grin_views_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `grinId` TEXT NOT NULL,
                    `viewerId` TEXT NOT NULL,
                    `viewedAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `grinId`, `viewerId`)
                )
                """.trimIndent()
            )
            when {
                soleOwner != null -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_views_new` (`ownerUserId`, `grinId`, `viewerId`, `viewedAt`)
                        SELECT CASE
                                   WHEN EXISTS (SELECT 1 FROM `daily_grins` g WHERE g.`id` = v.`grinId` AND g.`ownerUserId` = ?)
                                       THEN ?
                                   ELSE ?
                               END,
                               v.`grinId`, v.`viewerId`, v.`viewedAt`
                        FROM `grin_views` v
                        """.trimIndent(),
                        arrayOf<Any>(soleOwner, soleOwner, UNCLAIMED_OWNER_ID)
                    )
                }
                provenOwners.size > 1 -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_views_new` (`ownerUserId`, `grinId`, `viewerId`, `viewedAt`)
                        SELECT CASE
                                   WHEN NOT EXISTS (SELECT 1 FROM `daily_grins` g WHERE g.`id` = v.`grinId`)
                                       THEN ?
                                   WHEN EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = v.`viewerId`)
                                       THEN v.`viewerId`
                                   ELSE COALESCE(
                                       (SELECT g.`ownerUserId` FROM `daily_grins` g WHERE g.`id` = v.`grinId` LIMIT 1),
                                       ?
                                   )
                               END,
                               v.`grinId`, v.`viewerId`, v.`viewedAt`
                        FROM `grin_views` v
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID, UNCLAIMED_OWNER_ID)
                    )
                }
                else -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_views_new` (`ownerUserId`, `grinId`, `viewerId`, `viewedAt`)
                        SELECT ?, v.`grinId`, v.`viewerId`, v.`viewedAt`
                        FROM `grin_views` v
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
            }
            db.execSQL("DROP TABLE `grin_views`")
            db.execSQL("ALTER TABLE `grin_views_new` RENAME TO `grin_views`")

            // 9. grin_reactions -> composite PK (ownerUserId, id)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `grin_reactions_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `grinId` TEXT NOT NULL,
                    `userId` TEXT NOT NULL,
                    `emoji` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `id`)
                )
                """.trimIndent()
            )
            when {
                soleOwner != null -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_reactions_new` (`ownerUserId`, `id`, `grinId`, `userId`, `emoji`, `createdAt`)
                        SELECT CASE
                                   WHEN EXISTS (SELECT 1 FROM `daily_grins` g WHERE g.`id` = r.`grinId` AND g.`ownerUserId` = ?)
                                       THEN ?
                                   ELSE ?
                               END,
                               r.`id`, r.`grinId`, r.`userId`, r.`emoji`, r.`createdAt`
                        FROM `grin_reactions` r
                        """.trimIndent(),
                        arrayOf<Any>(soleOwner, soleOwner, UNCLAIMED_OWNER_ID)
                    )
                }
                provenOwners.size > 1 -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_reactions_new` (`ownerUserId`, `id`, `grinId`, `userId`, `emoji`, `createdAt`)
                        SELECT CASE
                                   WHEN NOT EXISTS (SELECT 1 FROM `daily_grins` g WHERE g.`id` = r.`grinId`)
                                       THEN ?
                                   WHEN EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = r.`userId`)
                                       THEN r.`userId`
                                   ELSE COALESCE(
                                       (SELECT g.`ownerUserId` FROM `daily_grins` g WHERE g.`id` = r.`grinId` LIMIT 1),
                                       ?
                                   )
                               END,
                               r.`id`, r.`grinId`, r.`userId`, r.`emoji`, r.`createdAt`
                        FROM `grin_reactions` r
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID, UNCLAIMED_OWNER_ID)
                    )
                }
                else -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `grin_reactions_new` (`ownerUserId`, `id`, `grinId`, `userId`, `emoji`, `createdAt`)
                        SELECT ?, r.`id`, r.`grinId`, r.`userId`, r.`emoji`, r.`createdAt`
                        FROM `grin_reactions` r
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
            }
            db.execSQL("DROP TABLE `grin_reactions`")
            db.execSQL("ALTER TABLE `grin_reactions_new` RENAME TO `grin_reactions`")

            // 10. user_blocks -> composite PK (ownerUserId, blockerId, blockedId)
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `user_blocks_new` (
                    `ownerUserId` TEXT NOT NULL,
                    `blockerId` TEXT NOT NULL,
                    `blockedId` TEXT NOT NULL,
                    `createdAt` TEXT NOT NULL,
                    PRIMARY KEY(`ownerUserId`, `blockerId`, `blockedId`)
                )
                """.trimIndent()
            )
            when {
                soleOwner != null -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `user_blocks_new` (`ownerUserId`, `blockerId`, `blockedId`, `createdAt`)
                        SELECT CASE
                                   WHEN b.`blockerId` = ? OR b.`blockedId` = ?
                                       THEN ?
                                   ELSE ?
                               END,
                               b.`blockerId`, b.`blockedId`, b.`createdAt`
                        FROM `user_blocks` b
                        """.trimIndent(),
                        arrayOf<Any>(soleOwner, soleOwner, soleOwner, UNCLAIMED_OWNER_ID)
                    )
                }
                provenOwners.size > 1 -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `user_blocks_new` (`ownerUserId`, `blockerId`, `blockedId`, `createdAt`)
                        SELECT CASE
                                   WHEN EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = b.`blockerId`)
                                        AND NOT EXISTS (SELECT 1 FROM `_mig_proven_owners` po2 WHERE po2.`userId` = b.`blockedId`)
                                       THEN b.`blockerId`
                                   WHEN EXISTS (SELECT 1 FROM `_mig_proven_owners` po WHERE po.`userId` = b.`blockedId`)
                                        AND NOT EXISTS (SELECT 1 FROM `_mig_proven_owners` po2 WHERE po2.`userId` = b.`blockerId`)
                                       THEN b.`blockedId`
                                   ELSE ?
                               END,
                               b.`blockerId`, b.`blockedId`, b.`createdAt`
                        FROM `user_blocks` b
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
                else -> {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO `user_blocks_new` (`ownerUserId`, `blockerId`, `blockedId`, `createdAt`)
                        SELECT ?, b.`blockerId`, b.`blockedId`, b.`createdAt`
                        FROM `user_blocks` b
                        """.trimIndent(),
                        arrayOf<Any>(UNCLAIMED_OWNER_ID)
                    )
                }
            }
            db.execSQL("DROP TABLE `user_blocks`")
            db.execSQL("ALTER TABLE `user_blocks_new` RENAME TO `user_blocks`")

            db.execSQL("DROP TABLE IF EXISTS `_mig_proven_owners`")
            db.execSQL("DROP TABLE IF EXISTS `_mig_conv_owner`")
            db.execSQL("DROP TABLE IF EXISTS `_mig_profile_owner`")
        }

        private fun resolveProvenLocalOwners(
            db: SupportSQLiteDatabase,
            sessionUserIdProvider: () -> String?
        ): Set<String> {
            val owners = linkedSetOf<String>()
            sessionUserIdProvider()?.trim()?.takeIf { it.isNotBlank() && it != UNCLAIMED_OWNER_ID }
                ?.let { owners.add(it) }

            val localOwnerColumns = listOf(
                "local_credentials" to "userId",
                "account_details" to "userId",
                "user_preferences" to "userId",
                "personal_archives" to "userId",
                "grin_privacy" to "userId",
                "conversation_preferences" to "userId",
                "notification_reads" to "userId",
                "message_hidden" to "userId",
                "support_requests" to "userId",
                "user_reports" to "reporterId"
            )
            for ((table, col) in localOwnerColumns) {
                if (tableExists(db, table)) {
                    db.query("SELECT DISTINCT `$col` FROM `$table` WHERE `$col` IS NOT NULL AND `$col` != ''")
                        .use { cursor ->
                            while (cursor.moveToNext()) {
                                cursor.getString(0)?.trim()
                                    ?.takeIf { it.isNotBlank() && it != UNCLAIMED_OWNER_ID }
                                    ?.let { owners.add(it) }
                            }
                        }
                }
            }

            if (owners.isEmpty() && tableExists(db, "conversation_members") && tableExists(db, "messages")) {
                val cmUsers = linkedSetOf<String>()
                db.query("SELECT DISTINCT `userId` FROM `conversation_members` WHERE `userId` IS NOT NULL AND `userId` != ''")
                    .use { cursor ->
                        while (cursor.moveToNext()) {
                            cursor.getString(0)?.trim()?.takeIf { it.isNotBlank() }?.let { cmUsers.add(it) }
                        }
                    }
                val pendingSenders = linkedSetOf<String>()
                db.query(
                    "SELECT DISTINCT `senderId` FROM `messages` WHERE `sendStatus` IN ('PENDING', 'FAILED') AND `senderId` IS NOT NULL AND `senderId` != ''"
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.trim()?.takeIf { it.isNotBlank() }?.let { pendingSenders.add(it) }
                    }
                }
                if (cmUsers.size == 1 && pendingSenders.size == 1 && cmUsers == pendingSenders) {
                    owners.add(pendingSenders.first())
                }
            }

            return owners
        }

        private fun tableExists(db: SupportSQLiteDatabase, tableName: String): Boolean {
            db.query(
                "SELECT 1 FROM `sqlite_master` WHERE `type` = 'table' AND `name` = ? LIMIT 1",
                arrayOf<Any>(tableName)
            ).use { cursor ->
                return cursor.moveToFirst()
            }
        }

        fun getInstance(context: Context): OGrinDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    appContext,
                    OGrinDatabase::class.java,
                    "ogrin_database.db"
                )
                    .addMigrations(createMigration1To2(appContext), MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
