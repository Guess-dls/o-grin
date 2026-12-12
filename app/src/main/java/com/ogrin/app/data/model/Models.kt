package com.ogrin.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class UserSession(
    val userId: String,
    val email: String,
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtEpochSec: Long = 0L,
    val aal: String = "",
    val isRemote: Boolean = false,
    val mfaGatePassed: Boolean = false
)

@Serializable
data class MfaFactor(
    val id: String,
    @SerialName("factor_type") val factorType: String = "totp",
    val status: String = "unverified",
    @SerialName("friendly_name") val friendlyName: String = ""
) {
    val isVerifiedTotp: Boolean
        get() = factorType == "totp" && status == "verified"
}

enum class AssuranceStatus {
    NO_MFA_ENROLLED,
    AAL2_VERIFIED,
    MFA_CHALLENGE_REQUIRED,
    UNAVAILABLE
}

data class AssuranceEvaluation(
    val status: AssuranceStatus,
    val verifiedFactors: List<MfaFactor> = emptyList(),
    val unverifiedFactors: List<MfaFactor> = emptyList(),
    val currentAal: String = "",
    val errorMessage: String? = null
)

class MfaRequiredException(
    message: String = "Vérification en deux étapes requise pour cette opération."
) : IllegalStateException(message)

class PermissionDeniedException(
    message: String = "Action refusée par les règles de sécurité."
) : IllegalStateException(message)

class AuthenticationException(
    message: String = "Session expirée ou non authentifiée."
) : IllegalStateException(message)


@Serializable
data class Profile(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class AccountDetails(
    @SerialName("user_id") val userId: String,
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String = "",
    val phone: String = "",
    val bio: String = ""
)

enum class MessageSendStatus {
    CONFIRMED,
    PENDING,
    FAILED
}

data class ChatSummary(
    val conversationId: String,
    val other: Profile?,
    val lastPreview: String?,
    val lastAt: String,
    val unreadCount: Int,
    val archived: Boolean,
    val pinned: Boolean,
    val muted: Boolean
)

data class ChatMessage(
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
    val sendStatus: MessageSendStatus = MessageSendStatus.CONFIRMED,
    val reactions: Map<String, String> = emptyMap(),
    val viewOnceOpened: Boolean = false
)

data class ChatDetailState(
    val conversationId: String,
    val other: Profile? = null,
    val otherLastReadAt: String = "1970-01-01T00:00:00Z",
    val messages: List<ChatMessage> = emptyList(),
    val locked: Boolean = false,
    val isAdmin: Boolean = true,
    val disappearSeconds: Int = 0,
    val blockedByMe: Boolean = false,
    val blockedByOther: Boolean = false,
    val notFound: Boolean = false
)

data class DailyGrin(
    val id: String,
    val authorId: String,
    val kind: String, // "text" | "image" | "video"
    val mediaPath: String? = null,
    val body: String = "",
    val bg: String = "#FF5A1F",
    val textColor: String = "#FFFFFF",
    val createdAt: String,
    val expiresAt: String
)

data class GrinGroup(
    val author: Profile,
    val grins: List<DailyGrin>,
    val unseen: Boolean
)

data class GrinViewDetail(
    val viewer: Profile,
    val viewedAt: String,
    val emojis: List<String>
)

data class GrinPrivacySettings(
    val mode: String = "contacts", // "contacts" | "except" | "only"
    val userIds: List<String> = emptyList()
)

@Serializable
data class UserPreferences(
    val theme: String = "system", // "system" | "light" | "dark"
    val accent: String = "orange", // "orange" | "rose" | "green"
    val bubble: String = "soft", // "soft" | "compact"
    val wallpaper: String = "plain", // "plain" | "peach" | "dots"
    val textSize: String = "normal", // "small" | "normal" | "large"
    val fontSize: Int = 16,
    val highContrast: Boolean = false,
    val reducedMotion: Boolean = false,
    val notifications: Boolean = false,
    val sound: Boolean = false,
    val ringtone: String = "soft", // "soft" | "bright" | "bell"
    val vibration: Boolean = false,
    val previews: Boolean = false,
    val dnd: Boolean = false,
    val autoImages: Boolean = true,
    val autoVideos: Boolean = false,
    val autoDocuments: Boolean = false,
    val imageQuality: String = "original",
    val avatarVisibility: String = "everyone", // "everyone" | "contacts" | "nobody"
    val infoVisibility: String = "contacts",
    val readReceipts: Boolean = true,
    val disappear: Int = 0, // 0, 86400, 604800, 7776000
    val translation: Boolean = false,
    val language: String = "fr",
    val outgoingLanguage: String = "en"
)

@Serializable
data class TranslateSettings(
    val on: Boolean = false,
    val lang: String = "fr",
    val out: String = "en"
)

data class LanguageOption(
    val code: String,
    val label: String,
    val name: String
)

val SUPPORTED_LANGUAGES = listOf(
    LanguageOption("fr", "Français", "French"),
    LanguageOption("en", "English", "English"),
    LanguageOption("es", "Español", "Spanish"),
    LanguageOption("pt", "Português", "Portuguese"),
    LanguageOption("de", "Deutsch", "German"),
    LanguageOption("it", "Italiano", "Italian"),
    LanguageOption("ar", "العربية", "Arabic"),
    LanguageOption("zh", "中文", "Chinese"),
    LanguageOption("ru", "Русский", "Russian"),
    LanguageOption("tr", "Türkçe", "Turkish"),
    LanguageOption("sw", "Kiswahili", "Swahili")
)

@Serializable
data class ArchiveMessage(
    val id: String,
    @SerialName("conversation_id") val conversationId: String,
    val body: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("sender_id") val senderId: String
)

@Serializable
data class PersonalArchive(
    val format: String = "ogrin-personal-archive",
    val version: Int = 1,
    val messages: List<ArchiveMessage> = emptyList()
)

data class ConversationManageRow(
    val id: String,
    val name: String,
    val archived: Boolean,
    val pinned: Boolean,
    val muted: Boolean
)

data class SentFileItem(
    val id: String,
    val attachmentName: String,
    val attachmentSize: Long,
    val attachmentPath: String,
    val conversationId: String
)

object AppConstants {
    const val SETTINGS_VERSION = "1.1.0"
    const val MAX_ATTACHMENT_BYTES = 50L * 1024L * 1024L

    val GRIN_BG_COLORS = listOf(
        "#FF5A1F", "#171717", "#008751", "#F2E8DE",
        "#2B59C3", "#C2185B", "#7B3FE4", "#F5B700"
    )

    val GRIN_TEXT_COLORS = listOf(
        "#FFFFFF", "#171717", "#FF5A1F", "#008751", "#F5B700", "#2B59C3"
    )

    val GRIN_EMOJIS = listOf("😂", "❤️", "🔥", "😍", "👏", "😮", "😢", "🙏")
    val CHAT_REACTIONS = listOf("❤️", "👍", "😂", "🔥", "😮", "😢")
    val GRIN_STICKERS = listOf("✨", "🎉", "🌍", "☀️", "🌴", "💯", "🥳", "😎", "🐘", "🇨🇮", "☕", "🎶")
    val REPORT_REASONS = listOf("Spam", "Harcèlement", "Contenu inapproprié", "Arnaque", "Usurpation d'identité", "Autre")
    val DISAPPEAR_DURATIONS = listOf(0, 3600, 86400, 604800, 7776000)
}
