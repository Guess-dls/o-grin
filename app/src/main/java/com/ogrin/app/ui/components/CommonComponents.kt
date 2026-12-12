package com.ogrin.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ogrin.app.data.local.LocalFileGuard
import com.ogrin.app.data.repository.OGrinRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.roundToLong

fun badgeLabel(count: Int): String = if (count > 99) "99+" else count.toString()

fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    return when {
        bytes < 1024L -> "$bytes o"
        bytes < 1024L * 1024L -> "${bytes / 1024L} Ko"
        else -> String.format("%.1f Mo", bytes / 1024.0 / 1024.0)
    }
}

fun formatTimeAgo(iso: String): String {
    val epoch = runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return ""
    val minutes = max(1L, ((System.currentTimeMillis() - epoch) / 60000.0).roundToLong())
    if (minutes < 60) return "il y a $minutes min"
    val hours = minutes / 60
    if (hours < 24) return "il y a $hours h"
    val days = hours / 24
    return "il y a $days j"
}

fun formatChatTimestamp(iso: String): String {
    if (iso.isBlank()) return ""
    val instant = runCatching { Instant.parse(iso) }.getOrNull() ?: return ""
    val zone = ZoneId.systemDefault()
    val dt = instant.atZone(zone)
    val today = Instant.now().atZone(zone).toLocalDate()
    return if (dt.toLocalDate() == today) {
        dt.format(DateTimeFormatter.ofPattern("HH:mm"))
    } else {
        dt.format(DateTimeFormatter.ofPattern("dd/MM"))
    }
}

fun formatTimeOnly(iso: String): String {
    val instant = runCatching { Instant.parse(iso) }.getOrNull() ?: return ""
    return instant.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
}

@Composable
fun AuthorizedAsyncImage(
    ownerUserId: String?,
    model: String?,
    repository: OGrinRepository?,
    contentDescription: String?,
    contentScale: ContentScale = ContentScale.Crop,
    bucket: String = "avatars",
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {}
) {
    val activeSession by repository?.sessionFlow?.collectAsState(initial = null)
        ?: remember { mutableStateOf(null) }
    val authorizedRequest by produceState<ImageRequest?>(
        initialValue = null,
        key1 = ownerUserId,
        key2 = model,
        key3 = "${activeSession?.userId}::$bucket"
    ) {
        value = if (
            repository != null &&
            !ownerUserId.isNullOrBlank() &&
            activeSession?.userId == ownerUserId &&
            !model.isNullOrBlank()
        ) {
            repository.buildAuthorizedImageRequest(ownerUserId, model, bucket = bucket)
        } else {
            null
        }
    }

    val imageLoader = remember(ownerUserId, repository) {
        if (repository != null && !ownerUserId.isNullOrBlank() && LocalFileGuard.isValidPathSegment(ownerUserId)) {
            repository.getScopedImageLoader(ownerUserId)
        } else {
            null
        }
    }

    if (authorizedRequest != null && imageLoader != null) {
        AsyncImage(
            model = authorizedRequest,
            imageLoader = imageLoader,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        fallback()
    }
}

@Composable
fun UserAvatar(
    name: String,
    url: String?,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
    ownerUserId: String? = null,
    repository: OGrinRepository? = null
) {
    val initials = name.trim().take(2).uppercase().ifBlank { "?" }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondary),
        contentAlignment = Alignment.Center
    ) {
        AuthorizedAsyncImage(
            ownerUserId = ownerUserId,
            model = url,
            repository = repository,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            bucket = "avatars",
            modifier = Modifier.fillMaxSize(),
            fallback = {
                Text(
                    text = initials,
                    color = MaterialTheme.colorScheme.onSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.36f).sp
                )
            }
        )
    }
}

enum class BottomTab(val label: String) {
    CHATS("Discussions"),
    GRINS("Grin du jour"),
    SETTINGS("Réglages")
}

@Composable
fun OGrinBottomNav(
    selectedTab: BottomTab,
    unreadTotal: Int,
    onSelect: (BottomTab) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(64.dp)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTab.entries.forEach { tab ->
                    val active = selectedTab == tab
                    val icon = when (tab) {
                        BottomTab.CHATS -> if (active) Icons.Filled.ChatBubble else Icons.Outlined.ChatBubbleOutline
                        BottomTab.GRINS -> if (active) Icons.Filled.Campaign else Icons.Outlined.Campaign
                        BottomTab.SETTINGS -> if (active) Icons.Filled.Person else Icons.Outlined.PersonOutline
                    }
                    val desc = if (tab == BottomTab.CHATS && unreadTotal > 0) {
                        "${tab.label}, $unreadTotal messages non lus"
                    } else tab.label

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("nav_${tab.name.lowercase()}")
                            .semantics { contentDescription = desc }
                            .clickable { onSelect(tab) },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else Color.Transparent
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = desc,
                                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(23.dp)
                            )
                            if (tab == BottomTab.CHATS && unreadTotal > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 4.dp, y = 2.dp)
                                        .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                        .padding(horizontal = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = badgeLabel(unreadTotal),
                                        color = MaterialTheme.colorScheme.onError,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String = "Confirmer",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (destructive) ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ) else ButtonDefaults.buttonColors()
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler")
            }
        },
        shape = RoundedCornerShape(24.dp)
    )
}
