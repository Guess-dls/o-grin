package com.ogrin.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.ogrin.app.data.model.MessageSendStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface OGrinDao {

    // Profiles & Account (isolated per ownerUserId)
    @Query("SELECT * FROM profiles WHERE ownerUserId = :ownerUserId AND id = :id")
    suspend fun getProfile(ownerUserId: String, id: String): ProfileEntity?

    @Query("SELECT * FROM profiles WHERE ownerUserId = :ownerUserId AND id = :id")
    fun observeProfile(ownerUserId: String, id: String): Flow<ProfileEntity?>

    @Query(
        "SELECT * FROM profiles WHERE ownerUserId = :ownerUserId AND id != :ownerUserId " +
            "AND (LOWER(username) LIKE '%' || LOWER(:term) || '%' OR LOWER(displayName) LIKE '%' || LOWER(:term) || '%') " +
            "ORDER BY displayName"
    )
    suspend fun searchProfiles(ownerUserId: String, term: String): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE ownerUserId = :ownerUserId AND LOWER(username) = LOWER(:username) LIMIT 1")
    suspend fun getProfileByUsername(ownerUserId: String, username: String): ProfileEntity?

    @Query("SELECT * FROM profiles WHERE ownerUserId = id AND LOWER(username) = LOWER(:username) LIMIT 1")
    suspend fun getOwnProfileByUsername(username: String): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: ProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfiles(profiles: List<ProfileEntity>)

    @Query("SELECT * FROM account_details WHERE userId = :userId")
    suspend fun getAccountDetails(userId: String): AccountDetailsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccountDetails(details: AccountDetailsEntity)

    // Local credentials for offline / unconfigured mode
    @Query("SELECT * FROM local_credentials WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun getCredentialByEmail(email: String): LocalCredentialEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCredential(cred: LocalCredentialEntity)

    @Query("UPDATE local_credentials SET email = :newEmail WHERE userId = :userId")
    suspend fun updateCredentialEmail(userId: String, newEmail: String)

    @Query("UPDATE local_credentials SET passwordHash = :hash WHERE userId = :userId")
    suspend fun updateCredentialPassword(userId: String, hash: String)

    // Conversations & Members (isolated per ownerUserId)
    @Query("SELECT * FROM conversations WHERE ownerUserId = :ownerUserId AND id = :convId")
    fun observeConversation(ownerUserId: String, convId: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE ownerUserId = :ownerUserId AND id = :convId")
    suspend fun getConversation(ownerUserId: String, convId: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversation(conv: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversations(convs: List<ConversationEntity>)

    @Query("UPDATE conversations SET lastMessageAt = :at WHERE ownerUserId = :ownerUserId AND id = :convId")
    suspend fun updateConversationLastMessageAt(ownerUserId: String, convId: String, at: String)

    @Query("UPDATE conversations SET messagesLocked = :locked WHERE ownerUserId = :ownerUserId AND id = :convId")
    suspend fun updateConversationLocked(ownerUserId: String, convId: String, locked: Boolean)

    @Query("UPDATE conversations SET disappearSeconds = :secs WHERE ownerUserId = :ownerUserId AND id = :convId")
    suspend fun updateConversationDisappear(ownerUserId: String, convId: String, secs: Int)

    @Query("SELECT * FROM conversation_members WHERE ownerUserId = :ownerUserId AND userId = :ownerUserId")
    fun observeMyMemberships(ownerUserId: String): Flow<List<ConversationMemberEntity>>

    @Query("SELECT * FROM conversation_members WHERE ownerUserId = :ownerUserId AND userId = :ownerUserId")
    suspend fun getMyMemberships(ownerUserId: String): List<ConversationMemberEntity>

    @Query("SELECT * FROM conversation_members WHERE ownerUserId = :ownerUserId AND conversationId = :convId")
    fun observeMembersForConversation(ownerUserId: String, convId: String): Flow<List<ConversationMemberEntity>>

    @Query("SELECT * FROM conversation_members WHERE ownerUserId = :ownerUserId AND conversationId = :convId")
    suspend fun getMembersForConversation(ownerUserId: String, convId: String): List<ConversationMemberEntity>

    @Query("SELECT * FROM conversation_members WHERE ownerUserId = :ownerUserId AND conversationId IN (:convIds) AND userId != :ownerUserId")
    fun observeOtherMembers(ownerUserId: String, convIds: List<String>): Flow<List<ConversationMemberEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMember(member: ConversationMemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(members: List<ConversationMemberEntity>)

    @Query("UPDATE conversation_members SET lastReadAt = :readAt WHERE ownerUserId = :ownerUserId AND conversationId = :convId AND userId = :userId")
    suspend fun updateMemberLastRead(ownerUserId: String, convId: String, userId: String, readAt: String)

    @Query("DELETE FROM conversation_members WHERE ownerUserId = :ownerUserId AND conversationId = :convId AND userId = :userId")
    suspend fun deleteConversationMember(ownerUserId: String, convId: String, userId: String)

    @Query("DELETE FROM conversations WHERE ownerUserId = :ownerUserId AND id = :convId")
    suspend fun deleteConversationById(ownerUserId: String, convId: String)

    // Conversation Preferences
    @Query("SELECT * FROM conversation_preferences WHERE userId = :userId")
    fun observeConversationPreferences(userId: String): Flow<List<ConversationPreferenceEntity>>

    @Query("SELECT * FROM conversation_preferences WHERE userId = :userId AND conversationId = :convId")
    suspend fun getConversationPreference(userId: String, convId: String): ConversationPreferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversationPreference(pref: ConversationPreferenceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversationPreferences(prefs: List<ConversationPreferenceEntity>)

    // Messages (strictly isolated per ownerUserId)
    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND conversationId = :convId ORDER BY createdAt ASC")
    fun observeMessagesForConversation(ownerUserId: String, convId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId ORDER BY createdAt DESC LIMIT 500")
    fun observeAllRecentMessages(ownerUserId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun getAllNonDeletedMessages(ownerUserId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND senderId = :ownerUserId AND attachmentPath IS NOT NULL ORDER BY attachmentSize DESC LIMIT 1000")
    suspend fun getSentAttachmentMessages(ownerUserId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND senderId = :ownerUserId AND sendStatus IN ('PENDING', 'FAILED')")
    suspend fun getPendingMessages(ownerUserId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND id = :id")
    suspend fun getMessageById(ownerUserId: String, id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE ownerUserId = :ownerUserId AND clientId = :clientId LIMIT 1")
    suspend fun getMessageByClientId(ownerUserId: String, clientId: String): MessageEntity?

    @Query("SELECT COUNT(*) FROM messages WHERE ownerUserId = :ownerUserId AND attachmentPath = :path")
    suspend fun countMessagesWithAttachmentPath(ownerUserId: String, path: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(msg: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessages(msgs: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE ownerUserId = :ownerUserId AND id = :id")
    suspend fun deleteMessageById(ownerUserId: String, id: String)

    @Query("UPDATE messages SET deletedAt = :deletedAt, body = '', attachmentPath = NULL WHERE ownerUserId = :ownerUserId AND id = :msgId")
    suspend fun markMessageDeleted(ownerUserId: String, msgId: String, deletedAt: String)

    @Query("UPDATE messages SET attachmentPath = NULL, attachmentName = NULL, attachmentSize = NULL WHERE ownerUserId = :ownerUserId AND id = :msgId")
    suspend fun clearMessageAttachment(ownerUserId: String, msgId: String)

    @Query("UPDATE message_reactions SET messageId = :newMsgId WHERE ownerUserId = :ownerUserId AND messageId = :oldMsgId")
    suspend fun remapReactionMessageId(ownerUserId: String, oldMsgId: String, newMsgId: String)

    @Query("UPDATE message_views SET messageId = :newMsgId WHERE ownerUserId = :ownerUserId AND messageId = :oldMsgId")
    suspend fun remapViewMessageId(ownerUserId: String, oldMsgId: String, newMsgId: String)

    @Query("UPDATE message_hidden SET messageId = :newMsgId WHERE userId = :userId AND messageId = :oldMsgId")
    suspend fun remapHiddenMessageId(userId: String, oldMsgId: String, newMsgId: String)

    @Transaction
    suspend fun confirmMessageWithServerRow(
        ownerUserId: String,
        localTempId: String,
        serverMsg: MessageEntity
    ) {
        if (localTempId != serverMsg.id) {
            remapReactionMessageId(ownerUserId, localTempId, serverMsg.id)
            remapViewMessageId(ownerUserId, localTempId, serverMsg.id)
            remapHiddenMessageId(ownerUserId, localTempId, serverMsg.id)
            deleteMessageById(ownerUserId, localTempId)
        }
        upsertMessage(serverMsg.copy(ownerUserId = ownerUserId, sendStatus = MessageSendStatus.CONFIRMED.name))
    }

    // Reactions, Views, Hidden, Notification Reads (strictly isolated per ownerUserId / userId)
    @Query(
        "SELECT * FROM message_reactions WHERE ownerUserId = :ownerUserId " +
            "AND messageId IN (SELECT id FROM messages WHERE ownerUserId = :ownerUserId AND conversationId = :convId)"
    )
    fun observeReactionsForConversation(ownerUserId: String, convId: String): Flow<List<MessageReactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReaction(reaction: MessageReactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReactions(reactions: List<MessageReactionEntity>)

    @Query("DELETE FROM message_reactions WHERE ownerUserId = :ownerUserId AND messageId = :msgId AND userId = :userId")
    suspend fun deleteReaction(ownerUserId: String, msgId: String, userId: String)

    @Query(
        "SELECT * FROM message_views WHERE ownerUserId = :ownerUserId " +
            "AND (userId = :ownerUserId OR messageId IN (SELECT id FROM messages WHERE ownerUserId = :ownerUserId AND conversationId = :convId))"
    )
    fun observeViewsForConversation(ownerUserId: String, convId: String): Flow<List<MessageViewEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessageView(view: MessageViewEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessageViews(views: List<MessageViewEntity>)

    @Query("SELECT * FROM message_hidden WHERE userId = :userId")
    fun observeHiddenMessages(userId: String): Flow<List<MessageHiddenEntity>>

    @Query("SELECT * FROM message_hidden WHERE userId = :userId AND pendingSync = 1")
    suspend fun getPendingHiddenMessages(userId: String): List<MessageHiddenEntity>

    @Query("UPDATE message_hidden SET pendingSync = 0 WHERE userId = :userId AND messageId = :messageId")
    suspend fun markHiddenMessageSynced(userId: String, messageId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHiddenMessage(hidden: MessageHiddenEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHiddenMessages(hidden: List<MessageHiddenEntity>)

    @Query("SELECT * FROM notification_reads WHERE userId = :userId")
    fun observeNotificationReads(userId: String): Flow<List<NotificationReadEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationRead(read: NotificationReadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotificationReads(reads: List<NotificationReadEntity>)

    // Grins (strictly isolated per ownerUserId)
    @Query("SELECT * FROM daily_grins WHERE ownerUserId = :ownerUserId AND expiresAt > :nowIso ORDER BY createdAt ASC")
    fun observeActiveGrins(ownerUserId: String, nowIso: String): Flow<List<DailyGrinEntity>>

    @Query("SELECT * FROM daily_grins WHERE ownerUserId = :ownerUserId")
    suspend fun getAllGrins(ownerUserId: String): List<DailyGrinEntity>

    @Query("SELECT COUNT(*) FROM daily_grins WHERE ownerUserId = :ownerUserId AND mediaPath = :path")
    suspend fun countGrinsWithMediaPath(ownerUserId: String, path: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGrin(grin: DailyGrinEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGrins(grins: List<DailyGrinEntity>)

    @Query("DELETE FROM daily_grins WHERE ownerUserId = :ownerUserId AND id = :grinId")
    suspend fun deleteGrin(ownerUserId: String, grinId: String)

    @Query("SELECT * FROM grin_views WHERE ownerUserId = :ownerUserId AND viewerId = :ownerUserId")
    fun observeMyGrinViews(ownerUserId: String): Flow<List<GrinViewEntity>>

    @Query("SELECT * FROM grin_views WHERE ownerUserId = :ownerUserId AND grinId = :grinId ORDER BY viewedAt DESC")
    fun observeGrinViewsForGrin(ownerUserId: String, grinId: String): Flow<List<GrinViewEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGrinView(view: GrinViewEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGrinViews(views: List<GrinViewEntity>)

    @Query("SELECT * FROM grin_reactions WHERE ownerUserId = :ownerUserId AND grinId = :grinId")
    fun observeGrinReactionsForGrin(ownerUserId: String, grinId: String): Flow<List<GrinReactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGrinReaction(reaction: GrinReactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGrinReactions(reactions: List<GrinReactionEntity>)

    @Query("DELETE FROM grin_reactions WHERE ownerUserId = :ownerUserId AND id = :id")
    suspend fun deleteGrinReactionById(ownerUserId: String, id: String)

    @Query("SELECT * FROM grin_privacy WHERE userId = :userId")
    suspend fun getGrinPrivacy(userId: String): GrinPrivacyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGrinPrivacy(privacy: GrinPrivacyEntity)

    // Blocks, Reports, Support, Archives, Preferences
    @Query("SELECT * FROM user_blocks WHERE ownerUserId = :ownerUserId AND (blockerId = :ownerUserId OR blockedId = :ownerUserId)")
    fun observeUserBlocks(ownerUserId: String): Flow<List<UserBlockEntity>>

    @Query("SELECT * FROM user_blocks WHERE ownerUserId = :ownerUserId AND blockerId = :ownerUserId")
    suspend fun getBlockedByMe(ownerUserId: String): List<UserBlockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlock(block: UserBlockEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlocks(blocks: List<UserBlockEntity>)

    @Query("DELETE FROM user_blocks WHERE ownerUserId = :ownerUserId AND blockerId = :blockerId AND blockedId = :blockedId")
    suspend fun deleteBlock(ownerUserId: String, blockerId: String, blockedId: String)

    @Transaction
    suspend fun replaceUserBlocksForOwner(ownerUserId: String, blocks: List<UserBlockEntity>) {
        deleteUserBlocksForOwner(ownerUserId)
        if (blocks.isNotEmpty()) insertBlocks(blocks)
    }

    @Transaction
    suspend fun replaceConversationMembersForOwner(ownerUserId: String, members: List<ConversationMemberEntity>) {
        deleteConversationMembersForOwner(ownerUserId)
        if (members.isNotEmpty()) upsertMembers(members)
    }

    @Transaction
    suspend fun replaceGrinsForOwner(ownerUserId: String, grins: List<DailyGrinEntity>) {
        deleteDailyGrinsForOwner(ownerUserId)
        if (grins.isNotEmpty()) upsertGrins(grins)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReport(report: UserReportEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSupportRequest(request: SupportRequestEntity)

    @Query("SELECT * FROM personal_archives WHERE userId = :userId")
    fun observePersonalArchive(userId: String): Flow<PersonalArchiveEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPersonalArchive(archive: PersonalArchiveEntity)

    @Query("SELECT * FROM user_preferences WHERE userId = :userId")
    fun observeUserPreferences(userId: String): Flow<UserPreferencesEntity?>

    @Query("SELECT * FROM user_preferences WHERE userId = :userId")
    suspend fun getUserPreferences(userId: String): UserPreferencesEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserPreferences(prefs: UserPreferencesEntity)

    // Scoped cleanup exclusively for the confirmed deleted account (never touches other accounts)
    @Query("DELETE FROM personal_archives WHERE userId = :userId")
    suspend fun deletePersonalArchive(userId: String)

    @Query("DELETE FROM user_preferences WHERE userId = :userId")
    suspend fun deleteUserPreferences(userId: String)

    @Query("DELETE FROM local_credentials WHERE userId = :userId")
    suspend fun deleteLocalCredential(userId: String)

    @Query("DELETE FROM profiles WHERE ownerUserId = :userId")
    suspend fun deleteProfilesForOwner(userId: String)

    @Query("DELETE FROM account_details WHERE userId = :userId")
    suspend fun deleteAccountDetails(userId: String)

    @Query("DELETE FROM conversations WHERE ownerUserId = :userId")
    suspend fun deleteConversationsForOwner(userId: String)

    @Query("DELETE FROM conversation_members WHERE ownerUserId = :userId")
    suspend fun deleteConversationMembersForOwner(userId: String)

    @Query("DELETE FROM conversation_preferences WHERE userId = :userId")
    suspend fun deleteConversationPreferences(userId: String)

    @Query("DELETE FROM messages WHERE ownerUserId = :userId")
    suspend fun deleteMessagesForOwner(userId: String)

    @Query("DELETE FROM message_reactions WHERE ownerUserId = :userId")
    suspend fun deleteMessageReactionsForOwner(userId: String)

    @Query("DELETE FROM message_views WHERE ownerUserId = :userId")
    suspend fun deleteMessageViewsForOwner(userId: String)

    @Query("DELETE FROM message_hidden WHERE userId = :userId")
    suspend fun deleteHiddenMessagesForUser(userId: String)

    @Query("DELETE FROM notification_reads WHERE userId = :userId")
    suspend fun deleteNotificationReadsForUser(userId: String)

    @Query("DELETE FROM daily_grins WHERE ownerUserId = :userId")
    suspend fun deleteDailyGrinsForOwner(userId: String)

    @Query("DELETE FROM grin_views WHERE ownerUserId = :userId")
    suspend fun deleteGrinViewsForOwner(userId: String)

    @Query("DELETE FROM grin_reactions WHERE ownerUserId = :userId")
    suspend fun deleteGrinReactionsForOwner(userId: String)

    @Query("DELETE FROM grin_privacy WHERE userId = :userId")
    suspend fun deleteGrinPrivacy(userId: String)

    @Query("DELETE FROM user_blocks WHERE ownerUserId = :userId")
    suspend fun deleteUserBlocksForOwner(userId: String)

    @Query("DELETE FROM user_reports WHERE reporterId = :userId")
    suspend fun deleteUserReports(userId: String)

    @Query("DELETE FROM support_requests WHERE userId = :userId")
    suspend fun deleteSupportRequests(userId: String)

    @Transaction
    suspend fun deleteAccountScopedData(userId: String) {
        deletePersonalArchive(userId)
        deleteUserPreferences(userId)
        deleteLocalCredential(userId)
        deleteAccountDetails(userId)
        deleteConversationPreferences(userId)
        deleteHiddenMessagesForUser(userId)
        deleteNotificationReadsForUser(userId)
        deleteGrinPrivacy(userId)
        deleteUserReports(userId)
        deleteSupportRequests(userId)
        deleteMessageReactionsForOwner(userId)
        deleteMessageViewsForOwner(userId)
        deleteMessagesForOwner(userId)
        deleteConversationMembersForOwner(userId)
        deleteConversationsForOwner(userId)
        deleteGrinViewsForOwner(userId)
        deleteGrinReactionsForOwner(userId)
        deleteDailyGrinsForOwner(userId)
        deleteUserBlocksForOwner(userId)
        deleteProfilesForOwner(userId)
    }
}
