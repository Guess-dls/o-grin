package com.ogrin.app.ui.screens.grins

import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ogrin.app.data.model.AppConstants
import com.ogrin.app.data.model.GrinGroup
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.AuthorizedAsyncImage
import com.ogrin.app.ui.components.ConfirmActionDialog
import com.ogrin.app.ui.components.UserAvatar
import com.ogrin.app.ui.components.formatTimeAgo
import com.ogrin.app.ui.theme.SoraFontFamily
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import com.ogrin.app.ui.theme.parseHexColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrinViewerOverlay(
    userId: String,
    groups: List<GrinGroup>,
    startIndex: Int,
    repository: OGrinRepository,
    isOnline: Boolean,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var gi by remember { mutableIntStateOf(startIndex.coerceIn(0, (groups.size - 1).coerceAtLeast(0))) }
    var ii by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var reply by remember { mutableStateOf("") }
    var viewsSheetOpen by remember { mutableStateOf(false) }
    var burstEmoji by remember { mutableStateOf<String?>(null) }
    var sendingReply by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val group = groups.getOrNull(gi)
    val grin = group?.grins?.getOrNull(ii)
    val isMine = group?.author?.id == userId
    val stopped = paused || held || viewsSheetOpen || reply.isNotEmpty() || sendingReply || confirmDelete

    fun next() {
        val curGroup = groups.getOrNull(gi) ?: return onDismiss()
        if (ii < curGroup.grins.size - 1) {
            ii++
        } else if (gi < groups.size - 1) {
            gi++
            ii = 0
        } else {
            onDismiss()
        }
    }

    fun prev() {
        if (ii > 0) {
            ii--
        } else if (gi > 0) {
            gi--
            ii = (groups[gi].grins.size - 1).coerceAtLeast(0)
        } else {
            progress = 0f
        }
    }

    // Record view
    LaunchedEffect(grin?.id) {
        progress = 0f
        if (grin != null && !isMine) {
            repository.recordGrinView(userId, grin.id)
        }
    }

    // Auto progress 5s per story
    LaunchedEffect(grin?.id, stopped) {
        if (grin == null || stopped) return@LaunchedEffect
        val totalMs = 5000L
        val stepMs = 50L
        var elapsed = (progress * totalMs).toLong()
        while (elapsed < totalMs) {
            delay(stepMs)
            elapsed += stepMs
            progress = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)
        }
        next()
    }

    LaunchedEffect(burstEmoji) {
        if (burstEmoji != null) {
            delay(950)
            burstEmoji = null
        }
    }

    if (group == null || grin == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // Content
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (grin.kind == "text") parseHexColor(grin.bg) else MaterialTheme.colorScheme.background
                    )
                    .pointerInput(gi, ii) {
                        detectTapGestures(
                            onLongPress = { held = true },
                            onPress = {
                                tryAwaitRelease()
                                held = false
                            },
                            onTap = { offset ->
                                if (offset.x < size.width / 3f) prev() else next()
                            }
                        )
                    }
            ) {
                when (grin.kind) {
                    "text" -> {
                        Text(
                            text = grin.body,
                            fontFamily = SoraFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 28.sp,
                            color = parseHexColor(grin.textColor, Color.White),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(32.dp)
                        )
                    }
                    "image" -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            AuthorizedAsyncImage(
                                ownerUserId = userId,
                                model = grin.mediaPath,
                                repository = repository,
                                contentDescription = "Grin",
                                contentScale = ContentScale.Fit,
                                bucket = "grins",
                                modifier = Modifier.fillMaxSize()
                            )
                            if (grin.body.isNotBlank()) {
                                Text(
                                    text = grin.body,
                                    fontFamily = SoraFontFamily,
                                    color = parseHexColor(grin.textColor, Color.White),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 140.dp, start = 24.dp, end = 24.dp)
                                )
                            }
                        }
                    }
                    "video" -> {
                        var videoFile by remember(grin.id, grin.mediaPath) { mutableStateOf<File?>(null) }
                        var videoFailed by remember(grin.id, grin.mediaPath) { mutableStateOf(false) }
                        LaunchedEffect(grin.id, grin.mediaPath) {
                            videoFailed = false
                            videoFile = repository.resolvePrivateMediaFile(userId, "grins", grin.mediaPath)
                                .onFailure { videoFailed = true }
                                .getOrNull()
                        }
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            val resolved = videoFile
                            if (resolved != null) {
                                AndroidView(
                                    factory = { ctx ->
                                        VideoView(ctx).apply {
                                            setVideoPath(resolved.absolutePath)
                                            setOnPreparedListener { mp ->
                                                mp.isLooping = true
                                                if (!stopped) start()
                                            }
                                        }
                                    },
                                    update = { view ->
                                        if (stopped && view.isPlaying) view.pause()
                                        else if (!stopped && !view.isPlaying) view.start()
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (videoFailed) {
                                Icon(Icons.Filled.VideocamOff, contentDescription = "Vidéo indisponible", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(64.dp))
                            } else {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            }
                            if (grin.body.isNotBlank()) {
                                Text(
                                    text = grin.body,
                                    fontFamily = SoraFontFamily,
                                    color = parseHexColor(grin.textColor, Color.White),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 140.dp, start = 24.dp, end = 24.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Header overlay
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    group.grins.forEachIndexed { k, _ ->
                        val p = when {
                            k < ii -> 1f
                            k == ii -> progress
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(p)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    GrinRing(active = true, seen = false) {
                        UserAvatar(
                            name = group.author.displayName,
                            url = group.author.avatarUrl,
                            size = 36.dp,
                            ownerUserId = userId,
                            repository = repository
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isMine) "Mon Grin" else group.author.displayName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = formatTimeAgo(grin.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { paused = !paused }) {
                        Icon(
                            imageVector = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (paused) "Lecture" else "Pause"
                        )
                    }
                    if (isMine) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Supprimer ce Grin", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer")
                    }
                }
            }

            // Reaction burst
            AnimatedVisibility(
                visible = burstEmoji != null,
                enter = scaleIn(),
                exit = scaleOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Text(text = burstEmoji.orEmpty(), fontSize = 84.sp)
            }

            // Bottom bar
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
                            )
                        )
                    )
                    .padding(horizontal = 14.dp, vertical = 16.dp)
            ) {
                if (isMine) {
                    FilledTonalIconButton(
                        onClick = { viewsSheetOpen = true },
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(Icons.Filled.Visibility, contentDescription = "Vues et réactions", tint = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                    ) {
                        AppConstants.GRIN_EMOJIS.forEach { emoji ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .size(40.dp)
                                    .clickable {
                                        burstEmoji = emoji
                                        scope.launch {
                                            repository.reactToGrin(userId, grin.id, emoji)
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(emoji, fontSize = 19.sp)
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = reply,
                            onValueChange = { reply = it },
                            placeholder = { Text("Répondre à ${group.author.displayName}…") },
                            singleLine = true,
                            colors = ogrinOutlinedTextFieldColors(),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledIconButton(
                            onClick = {
                                if (reply.isBlank() || sendingReply) return@FilledIconButton
                                if (!isOnline) {
                                    onShowMessage("Répondez depuis la discussion pour mettre votre texte en attente")
                                    return@FilledIconButton
                                }
                                val msgBody = reply
                                scope.launch {
                                    sendingReply = true
                                    repository.replyToGrin(userId, grin, msgBody)
                                        .onSuccess {
                                            reply = ""
                                            onShowMessage("Réponse envoyée en privé")
                                        }
                                        .onFailure { onShowMessage("Envoi impossible") }
                                    sendingReply = false
                                }
                            },
                            enabled = reply.isNotBlank() && !sendingReply,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Ta réponse sera envoyée en privé",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (viewsSheetOpen) {
        val views by repository.observeGrinViews(grin.id, userId).collectAsState(initial = emptyList())
        ModalBottomSheet(onDismissRequest = { viewsSheetOpen = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Visibility, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("${views.size} vue${if (views.size > 1) "s" else ""}", style = MaterialTheme.typography.titleMedium)
                        Text("Les personnes qui ont vu ton Grin", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                if (views.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp)
                    ) {
                        Icon(Icons.Filled.Visibility, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Pas encore de vues", fontWeight = FontWeight.SemiBold)
                        Text("Les personnes qui regarderont ton Grin apparaîtront ici.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(views, key = { it.viewer.id }) { v ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                            ) {
                                UserAvatar(
                                    name = v.viewer.displayName,
                                    url = v.viewer.avatarUrl,
                                    size = 42.dp,
                                    ownerUserId = userId,
                                    repository = repository
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(v.viewer.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(formatTimeAgo(v.viewedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(v.emojis.takeLast(3).joinToString(""), fontSize = 20.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmActionDialog(
            title = "Supprimer ce Grin ?",
            message = "Ce Grin du jour sera retiré immédiatement.",
            confirmLabel = "Supprimer",
            destructive = true,
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    repository.deleteGrin(grin.id, userId)
                        .onSuccess {
                            onShowMessage("Grin supprimé")
                            onDismiss()
                        }
                        .onFailure { onShowMessage(it.message ?: "Suppression refusée") }
                }
            },
            onDismiss = { confirmDelete = false }
        )
    }
}
