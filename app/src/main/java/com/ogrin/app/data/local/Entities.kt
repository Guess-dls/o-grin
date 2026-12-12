package com.ogrin.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(
    tableName = "profiles",
    primaryKeys = ["ownerUserId", "id"]
)
data class ProfileEntity(
    val ownerUserId: String,
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val createdAt: String
)

@Entity(tableName = "account_details")
data class AccountDetailsEntity(
    @PrimaryKey val userId: String,
    val firstName: String = "",
    val lastName: String = "",
    val phone: String = "",
    val bio: String = ""
)

@Entity(
    tableName = "conversations",
    primaryKeys = ["ownerUserId", "id"]
)
data class ConversationEntity(
    val ownerUserId: String,
    val id: String,
    val createdAt: String,
    val lastMessageAt: String,
    val messagesLocked: Boolean = false,
    val disappearSeconds: Int = 0,
    val isGroup: Boolean = false
)

@Entity(
    tableName = "conversation_members",
    primaryKeys = ["ownerUserId", "conversationId", "userId"]
)
data class ConversationMemberEntity(
    val ownerUserId: String,
    val conversationId: String,
    val userId: String,
    val isAdmin: Boolean = true,
    val lastReadAt: String = "1970-01-01T00:00:00Z"
)

@Entity(
    tableName = "conversation_preferences",
    primaryKeys = ["userId", "conversationId"]
)
data class ConversationPreferenceEntity(
    val userId: String,
    val conversationId: String,
    val archived: Boolean = false,
    val pinned: Boolean = false,
    val muted: Boolean = false
)

@Entity(
    tableName = "messages",
    primaryKeys = ["ownerUserId", "id"]
)
data class MessageEntity(
    val ownerUserId: String,
    val id: String,
    val clientId: String,
    val conversationId: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val attachmentPath: String? = null,
    val attachmentKind: String? = null,
    val attachmentName: String? = null,
    val attachmentSize: Long? = null,
    val viewOnce: Boolean = false,
    val kind: String = "text",
    val deletedAt: String? = null,
    val expiresAt: String? = null,
    val sendStatus: String = "CONFIRMED" // CONFIRMED | PENDING | FAILED
)

@Entity(
    tableName = "message_reactions",
    primaryKeys = ["ownerUserId", "messageId", "userId"]
)
data class MessageReactionEntity(
    val ownerUserId: String,
    val messageId: String,
    val userId: String,
    val emoji: String,
    val createdAt: String
)

@Entity(
    tableName = "message_views",
    primaryKeys = ["ownerUserId", "messageId", "userId"]
)
data class MessageViewEntity(
    val ownerUserId: String,
    val messageId: String,
    val userId: String,
    val viewedAt: String
)

@Entity(
    tableName = "message_hidden",
    primaryKeys = ["messageId", "userId"]
)
data class MessageHiddenEntity(
    val messageId: String,
    val userId: String,
    val hiddenAt: String,
    val pendingSync: Boolean = false
)

@Entity(
    tableName = "notification_reads",
    primaryKeys = ["userId", "conversationId"]
)
data class NotificationReadEntity(
    val userId: String,
    val conversationId: String,
    val readAt: String,
    val markedUnread: Boolean = false
)

@Entity(
    tableName = "daily_grins",
    primaryKeys = ["ownerUserId", "id"]
)
data class DailyGrinEntity(
    val ownerUserId: String,
    val id: String,
    val authorId: String,
    val kind: String,
    val mediaPath: String? = null,
    val body: String = "",
    val bg: String = "#FF5A1F",
    val textColor: String = "#FFFFFF",
    val createdAt: String,
    val expiresAt: String
)

@Entity(
    tableName = "grin_views",
    primaryKeys = ["ownerUserId", "grinId", "viewerId"]
)
data class GrinViewEntity(
    val ownerUserId: String,
    val grinId: String,
    val viewerId: String,
    val viewedAt: String
)

@Entity(
    tableName = "grin_reactions",
    primaryKeys = ["ownerUserId", "id"]
)
data class GrinReactionEntity(
    val ownerUserId: String,
    val id: String,
    val grinId: String,
    val userId: String,
    val emoji: String,
    val createdAt: String
)

@Entity(tableName = "grin_privacy")
data class GrinPrivacyEntity(
    @PrimaryKey val userId: String,
    val mode: String = "contacts",
    val userIdsJson: String = "[]",
    val updatedAt: String
)

@Entity(
    tableName = "user_blocks",
    primaryKeys = ["ownerUserId", "blockerId", "blockedId"]
)
data class UserBlockEntity(
    val ownerUserId: String,
    val blockerId: String,
    val blockedId: String,
    val createdAt: String
)

@Entity(tableName = "user_reports")
data class UserReportEntity(
    @PrimaryKey val id: String,
    val reporterId: String,
    val reportedId: String,
    val conversationId: String?,
    val reason: String,
    val details: String,
    val createdAt: String
)

@Entity(tableName = "support_requests")
data class SupportRequestEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val subject: String,
    val details: String,
    val createdAt: String
)

@Entity(tableName = "personal_archives")
data class PersonalArchiveEntity(
    @PrimaryKey val userId: String,
    val archiveJson: String,
    val updatedAt: String
)

@Entity(tableName = "user_preferences")
data class UserPreferencesEntity(
    @PrimaryKey val userId: String,
    val preferencesJson: String,
    val updatedAt: String
)

@Entity(tableName = "local_credentials")
data class LocalCredentialEntity(
    @PrimaryKey val email: String,
    val userId: String,
    val passwordHash: String
)
