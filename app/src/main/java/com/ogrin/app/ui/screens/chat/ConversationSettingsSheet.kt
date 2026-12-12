package com.ogrin.app.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ogrin.app.data.model.*
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.AuthorizedAsyncImage
import com.ogrin.app.ui.components.ConfirmActionDialog
import com.ogrin.app.ui.components.UserAvatar
import com.ogrin.app.ui.screens.chats.LanguageDropdownRow
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class ConvSettingsView { HOME, INFO, MEDIA, LANG, REPORT }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConversationSettingsSheet(
    userId: String,
    convId: String,
    other: Profile?,
    messages: List<ChatMessage>,
    locked: Boolean,
    blockedByMe: Boolean,
    tr: TranslateSettings,
    trCustom: Boolean,
    repository: OGrinRepository,
    onUpdateTr: (TranslateSettings) -> Unit,
    onResetTr: () -> Unit,
    onTriggerSearch: () -> Unit,
    onOpenLock: () -> Unit,
    onMarkedUnread: () -> Unit,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf(ConvSettingsView.HOME) }
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    val live = remember(messages) { messages.filter { it.deletedAt == null } }
    val media = remember(live) {
        live.filter { it.attachmentPath != null && !it.viewOnce && (it.attachmentKind == "image" || it.attachmentKind == "video") }
    }
    val docs = remember(live) {
        live.filter { it.attachmentPath != null && !it.viewOnce && (it.attachmentKind == "file" || it.attachmentKind == "audio") }
    }
    val urlRegex = remember { Regex("https?://[^\\s]+") }
    val links = remember(live) {
        live.flatMap { m -> urlRegex.findAll(m.body).map { it.value to m.createdAt }.toList() }
    }

    val title = when (view) {
        ConvSettingsView.HOME -> "Paramètres"
        ConvSettingsView.INFO -> "Infos"
        ConvSettingsView.MEDIA -> "Médias et liens"
        ConvSettingsView.LANG -> "Langue d'échange"
        ConvSettingsView.REPORT -> "Signaler"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (view != ConvSettingsView.HOME) {
                    IconButton(onClick = { view = ConvSettingsView.HOME }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Fermer")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            when (view) {
                ConvSettingsView.HOME -> {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            UserAvatar(
                                name = other?.displayName ?: "?",
                                url = other?.avatarUrl,
                                size = 84.dp,
                                ownerUserId = userId,
                                repository = repository
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(other?.displayName ?: "Contact", style = MaterialTheme.typography.titleLarge)
                            Text("@${other?.username ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            QuickTile(Icons.Filled.Search, "Rechercher", Modifier.weight(1f)) {
                                onTriggerSearch()
                                onDismiss()
                            }
                            QuickTile(Icons.Filled.Image, "Médias", Modifier.weight(1f)) {
                                view = ConvSettingsView.MEDIA
                            }
                            QuickTile(Icons.Filled.Translate, "Langue", Modifier.weight(1f)) {
                                view = ConvSettingsView.LANG
                            }
                        }

                        SettingsGroupCard {
                            ConvRow(Icons.Filled.Info, "Infos") { view = ConvSettingsView.INFO }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            ConvRow(Icons.Filled.Image, "Médias et liens", value = "${media.size + docs.size + links.size}") {
                                view = ConvSettingsView.MEDIA
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            ConvRow(
                                Icons.Filled.Translate,
                                "Langue d'échange",
                                value = if (tr.on) "${tr.lang.uppercase()} ⇄ ${tr.out.uppercase()}" else "Désactivé"
                            ) { view = ConvSettingsView.LANG }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            ConvRow(
                                Icons.Filled.Lock,
                                "Verrouillage des messages",
                                value = if (locked) "Activé" else "Désactivé"
                            ) {
                                onDismiss()
                                onOpenLock()
                            }
                        }

                        SettingsGroupCard {
                            ConvRow(Icons.Filled.MarkChatUnread, "Marquer comme non lu") {
                                scope.launch {
                                    repository.markConversationUnread(userId, convId)
                                    onDismiss()
                                    onMarkedUnread()
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            ConvRow(Icons.Filled.CleaningServices, "Effacer la discussion pour moi") {
                                confirmClear = true
                            }
                        }

                        SettingsGroupCard {
                            ConvRow(
                                Icons.Filled.Block,
                                if (blockedByMe) "Débloquer ${other?.displayName ?: ""}" else "Bloquer ${other?.displayName ?: ""}",
                                danger = true
                            ) {
                                if (blockedByMe && other != null) {
                                    scope.launch {
                                        repository.toggleBlock(userId, other.id, false)
                                            .onSuccess { onShowMessage("${other.displayName} est débloqué") }
                                            .onFailure { onShowMessage(it.message ?: "Action refusée") }
                                    }
                                } else {
                                    confirmBlock = true
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            ConvRow(Icons.Filled.Flag, "Signaler", danger = true) {
                                view = ConvSettingsView.REPORT
                            }
                        }
                    }
                }

                ConvSettingsView.INFO -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        InfoField("Nom", other?.displayName ?: "")
                        InfoField("Identifiant", "@${other?.username ?: ""}")
                        val since = other?.createdAt?.let { iso ->
                            runCatching {
                                Instant.parse(iso).atZone(ZoneId.systemDefault())
                                    .format(DateTimeFormatter.ofPattern("MMMM yyyy"))
                            }.getOrNull()
                        }
                        if (!since.isNullOrBlank()) InfoField("Sur l'application depuis", since)
                        InfoField(
                            "Messages dans cette discussion",
                            live.count { it.body.isNotBlank() || it.attachmentPath != null }.toString()
                        )
                    }
                }

                ConvSettingsView.MEDIA -> {
                    var tab by remember { mutableStateOf(0) }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondary)
                                .padding(4.dp)
                        ) {
                            listOf("Médias (${media.size})", "Docs (${docs.size})", "Liens (${links.size})").forEachIndexed { idx, label ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (tab == idx) MaterialTheme.colorScheme.surface else Color.Transparent)
                                        .clickable { tab = idx }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (tab == idx) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        when (tab) {
                            0 -> if (media.isEmpty()) EmptyMediaHint() else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(3),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.heightIn(max = 360.dp)
                                ) {
                                    items(media, key = { it.id }) { m ->
                                        Box(
                                            modifier = Modifier
                                                .aspectRatio(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.secondary)
                                        ) {
                                            if (m.attachmentKind == "image" && m.attachmentPath != null) {
                                                AuthorizedAsyncImage(
                                                    ownerUserId = userId,
                                                    model = m.attachmentPath,
                                                    repository = repository,
                                                    contentDescription = m.attachmentName,
                                                    contentScale = ContentScale.Crop,
                                                    bucket = "attachments",
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(Icons.Filled.PlayCircle, contentDescription = "Vidéo", modifier = Modifier.align(Alignment.Center))
                                            }
                                        }
                                    }
                                }
                            }
                            1 -> if (docs.isEmpty()) EmptyMediaHint() else {
                                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                    items(docs, key = { it.id }) { m ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                                        ) {
                                            Icon(Icons.Filled.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = if (m.attachmentKind == "audio") "Message vocal" else m.attachmentName ?: "Document",
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            else -> if (links.isEmpty()) EmptyMediaHint() else {
                                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                    items(links) { (url, _) ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { runCatching { uriHandler.openUri(url) } }
                                                .padding(vertical = 10.dp)
                                        ) {
                                            Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ConvSettingsView.LANG -> {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Text("Traduire cette discussion", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Switch(checked = tr.on, onCheckedChange = { onUpdateTr(tr.copy(on = it)) })
                            }
                        }
                        LanguageDropdownRow("Messages reçus en", tr.lang) { onUpdateTr(tr.copy(lang = it)) }
                        LanguageDropdownRow("Mes envois traduits en", tr.out) { onUpdateTr(tr.copy(out = it)) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = if (trCustom) Icons.Filled.ChatBubble else Icons.Filled.Public,
                                contentDescription = null,
                                tint = if (trCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (trCustom) "Réglage propre à cette discussion" else "Réglage général",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (trCustom) {
                                TextButton(onClick = onResetTr) {
                                    Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Réinitialiser")
                                }
                            }
                        }
                        Text(
                            text = "La langue d'échange choisie est enregistrée avec vos préférences ; la traduction automatique en temps réel n'est pas connectée sur ce serveur.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                ConvSettingsView.REPORT -> {
                    var selectedReason by remember { mutableStateOf<String?>(null) }
                    var details by remember { mutableStateOf("") }
                    var alsoBlock by remember { mutableStateOf(!blockedByMe) }
                    var busy by remember { mutableStateOf(false) }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "Pourquoi signalez-vous ${other?.displayName ?: "cet utilisateur"} ?",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppConstants.REPORT_REASONS.forEach { reason ->
                                FilterChip(
                                    selected = selectedReason == reason,
                                    onClick = { selectedReason = reason },
                                    label = { Text(reason) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = details,
                            onValueChange = { details = it.take(1000) },
                            placeholder = { Text("Détails (facultatif)") },
                            minLines = 3,
                            colors = ogrinOutlinedTextFieldColors(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!blockedByMe) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Bloquer aussi ${other?.displayName ?: ""}", modifier = Modifier.weight(1f))
                                Switch(checked = alsoBlock, onCheckedChange = { alsoBlock = it })
                            }
                        }
                        Button(
                            onClick = {
                                val r = selectedReason ?: return@Button
                                val targetId = other?.id ?: return@Button
                                scope.launch {
                                    busy = true
                                    repository.submitReport(userId, targetId, convId, r, details)
                                    if (alsoBlock && !blockedByMe) {
                                        repository.toggleBlock(userId, targetId, true)
                                    }
                                    busy = false
                                    onShowMessage("Merci, votre signalement a été envoyé")
                                    onDismiss()
                                }
                            },
                            enabled = selectedReason != null && !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Envoyer le signalement", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (confirmBlock && other != null) {
        ConfirmActionDialog(
            title = "Bloquer ${other.displayName} ?",
            message = "Vous ne pourrez plus vous écrire.",
            confirmLabel = "Bloquer",
            destructive = true,
            onConfirm = {
                confirmBlock = false
                scope.launch {
                    repository.toggleBlock(userId, other.id, true)
                        .onSuccess { onShowMessage("${other.displayName} est bloqué") }
                        .onFailure { onShowMessage(it.message ?: "Action refusée") }
                }
            },
            onDismiss = { confirmBlock = false }
        )
    }

    if (confirmClear) {
        ConfirmActionDialog(
            title = "Effacer la discussion ?",
            message = "Effacer tous les messages de cette discussion pour vous uniquement ?",
            confirmLabel = "Effacer",
            destructive = true,
            onConfirm = {
                confirmClear = false
                scope.launch {
                    repository.clearConversationForMe(userId, messages.map { it.id })
                    onShowMessage("Discussion effacée pour vous")
                    onDismiss()
                }
            },
            onDismiss = { confirmClear = false }
        )
    }
}

@Composable
private fun QuickTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondary,
        modifier = modifier.height(50.dp).clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(content = content)
    }
}

@Composable
private fun ConvRow(
    icon: ImageVector,
    label: String,
    value: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            fontWeight = FontWeight.Medium,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!value.isNullOrBlank()) {
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.width(4.dp))
        }
        if (!danger) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoField(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun EmptyMediaHint() {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        Text("Rien pour l'instant", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
