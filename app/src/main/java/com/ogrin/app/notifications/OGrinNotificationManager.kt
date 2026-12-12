package com.ogrin.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ogrin.app.MainActivity
import com.ogrin.app.R
import com.ogrin.app.data.local.MessageEntity
import com.ogrin.app.data.model.UserPreferences
import java.util.Collections

/**
 * Native Android notification manager for O'Grin.
 *
 * Strictly enforces:
 * - Active authenticated account ownership & MFA gate state
 * - User preferences (`notifications`, `dnd`, `previews`, `sound`, `vibration`)
 * - Per-conversation `muted` and `archived` settings
 * - Active screen suppression when user is currently viewing the target conversation
 * - Per-message ID deduplication
 */
class OGrinNotificationManager(private val context: Context) {

    private val notifiedIds: MutableSet<String> = Collections.synchronizedSet(
        object : LinkedHashMap<String, Boolean>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 200
        }.let { Collections.newSetFromMap(it) }
    )

    @Volatile
    var activeConversationId: String? = null

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_MESSAGES_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_MESSAGES_ID,
                    "Messages O'Grin",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifications des nouveaux messages reçus sur O'Grin"
                    enableVibration(true)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun hasSystemPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun evaluateNotificationContent(
        activeUserId: String?,
        gatePassed: Boolean,
        message: MessageEntity,
        senderName: String,
        prefs: UserPreferences,
        isConversationMuted: Boolean,
        isConversationArchived: Boolean
    ): Pair<String, String>? {
        if (activeUserId.isNullOrBlank() || !gatePassed) return null
        if (message.ownerUserId != activeUserId) return null
        if (message.senderId == activeUserId) return null
        if (message.kind == "system" || message.deletedAt != null) return null
        if (activeConversationId == message.conversationId) return null
        if (!prefs.notifications || prefs.dnd) return null
        if (isConversationMuted || isConversationArchived) return null
        if (!notifiedIds.add(message.id)) return null

        val title = if (prefs.previews) senderName.ifBlank { "O'Grin" } else "O'Grin"
        val body = if (prefs.previews) {
            when {
                message.body.isNotBlank() -> message.body.take(180)
                message.viewOnce -> "🔥 Photo ou vidéo instantanée"
                message.attachmentKind == "image" -> "📷 Photo"
                message.attachmentKind == "video" -> "🎥 Vidéo"
                message.attachmentKind == "audio" -> "🎤 Message vocal"
                message.attachmentPath != null -> "📎 ${message.attachmentName ?: "Document"}"
                else -> "Nouveau message"
            }
        } else {
            "Nouveau message privé"
        }
        return title to body
    }

    fun notifyIncomingMessage(
        activeUserId: String?,
        gatePassed: Boolean,
        message: MessageEntity,
        senderName: String,
        prefs: UserPreferences,
        isConversationMuted: Boolean,
        isConversationArchived: Boolean
    ): Boolean {
        val content = evaluateNotificationContent(
            activeUserId = activeUserId,
            gatePassed = gatePassed,
            message = message,
            senderName = senderName,
            prefs = prefs,
            isConversationMuted = isConversationMuted,
            isConversationArchived = isConversationArchived
        ) ?: return false

        if (!hasSystemPermission()) return false
        ensureChannel()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CONVERSATION_ID, message.conversationId)
            putExtra(EXTRA_TARGET_USER_ID, activeUserId)
        }
        val requestCode = message.conversationId.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        var defaults = 0
        if (prefs.sound) defaults = defaults or NotificationCompat.DEFAULT_SOUND
        if (prefs.vibration) defaults = defaults or NotificationCompat.DEFAULT_VIBRATE

        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(content.first)
            .setContentText(content.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.second))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .setDefaults(defaults)
            .setSilent(!prefs.sound && !prefs.vibration)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(requestCode, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelConversation(conversationId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(conversationId.hashCode())
        }
    }

    fun cancelAll() {
        notifiedIds.clear()
        runCatching {
            NotificationManagerCompat.from(context).cancelAll()
        }
    }

    companion object {
        const val CHANNEL_MESSAGES_ID = "ogrin_messages"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        const val EXTRA_TARGET_USER_ID = "extra_target_user_id"
    }
}
