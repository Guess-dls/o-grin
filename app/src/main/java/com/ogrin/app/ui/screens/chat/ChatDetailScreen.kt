package com.ogrin.app.ui.screens.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.speech.tts.TextToSpeech
import android.webkit.MimeTypeMap
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ogrin.app.data.local.LocalFileGuard
import com.ogrin.app.data.model.*
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import com.ogrin.app.ui.components.AuthorizedAsyncImage
import com.ogrin.app.ui.components.UserAvatar
import com.ogrin.app.ui.components.formatFileSize
import com.ogrin.app.ui.components.formatTimeOnly
import com.ogrin.app.ui.theme.LocalOGrinColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatDetailScreen(
    userId: String,
    convId: String,
    repository: OGrinRepository,
    prefs: UserPreferences,
    isOnline: Boolean,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repository.observeChatDetail(userId, convId).collectAsState(
        initial = ChatDetailState(conversationId = convId)
    )
    val trOverride by repository.sessionStore.observeChatTranslateOverride(userId, convId).collectAsState(initial = null)
    val effectiveTr = trOverride ?: TranslateSettings(prefs.translation, prefs.language, prefs.outgoingLanguage)
    val trCustom = trOverride != null

    var text by rememberSaveable(convId) { mutableStateOf("") }
    var searchOpen by rememberSaveable(convId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(convId) { mutableStateOf("") }
    var timerOpen by remember { mutableStateOf(false) }
    var lockOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var actionMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var recording by remember { mutableStateOf(false) }
    var viewOncePreviewMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var videoPreviewFile by remember { mutableStateOf<File?>(null) }

    // Text-to-Speech for "Écouter le message"
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.FRENCH
            }
        }
        tts = engine
        onDispose { engine.shutdown() }
    }

    // Audio playback state
    var playingMsgId by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(userId, convId) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
            playingMsgId = null
        }
    }
    LaunchedEffect(userId) {
        viewOncePreviewMsg = null
        videoPreviewFile = null
        recording = false
    }

    fun togglePlayAudio(msg: ChatMessage) {
        val path = msg.attachmentPath ?: return
        if (playingMsgId == msg.id) {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
            playingMsgId = null
            return
        }
        mediaPlayer?.release()
        scope.launch {
            val resolvedFile = repository.resolvePrivateMediaFile(userId, "attachments", path).getOrElse { err ->
                onShowMessage(err.message ?: "Audio indisponible")
                return@launch
            }
            runCatching {
                val mp = MediaPlayer().apply {
                    setDataSource(resolvedFile.absolutePath)
                    prepare()
                    start()
                    setOnCompletionListener {
                        playingMsgId = null
                        it.release()
                        mediaPlayer = null
                    }
                }
                mediaPlayer = mp
                playingMsgId = msg.id
            }.onFailure {
                onShowMessage("Lecture audio impossible")
            }
        }
    }

    fun openVideoAttachment(msg: ChatMessage) {
        val path = msg.attachmentPath ?: return
        scope.launch {
            val resolved = repository.resolvePrivateMediaFile(userId, "attachments", path).getOrElse { err ->
                onShowMessage(err.message ?: "Vidéo indisponible")
                return@launch
            }
            videoPreviewFile = resolved
        }
    }

    fun openDocumentAttachment(msg: ChatMessage) {
        val path = msg.attachmentPath ?: return
        scope.launch {
            val shareFile = repository.prepareShareableMediaFile(
                userId = userId,
                bucket = "attachments",
                rawPath = path,
                preferredFileName = msg.attachmentName
            ).getOrElse { err ->
                onShowMessage(err.message ?: "Document indisponible")
                return@launch
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
            val ext = shareFile.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                context.startActivity(Intent.createChooser(intent, msg.attachmentName ?: "Ouvrir le document"))
            }.onFailure {
                onShowMessage("Aucune application disponible pour ouvrir ce fichier")
            }
        }
    }

    // Pickers
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                for (u in uris) {
                    repository.sendAttachmentUri(userId, convId, u, null, viewOnce = false)
                        .onFailure { onShowMessage(it.message ?: "Envoi impossible") }
                }
            }
        }
    }
    val snapPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                repository.sendAttachmentUri(userId, convId, uri, null, viewOnce = true)
                    .onFailure { onShowMessage(it.message ?: "Instantané impossible") }
            }
        }
    }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                repository.sendAttachmentUri(userId, convId, uri, null, viewOnce = false)
                    .onFailure { onShowMessage(it.message ?: "Envoi impossible") }
            }
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recording = true
        else onShowMessage("Micro non autorisé")
    }

    // Mark conversation read on entry and new messages
    LaunchedEffect(convId, state.messages.size) {
        repository.markConversationRead(userId, convId)
    }

    val listState = rememberLazyListState()
    val filteredMessages = remember(state.messages, searchOpen, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (!searchOpen || q.isEmpty()) state.messages
        else state.messages.filter { it.kind != "system" && it.body.lowercase().contains(q) }
    }

    LaunchedEffect(filteredMessages.size) {
        if (filteredMessages.isNotEmpty()) {
            listState.animateScrollToItem(filteredMessages.size - 1)
        }
    }

    if (state.notFound) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(
                    text = if (isOnline) "Discussion introuvable." else "Cette discussion n'a pas encore été chargée sur cet appareil.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = onBack) { Text("Retour") }
            }
        }
        return
    }

    val extra = LocalOGrinColors.current
    val primaryDotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val peachTop = Color(0xFFFFF1E4)
    val peachBottom = MaterialTheme.colorScheme.background

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                    if (searchOpen) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Rechercher dans la discussion") },
                            singleLine = true,
                            colors = ogrinOutlinedTextFieldColors(),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { settingsOpen = true }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            UserAvatar(
                                name = state.other?.displayName ?: "?",
                                url = state.other?.avatarUrl,
                                size = 40.dp,
                                ownerUserId = userId,
                                repository = repository
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = state.other?.displayName ?: "",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(onClick = { timerOpen = !timerOpen }) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Timer,
                                contentDescription = "Messages éphémères",
                                tint = if (state.disappearSeconds > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (state.disappearSeconds > 0) {
                                Text(
                                    text = disappearLabel(state.disappearSeconds),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .offset(y = 4.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = { lockOpen = true }) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = "Verrouillage des messages",
                            tint = if (state.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (searchOpen) {
                        IconButton(onClick = { searchOpen = false; searchQuery = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Fermer la recherche")
                        }
                    } else {
                        IconButton(onClick = { settingsOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Paramètres de la conversation")
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                if (effectiveTr.on) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                            .clickable { settingsOpen = true }
                            .padding(vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${effectiveTr.lang.uppercase()} ⇄ ${effectiveTr.out.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                AnimatedVisibility(visible = timerOpen) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        AppConstants.DISAPPEAR_DURATIONS.forEach { d ->
                            val selected = state.disappearSeconds == d
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    timerOpen = false
                                    scope.launch {
                                        repository.setDisappearSeconds(convId, d, userId)
                                            .onFailure { onShowMessage(it.message ?: "Impossible de modifier le minuteur") }
                                    }
                                },
                                label = {
                                    Text(if (d == 0) "Off" else disappearLabel(d), fontWeight = FontWeight.SemiBold)
                                }
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                if (state.blockedByMe || state.blockedByOther) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    ) {
                        Text(
                            text = if (state.blockedByMe) "Vous avez bloqué ce contact. " else "Vous ne pouvez plus répondre à cette discussion.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.blockedByMe) {
                            Text(
                                text = "Débloquer",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { settingsOpen = true }
                            )
                        }
                    }
                } else if (recording) {
                    VoiceRecorderBar(
                        userId = userId,
                        repository = repository,
                        onCancel = { recording = false },
                        onSendFile = { file ->
                            recording = false
                            scope.launch {
                                repository.sendRecordedAudioFile(userId, convId, file)
                                    .onFailure { onShowMessage(it.message ?: "Envoi impossible") }
                            }
                        },
                        onError = { msg ->
                            recording = false
                            onShowMessage(msg)
                        }
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        IconButton(
                            onClick = { attachMenuOpen = true },
                            modifier = Modifier.testTag("chat_attach_button")
                        ) {
                            Icon(Icons.Filled.AttachFile, contentDescription = "Joindre")
                        }
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            placeholder = { Text("Message") },
                            maxLines = 4,
                            colors = ogrinOutlinedTextFieldColors(),
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        if (text.isNotBlank()) {
                            FilledIconButton(
                                onClick = {
                                    val body = text
                                    text = ""
                                    scope.launch {
                                        val res = repository.sendTextMessage(userId, convId, body)
                                        res.onSuccess { sent ->
                                            if (!isOnline) {
                                                onShowMessage("Message enregistré sur cet appareil. Envoi au retour du réseau.")
                                            }
                                            if (sent.sendStatus == MessageSendStatus.FAILED) {
                                                onShowMessage("Échec de l'envoi")
                                            }
                                        }.onFailure {
                                            onShowMessage(it.message ?: "Message invalide")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("chat_send_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer")
                            }
                        } else {
                            FilledIconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) recording = true
                                    else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("chat_mic_button")
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = "Message vocal")
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val wallModifier = when (prefs.wallpaper) {
            "peach" -> Modifier.background(Brush.verticalGradient(listOf(peachTop, peachBottom)))
            "dots" -> Modifier
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                .drawBehind {
                    val step = 18.dp.toPx()
                    var y = 0f
                    while (y < size.height) {
                        var x = 0f
                        while (x < size.width) {
                            drawCircle(primaryDotColor, radius = 1.5.dp.toPx(), center = Offset(x, y))
                            x += step
                        }
                        y += step
                    }
                }
            else -> Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .then(wallModifier)
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (prefs.bubble == "compact") 4.dp else 8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (searchOpen && searchQuery.isNotBlank() && filteredMessages.isEmpty()) {
                    item {
                        Text(
                            text = "Aucun message trouvé",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(24.dp)
                        )
                    }
                }

                items(filteredMessages, key = { it.clientId }) { msg ->
                    val mine = msg.senderId == userId
                    if (msg.kind == "system") {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp
                            ) {
                                Text(
                                    text = msg.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    } else if (msg.deletedAt != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color.Transparent,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.clickable { actionMsg = msg }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Filled.DoNotDisturb, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Message supprimé", fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    } else {
                        val hasMedia = msg.attachmentKind == "image" || msg.attachmentKind == "video"
                        val bubbleShape = RoundedCornerShape(
                            topStart = 18.dp,
                            topEnd = 18.dp,
                            bottomStart = if (mine) 18.dp else 4.dp,
                            bottomEnd = if (mine) 4.dp else 18.dp
                        )
                        val bubbleColor = if (mine) extra.bubbleOut else extra.bubbleIn
                        val textColor = if (mine) extra.bubbleOutForeground else extra.bubbleInForeground

                        Column(
                            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Surface(
                                shape = bubbleShape,
                                color = bubbleColor,
                                tonalElevation = if (mine) 0.dp else 1.dp,
                                modifier = Modifier
                                    .widthIn(max = 310.dp)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = { actionMsg = msg }
                                    )
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = if (hasMedia && !msg.viewOnce) 4.dp else 14.dp,
                                        vertical = if (hasMedia && !msg.viewOnce) 4.dp else 8.dp
                                    )
                                ) {
                                    if (msg.attachmentPath != null) {
                                        if (msg.viewOnce) {
                                            ViewOnceRow(
                                                msg = msg,
                                                mine = mine,
                                                onOpen = {
                                                    if (!isOnline) {
                                                        onShowMessage("Les instantanés nécessitent une connexion")
                                                    } else {
                                                        scope.launch {
                                                            repository.openViewOnce(userId, msg.id)
                                                            viewOncePreviewMsg = msg
                                                        }
                                                    }
                                                }
                                            )
                                        } else {
                                            AttachmentBubbleContent(
                                                userId = userId,
                                                repository = repository,
                                                msg = msg,
                                                mine = mine,
                                                prefs = prefs,
                                                textColor = textColor,
                                                isPlayingAudio = playingMsgId == msg.id,
                                                onToggleAudio = { togglePlayAudio(msg) },
                                                onOpenVideo = { openVideoAttachment(msg) },
                                                onOpenDocument = { openDocumentAttachment(msg) },
                                                onShowMessage = onShowMessage
                                            )
                                        }
                                    }
                                    if (msg.body.isNotBlank()) {
                                        Text(
                                            text = msg.body,
                                            color = textColor,
                                            style = MaterialTheme.typography.bodyLarge,
                                            modifier = if (hasMedia && !msg.viewOnce) Modifier.padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.End,
                                        modifier = Modifier
                                            .align(Alignment.End)
                                            .padding(
                                                top = 2.dp,
                                                start = if (hasMedia && !msg.viewOnce) 8.dp else 0.dp,
                                                end = if (hasMedia && !msg.viewOnce) 8.dp else 0.dp
                                            )
                                    ) {
                                        Text(
                                            text = formatTimeOnly(msg.createdAt),
                                            fontSize = 10.sp,
                                            color = textColor.copy(alpha = 0.78f)
                                        )
                                        if (msg.expiresAt != null) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(Icons.Filled.Timer, contentDescription = "Éphémère", tint = textColor.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                                        }
                                        if (mine) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            when (msg.sendStatus) {
                                                MessageSendStatus.PENDING -> Icon(Icons.Filled.Schedule, contentDescription = "En attente", tint = textColor.copy(alpha = 0.8f), modifier = Modifier.size(13.dp))
                                                MessageSendStatus.FAILED -> Icon(
                                                    Icons.Filled.ErrorOutline,
                                                    contentDescription = "Échec, réessayer",
                                                    tint = Color.Yellow,
                                                    modifier = Modifier
                                                        .size(15.dp)
                                                        .clickable { scope.launch { repository.retrySendMessage(msg.id, userId) } }
                                                )
                                                MessageSendStatus.CONFIRMED -> {
                                                    val read = state.otherLastReadAt >= msg.createdAt
                                                    Icon(
                                                        imageVector = if (read) Icons.Filled.DoneAll else Icons.Filled.Done,
                                                        contentDescription = if (read) "Lu" else "Envoyé",
                                                        tint = textColor.copy(alpha = 0.85f),
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Reaction pills
                            if (msg.reactions.isNotEmpty()) {
                                val counts = msg.reactions.values.groupingBy { it }.eachCount()
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 2.dp, end = 6.dp)
                                ) {
                                    counts.forEach { (emoji, count) ->
                                        val isMine = msg.reactions[userId] == emoji
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surface,
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                if (isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                            ),
                                            modifier = Modifier.clickable {
                                                scope.launch { repository.toggleMessageReaction(userId, msg.id, emoji, msg.reactions[userId]) }
                                            }
                                        ) {
                                            Text(
                                                text = if (count > 1) "$emoji $count" else emoji,
                                                fontSize = 12.sp,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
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
    }

    if (lockOpen) {
        ModalBottomSheet(onDismissRequest = { lockOpen = false }) {
            Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("Paramètres de la discussion", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (state.locked) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (state.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (state.locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                contentDescription = null,
                                tint = if (state.locked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Verrouillage des messages", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (state.locked) "Suppression pour tous désactivée" else "Suppression pour tous autorisée",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.locked,
                            enabled = state.isAdmin,
                            onCheckedChange = { locked ->
                                scope.launch {
                                    repository.setMessagesLocked(userId, convId, locked)
                                        .onFailure { onShowMessage(it.message ?: "Impossible") }
                                }
                            }
                        )
                    }
                }
                if (!state.isAdmin) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Seuls les administrateurs peuvent modifier ce réglage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (actionMsg != null) {
        val m = actionMsg!!
        ModalBottomSheet(onDismissRequest = { actionMsg = null }) {
            Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary)
                        .padding(vertical = 8.dp)
                ) {
                    AppConstants.CHAT_REACTIONS.forEach { emoji ->
                        val selected = m.reactions[userId] == emoji
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent)
                                .clickable {
                                    scope.launch { repository.toggleMessageReaction(userId, m.id, emoji, m.reactions[userId]) }
                                    actionMsg = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(emoji, fontSize = 22.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                if (m.body.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                tts?.speak(m.body, TextToSpeech.QUEUE_FLUSH, null, m.id)
                                actionMsg = null
                            }
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Écouter le message", fontWeight = FontWeight.Medium)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            scope.launch { repository.hideMessageForMe(userId, m.id) }
                            actionMsg = null
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp)
                ) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Supprimer pour moi", fontWeight = FontWeight.Medium)
                }
                if (m.senderId == userId && m.deletedAt == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !state.locked) {
                                scope.launch {
                                    repository.deleteMessageForEveryone(m.id, userId)
                                        .onFailure { onShowMessage(it.message ?: "Impossible de supprimer") }
                                }
                                actionMsg = null
                            }
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        Icon(
                            imageVector = if (state.locked) Icons.Filled.Lock else Icons.Filled.Delete,
                            contentDescription = null,
                            tint = if (state.locked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Supprimer pour tout le monde",
                            fontWeight = FontWeight.Medium,
                            color = if (state.locked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }

    if (attachMenuOpen) {
        ModalBottomSheet(onDismissRequest = { attachMenuOpen = false }) {
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 32.dp, top = 8.dp)
            ) {
                AttachOption(Icons.Filled.Image, "Photo / Vidéo") {
                    attachMenuOpen = false
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
                AttachOption(Icons.Filled.Description, "Document") {
                    attachMenuOpen = false
                    docPicker.launch(arrayOf("*/*"))
                }
                AttachOption(Icons.Filled.LocalFireDepartment, "Instantané") {
                    attachMenuOpen = false
                    snapPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
            }
        }
    }

    if (settingsOpen) {
        ConversationSettingsSheet(
            userId = userId,
            convId = convId,
            other = state.other,
            messages = state.messages,
            locked = state.locked,
            blockedByMe = state.blockedByMe,
            tr = effectiveTr,
            trCustom = trCustom,
            repository = repository,
            onUpdateTr = { next ->
                scope.launch { repository.sessionStore.setChatTranslateOverride(userId, convId, next) }
            },
            onResetTr = {
                scope.launch { repository.sessionStore.setChatTranslateOverride(userId, convId, null) }
            },
            onTriggerSearch = { searchOpen = true },
            onOpenLock = { lockOpen = true },
            onMarkedUnread = onBack,
            onShowMessage = onShowMessage,
            onDismiss = { settingsOpen = false }
        )
    }

    if (viewOncePreviewMsg != null) {
        val m = viewOncePreviewMsg!!
        var viewOnceVideo by remember(m.id) { mutableStateOf<File?>(null) }
        LaunchedEffect(m.id, m.attachmentKind) {
            if (m.attachmentKind == "video" && m.attachmentPath != null) {
                viewOnceVideo = repository.resolvePrivateMediaFile(userId, "attachments", m.attachmentPath).getOrNull()
            }
        }
        Dialog(
            onDismissRequest = { viewOncePreviewMsg = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                if (m.attachmentPath != null) {
                    if (m.attachmentKind == "video") {
                        val vf = viewOnceVideo
                        if (vf != null) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        val vv = this
                                        setMediaController(MediaController(ctx).apply { setAnchorView(vv) })
                                        setVideoPath(vf.absolutePath)
                                        start()
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }
                    } else {
                        AuthorizedAsyncImage(
                            ownerUserId = userId,
                            model = m.attachmentPath,
                            repository = repository,
                            contentDescription = "Instantané",
                            contentScale = ContentScale.Fit,
                            bucket = "attachments",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                IconButton(
                    onClick = { viewOncePreviewMsg = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Fermer")
                }
            }
        }
    }

    if (videoPreviewFile != null) {
        val vFile = videoPreviewFile!!
        Dialog(
            onDismissRequest = { videoPreviewFile = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val mc = MediaController(ctx)
                            mc.setAnchorView(this)
                            setMediaController(mc)
                            setVideoPath(vFile.absolutePath)
                            setOnCompletionListener { }
                            start()
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                IconButton(
                    onClick = { videoPreviewFile = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Fermer la vidéo")
                }
            }
        }
    }
}

@Composable
private fun AttachOption(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AttachmentBubbleContent(
    userId: String,
    repository: OGrinRepository,
    msg: ChatMessage,
    mine: Boolean,
    prefs: UserPreferences,
    textColor: Color,
    isPlayingAudio: Boolean,
    onToggleAudio: () -> Unit,
    onOpenVideo: () -> Unit,
    onOpenDocument: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val path = msg.attachmentPath
    val isRemoteIncoming = !mine && path != null && !LocalFileGuard.isExplicitLocalFileReference(path)
    var cachedFile by remember(msg.id, path) { mutableStateOf<java.io.File?>(null) }
    var downloading by remember(msg.id) { mutableStateOf(false) }

    val autoEnabled = when (msg.attachmentKind) {
        "image" -> prefs.autoImages
        "video" -> prefs.autoVideos
        "audio" -> true
        else -> prefs.autoDocuments
    }

    LaunchedEffect(msg.id, path, autoEnabled) {
        if (path != null) {
            val existing = repository.peekCachedPrivateMediaFile(userId, "attachments", path)
            cachedFile = existing
            if (existing == null && isRemoteIncoming && autoEnabled) {
                downloading = true
                cachedFile = repository.resolvePrivateMediaFile(userId, "attachments", path).getOrNull()
                downloading = false
            }
        }
    }

    if (isRemoteIncoming && !autoEnabled && cachedFile == null && msg.attachmentKind != "audio") {
        val kindLabel = when (msg.attachmentKind) {
            "image" -> "Image"
            "video" -> "Vidéo"
            else -> msg.attachmentName ?: "Document"
        }
        val sizeStr = formatFileSize(msg.attachmentSize)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(textColor.copy(alpha = 0.12f))
                .clickable(enabled = !downloading) {
                    scope.launch {
                        downloading = true
                        repository.resolvePrivateMediaFile(userId, "attachments", path)
                            .onSuccess { cachedFile = it }
                            .onFailure { onShowMessage(it.message ?: "Téléchargement impossible") }
                        downloading = false
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (downloading) {
                CircularProgressIndicator(strokeWidth = 2.dp, color = textColor, modifier = Modifier.size(20.dp))
            } else {
                Icon(Icons.Filled.Download, contentDescription = "Télécharger", tint = textColor)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text("Télécharger · $kindLabel", color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sizeStr.isNotBlank()) {
                    Text(sizeStr, color = textColor.copy(alpha = 0.75f), fontSize = 11.sp)
                }
            }
        }
        return
    }

    when (msg.attachmentKind) {
        "image" -> {
            AuthorizedAsyncImage(
                ownerUserId = userId,
                model = cachedFile?.toURI()?.toString() ?: msg.attachmentPath,
                repository = repository,
                contentDescription = msg.attachmentName ?: "Image",
                contentScale = ContentScale.Crop,
                bucket = "attachments",
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
        }
        "video" -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .clickable(onClick = onOpenVideo),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.PlayCircle, contentDescription = "Lire la vidéo", tint = Color.White, modifier = Modifier.size(48.dp))
            }
        }
        "audio" -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(onClick = onToggleAudio)
                    .padding(vertical = 4.dp)
            ) {
                Icon(
                    imageVector = if (isPlayingAudio) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlayingAudio) "Arrêter" else "Écouter",
                    tint = textColor
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Message vocal", color = textColor, fontWeight = FontWeight.Medium)
            }
        }
        else -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(textColor.copy(alpha = 0.12f))
                    .clickable(onClick = onOpenDocument)
                    .padding(10.dp)
            ) {
                Icon(Icons.Filled.Description, contentDescription = "Ouvrir le document", tint = textColor)
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(msg.attachmentName ?: "Document", color = textColor, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatFileSize(msg.attachmentSize), color = textColor.copy(alpha = 0.75f), fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ViewOnceRow(msg: ChatMessage, mine: Boolean, onOpen: () -> Unit) {
    val label = if (msg.attachmentKind == "video") "Vidéo instantanée" else "Photo instantanée"
    if (mine) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("$label · ${if (msg.viewOnceOpened) "Ouverte" else "Non ouverte"}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    } else if (msg.viewOnceOpened) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("$label · Ouverte", fontSize = 13.sp)
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable(onClick = onOpen).padding(vertical = 4.dp)
        ) {
            Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("$label · Toucher pour voir", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VoiceRecorderBar(
    userId: String,
    repository: OGrinRepository,
    onCancel: () -> Unit,
    onSendFile: (File) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    var secs by remember { mutableIntStateOf(0) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    var handedOff by remember { mutableStateOf(false) }

    LaunchedEffect(userId) {
        val file = repository.createVoiceNoteTempFile(userId).getOrElse {
            onError("Accès refusé")
            return@LaunchedEffect
        }
        outputFile = file
        runCatching {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
        }.onFailure {
            runCatching { file.delete() }
            onError("Micro indisponible")
            return@LaunchedEffect
        }
        while (true) {
            delay(1000)
            secs++
        }
    }

    DisposableEffect(userId) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            if (!handedOff) {
                runCatching { outputFile?.delete() }
            }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(10.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondary)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        IconButton(onClick = {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            runCatching { outputFile?.delete() }
            onCancel()
        }) {
            Icon(Icons.Filled.Delete, contentDescription = "Annuler", tint = MaterialTheme.colorScheme.error)
        }
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${secs / 60}:${(secs % 60).toString().padStart(2, '0')}",
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        FilledIconButton(onClick = {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            val ready = outputFile
            if (ready != null) {
                handedOff = true
                onSendFile(ready)
            } else {
                onCancel()
            }
        }) {
            Icon(Icons.Filled.Stop, contentDescription = "Envoyer le vocal")
        }
    }
}

private fun disappearLabel(seconds: Int): String = when {
    seconds >= 7776000 -> "90j"
    seconds >= 604800 -> "7j"
    seconds >= 86400 -> "24h"
    else -> "1h"
}
