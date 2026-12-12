package com.ogrin.app.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ogrin.app.data.model.AppConstants
import com.ogrin.app.data.model.SentFileItem
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.ConfirmActionDialog
import com.ogrin.app.ui.components.formatChatTimestamp
import com.ogrin.app.ui.components.formatFileSize
import com.ogrin.app.ui.screens.chats.LanguageDropdownRow
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun StorageSettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onOpenChat: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val convs by repository.observeConversationManageRows(userId).collectAsState(initial = emptyList())
    val restored by repository.observePersonalArchive(userId).collectAsState(initial = emptyList())
    var files by remember { mutableStateOf<List<SentFileItem>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var archiveExpanded by remember { mutableStateOf(false) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var deleteFileTarget by remember { mutableStateOf<SentFileItem?>(null) }

    LaunchedEffect(userId) {
        files = repository.getSentFiles(userId)
    }

    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Sauvegarde") {
            SettingsItemRow(
                icon = Icons.Filled.Download,
                label = "Exporter mes conversations",
                hint = "Archive JSON des textes accessibles, sans les fichiers."
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            repository.exportPersonalArchiveJson(userId)
                                .onSuccess { file ->
                                    if (!repository.canShareExportFile(userId, file)) {
                                        onShowMessage("Partage d'archive non autorisé")
                                    } else {
                                        val shareUri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file
                                        )
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Exporter ogrin-conversations.json"))
                                        onShowMessage("Archive exportée — textes uniquement")
                                    }
                                }
                                .onFailure { onShowMessage("Export impossible") }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exporter")
                }
                OutlinedButton(
                    onClick = { restorePicker.launch(arrayOf("application/json", "text/plain")) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Restaurer une archive")
                }
            }

            if (restored.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { archiveExpanded = !archiveExpanded }
                    ) {
                        Text(
                            text = "Archive personnelle (${restored.size})",
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null
                        )
                    }
                    AnimatedVisibility(visible = archiveExpanded) {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            restored.takeLast(50).forEach { msg ->
                                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                    Text(msg.body, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        text = formatChatTimestamp(msg.createdAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            }
                        }
                    }
                }
            }
        }

        SettingsSectionCard(title = "Mes discussions") {
            if (convs.isEmpty()) {
                Text(
                    text = "Aucune discussion",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                convs.forEachIndexed { idx, row ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = row.name,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { onOpenChat(row.id) }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = row.archived,
                                onClick = {
                                    scope.launch {
                                        repository.toggleConversationPreference(userId, row.id, "archived")
                                            .onSuccess { onShowMessage("Discussion mise à jour") }
                                            .onFailure { onShowMessage(it.message ?: "Modification refusée") }
                                    }
                                },
                                label = { Text("Archiver", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Filled.Archive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                shape = CircleShape
                            )
                            FilterChip(
                                selected = row.pinned,
                                onClick = {
                                    scope.launch {
                                        repository.toggleConversationPreference(userId, row.id, "pinned")
                                            .onSuccess { onShowMessage("Discussion mise à jour") }
                                            .onFailure { onShowMessage(it.message ?: "Modification refusée") }
                                    }
                                },
                                label = { Text("Épingler", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                shape = CircleShape
                            )
                            FilterChip(
                                selected = row.muted,
                                onClick = {
                                    scope.launch {
                                        repository.toggleConversationPreference(userId, row.id, "muted")
                                            .onSuccess { onShowMessage("Discussion mise à jour") }
                                            .onFailure { onShowMessage(it.message ?: "Modification refusée") }
                                    }
                                },
                                label = { Text("Muet", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Filled.NotificationsOff, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                shape = CircleShape
                            )
                        }
                    }
                }
            }
        }

        SettingsSectionCard(title = "Stockage") {
            val totalBytes = files.sumOf { it.attachmentSize }
            SettingsItemRow(
                icon = Icons.Filled.Storage,
                label = formatFileSize(totalBytes).ifBlank { "0 Mo" },
                hint = "Fichiers envoyés chargés (jusqu'à 1 000 fichiers)."
            )
            files.take(20).forEach { fileItem ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                SettingsItemRow(
                    icon = Icons.Filled.Description,
                    label = fileItem.attachmentName,
                    hint = formatFileSize(fileItem.attachmentSize),
                    trailing = {
                        IconButton(onClick = { deleteFileTarget = fileItem }) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = "Supprimer ${fileItem.attachmentName}",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                )
            }
        }

        SettingsSectionCard(title = "Chargement automatique") {
            SettingsToggleRow(
                icon = Icons.Filled.Image,
                label = "Images",
                checked = prefs.autoImages,
                onCheckedChange = { v ->
                    scope.launch {
                        repository.updatePreferences(userId) { it.copy(autoImages = v) }
                            .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.Videocam,
                label = "Vidéos",
                checked = prefs.autoVideos,
                onCheckedChange = { v ->
                    scope.launch {
                        repository.updatePreferences(userId) { it.copy(autoVideos = v) }
                            .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsToggleRow(
                icon = Icons.Filled.Description,
                label = "Documents",
                checked = prefs.autoDocuments,
                onCheckedChange = { v ->
                    scope.launch {
                        repository.updatePreferences(userId) { it.copy(autoDocuments = v) }
                            .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Image,
                label = "Qualité d'envoi",
                reason = "Qualité originale conservée. Compression adaptative à intégrer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.PushPin,
                label = "Messages épinglés",
                reason = "Épinglage de messages à développer ; discussions épinglées disponibles ci-dessus."
            )
        }
    }

    pendingRestoreUri?.let { uri ->
        ConfirmActionDialog(
            title = "Restaurer l'archive ?",
            message = "Restaurer cette archive dans votre espace personnel ? Les discussions originales ne seront pas modifiées.",
            confirmLabel = "Restaurer",
            onConfirm = {
                pendingRestoreUri = null
                scope.launch {
                    busy = true
                    repository.restorePersonalArchive(userId, uri)
                        .onSuccess { onShowMessage("Archive personnelle restaurée (${it.messages.size} messages)") }
                        .onFailure { onShowMessage(it.message ?: "Archive invalide ou restauration impossible") }
                    busy = false
                }
            },
            onDismiss = { pendingRestoreUri = null }
        )
    }

    deleteFileTarget?.let { target ->
        ConfirmActionDialog(
            title = "Supprimer ce fichier ?",
            message = "Supprimer ${target.attachmentName} du stockage ? Il ne sera plus disponible dans la discussion.",
            confirmLabel = "Supprimer",
            destructive = true,
            onConfirm = {
                deleteFileTarget = null
                scope.launch {
                    repository.deleteSentFile(target, userId)
                        .onSuccess {
                            files = files.filterNot { it.id == target.id }
                            onShowMessage("Fichier supprimé")
                        }
                        .onFailure { onShowMessage(it.message ?: "Suppression impossible") }
                }
            },
            onDismiss = { deleteFileTarget = null }
        )
    }
}

@Composable
fun CallsSettingsContent(onShowMessage: (String) -> Unit) {
    val context = LocalContext.current

    fun checkPerm(perm: String): String {
        return if (ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED) {
            "Autorisé"
        } else {
            "Non vérifié ou refusé"
        }
    }

    var micStatus by remember { mutableStateOf(checkPerm(Manifest.permission.RECORD_AUDIO)) }
    var camStatus by remember { mutableStateOf(checkPerm(Manifest.permission.CAMERA)) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micStatus = if (granted) "Autorisé" else "Refusé"
        if (!granted) onShowMessage("Autorisation micro non accordée")
    }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        camStatus = if (granted) "Autorisé" else "Refusé"
        if (!granted) onShowMessage("Autorisation caméra non accordée")
    }

    SettingsSectionCard {
        SettingsUnavailableRow(
            icon = Icons.Filled.Phone,
            label = "Appels audio",
            reason = "Signalisation, réseau TURN et service d'appels à connecter."
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsUnavailableRow(
            icon = Icons.Filled.Videocam,
            label = "Appels vidéo",
            reason = "Service d'appels non connecté."
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsItemRow(
            icon = Icons.Filled.Mic,
            label = "Microphone",
            hint = micStatus,
            trailing = {
                OutlinedButton(
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Vérifier")
                }
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsItemRow(
            icon = Icons.Filled.PhotoCamera,
            label = "Caméra",
            hint = camStatus,
            trailing = {
                OutlinedButton(
                    onClick = { camLauncher.launch(Manifest.permission.CAMERA) },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Vérifier")
                }
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsUnavailableRow(
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            label = "Sonnerie des appels",
            reason = "Disponible après connexion du service d'appels."
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsUnavailableRow(
            icon = Icons.Filled.History,
            label = "Historique des appels",
            reason = "Aucun appel n'est enregistré actuellement."
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsUnavailableRow(
            icon = Icons.Filled.Shield,
            label = "Confidentialité des appels",
            reason = "Disponible après connexion du service d'appels."
        )
    }
}

@Composable
fun AccessibilitySettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sample by remember { mutableStateOf("Bonjour, bienvenue sur O'Grin.") }
    var ttsReady by remember { mutableStateOf(false) }

    val tts = remember(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.FRENCH
                ttsReady = true
            }
        }
        engine
    }

    DisposableEffect(tts) {
        onDispose { tts.shutdown() }
    }

    SettingsSectionCard {
        SettingsItemRow(
            icon = Icons.Filled.FormatSize,
            label = "Taille de police",
            trailing = {
                Text(
                    text = "${prefs.fontSize} px",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        )
        Slider(
            value = prefs.fontSize.toFloat(),
            onValueChange = { v ->
                val rounded = v.roundToInt().coerceIn(14, 22)
                scope.launch {
                    repository.updatePreferences(userId) { it.copy(fontSize = rounded) }
                        .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                }
            },
            valueRange = 14f..22f,
            steps = 7,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsToggleRow(
            icon = Icons.Filled.Contrast,
            label = "Contraste renforcé",
            checked = prefs.highContrast,
            onCheckedChange = { v ->
                scope.launch {
                    repository.updatePreferences(userId) { it.copy(highContrast = v) }
                        .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                }
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsToggleRow(
            icon = Icons.Filled.AccessibilityNew,
            label = "Réduire les animations",
            checked = prefs.reducedMotion,
            onCheckedChange = { v ->
                scope.launch {
                    repository.updatePreferences(userId) { it.copy(reducedMotion = v) }
                        .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                }
            }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsItemRow(
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            label = "Lecture vocale",
            trailing = {
                OutlinedButton(
                    onClick = {
                        if (!ttsReady) {
                            onShowMessage("Lecture vocale indisponible")
                        } else {
                            tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "ogrin_sample")
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Écouter")
                }
            }
        )
        OutlinedTextField(
            value = sample,
            onValueChange = { sample = it },
            label = { Text("Texte à lire") },
            colors = ogrinOutlinedTextFieldColors(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        SettingsUnavailableRow(
            icon = Icons.Filled.Mic,
            label = "Sous-titres des messages vocaux",
            reason = "Service de transcription à connecter."
        )
    }
}

@Composable
fun AdvancedSettingsContent(
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    fun saveAdvPref(transform: (UserPreferences) -> UserPreferences) {
        scope.launch {
            repository.updatePreferences(userId, transform)
                .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Langues") {
            SettingsToggleRow(
                icon = Icons.Filled.Translate,
                label = "Traduction automatique",
                checked = prefs.translation,
                onCheckedChange = { v -> saveAdvPref { it.copy(translation = v) } }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                LanguageDropdownRow(
                    label = "Messages reçus en",
                    selectedCode = prefs.language,
                    onSelect = { code -> saveAdvPref { it.copy(language = code) } }
                )
                LanguageDropdownRow(
                    label = "Mes envois traduits en",
                    selectedCode = prefs.outgoingLanguage,
                    onSelect = { code -> saveAdvPref { it.copy(outgoingLanguage = code) } }
                )
                Text(
                    text = "Préférences linguistiques synchronisées avec votre compte ; le moteur de traduction automatique en temps réel reste à connecter côté serveur.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SettingsSectionCard(title = "Discussions") {
            SettingsItemRow(
                icon = Icons.Filled.DeleteOutline,
                label = "Suppression des messages",
                hint = "Disponible dans le menu de chaque message."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.AutoAwesome,
                label = "Réactions",
                hint = "Disponible dans le menu de chaque message."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.Lock,
                label = "Verrouillage des suppressions",
                hint = "Disponible dans les paramètres de chaque discussion."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Edit,
                label = "Modification des messages envoyés",
                reason = "Historique d'édition et contrôle serveur à développer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Lock,
                label = "Verrouillage individuel par PIN",
                reason = "Protection locale sécurisée à intégrer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Person,
                label = "Plusieurs comptes simultanés",
                reason = "Gestion isolée des sessions à intégrer."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.Smartphone,
                label = "Synchronisation multi-appareils",
                hint = "Messages et préférences synchronisés après connexion."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Smartphone,
                label = "Sessions actives",
                reason = "Inventaire des appareils à développer."
            )
        }
    }
}

@Composable
fun HelpSettingsContent(
    userId: String,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var subject by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var expandedFaq by remember { mutableStateOf<String?>(null) }

    val faqs = listOf(
        "Comment bloquer un utilisateur ?" to "Ouvrez la discussion, puis ses paramètres et choisissez Bloquer.",
        "Comment supprimer un message ?" to "Ouvrez le menu du message par un appui long. La suppression pour tous est impossible si les messages sont verrouillés.",
        "Mes préférences sont-elles synchronisées ?" to "Oui, vos préférences de compte sont enregistrées et chargées sur chaque appareil connecté.",
        "Pourquoi certaines options sont-elles indisponibles ?" to "Les appels et certains contrôles de sécurité nécessitent des services supplémentaires."
    )

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSectionCard(title = "Centre d'aide") {
            faqs.forEachIndexed { idx, (q, a) ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                val isOpen = expandedFaq == q
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandedFaq = if (isOpen) null else q }
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(q, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null
                        )
                    }
                    AnimatedVisibility(visible = isOpen) {
                        Text(
                            text = a,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
        }

        SettingsSectionCard(title = "Contacter le support / Signaler un problème") {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "Votre demande sera conservée pour l'équipe O'Grin. Aucun délai de réponse n'est encore garanti.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = subject,
                    onValueChange = { if (it.length <= 120) subject = it },
                    label = { Text("Sujet") },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = details,
                    onValueChange = { if (it.length <= 4000) details = it },
                    label = { Text("Description du problème") },
                    minLines = 3,
                    maxLines = 6,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            repository.submitSupportRequest(userId, subject, details)
                                .onSuccess {
                                    subject = ""
                                    details = ""
                                    onShowMessage("Demande enregistrée")
                                }
                                .onFailure { onShowMessage(it.message ?: "Signalement non envoyé") }
                            busy = false
                        }
                    },
                    enabled = !busy && subject.trim().length >= 3 && details.trim().length >= 10,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Envoyer")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.Flag,
                label = "Signaler un utilisateur",
                hint = "Disponible dans les paramètres de sa discussion."
            )
        }

        SettingsSectionCard(title = "Informations légales") {
            SettingsUnavailableRow(
                icon = Icons.Filled.Description,
                label = "Conditions générales d'utilisation",
                reason = "Document officiel à fournir et à valider avant commercialisation."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsUnavailableRow(
                icon = Icons.Filled.Shield,
                label = "Politique de confidentialité",
                reason = "Document officiel à fournir : responsable, finalités, conservation et droits."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            SettingsItemRow(
                icon = Icons.Filled.Info,
                label = "À propos de O'Grin",
                hint = "Messagerie et Grins du jour · Version ${AppConstants.SETTINGS_VERSION}"
            )
        }
    }
}

@Composable
fun LogoutSettingsContent(
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit,
    onSignedOut: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var confirmScope by remember { mutableStateOf<Boolean?>(null) } // false = local, true = global
    var busy by remember { mutableStateOf(false) }

    SettingsSectionCard {
        SettingsItemRow(
            icon = Icons.AutoMirrored.Filled.Logout,
            label = "Déconnexion",
            hint = "Choisissez si vous souhaitez fermer uniquement cette session ou toutes vos sessions.",
            destructive = true
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            OutlinedButton(
                onClick = { confirmScope = false },
                enabled = !busy,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("logout_local_button")
            ) {
                Text("Cet appareil")
            }
            Button(
                onClick = { confirmScope = true },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("logout_global_button")
            ) {
                Text("Tous les appareils")
            }
        }
    }

    confirmScope?.let { global ->
        ConfirmActionDialog(
            title = if (global) "Déconnecter tous vos appareils ?" else "Se déconnecter ?",
            message = if (global) {
                "Déconnecter tous vos appareils ? Les accès en cours peuvent rester valides jusqu'à expiration de leur session."
            } else {
                "Vous déconnecter de cet appareil ?"
            },
            confirmLabel = "Déconnecter",
            destructive = global,
            onConfirm = {
                confirmScope = null
                scope.launch {
                    busy = true
                    repository.signOut(global = global)
                    busy = false
                    onShowMessage("Déconnecté")
                    onSignedOut()
                }
            },
            onDismiss = { confirmScope = null }
        )
    }
}
