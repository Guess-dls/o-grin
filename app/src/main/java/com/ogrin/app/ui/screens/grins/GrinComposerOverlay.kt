package com.ogrin.app.ui.screens.grins

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ogrin.app.data.model.AppConstants
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.AuthorizedAsyncImage
import com.ogrin.app.ui.theme.SoraFontFamily
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import com.ogrin.app.ui.theme.parseHexColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ComposerStep { PICK, EDIT, PREVIEW }
private enum class ComposerPanel { CROP, TEXT, STICKERS }

@Composable
fun GrinComposerOverlay(
    userId: String,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit,
    onPublished: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by remember { mutableStateOf(ComposerStep.PICK) }
    var kind by remember { mutableStateOf("text") } // "text" | "image" | "video"
    var mediaUri by remember { mutableStateOf<Uri?>(null) }
    var text by remember { mutableStateOf("") }
    var bgHex by remember { mutableStateOf(AppConstants.GRIN_BG_COLORS.first()) }
    var textColorHex by remember { mutableStateOf(AppConstants.GRIN_TEXT_COLORS.first()) }
    var stickers by remember { mutableStateOf<List<String>>(emptyList()) }
    var aspect by remember { mutableStateOf("9:16") }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var panel by remember { mutableStateOf<ComposerPanel?>(null) }
    var busy by remember { mutableStateOf(false) }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                repository.validateExternalInputUri(userId, uri)
                    .onSuccess {
                        val mime = context.contentResolver.getType(uri).orEmpty()
                        kind = if (mime.startsWith("video/")) "video" else "image"
                        mediaUri = uri
                        zoom = 1f
                        panX = 0f
                        panY = 0f
                        step = ComposerStep.EDIT
                    }
                    .onFailure { err ->
                        onShowMessage(err.message ?: "Média non autorisé")
                    }
            }
        }
    }

    val fullTextBody = remember(text, stickers, kind) {
        val base = text.trim()
        if ((kind == "text" || kind == "video") && stickers.isNotEmpty()) {
            listOf(base, stickers.joinToString(" ")).filter { it.isNotBlank() }.joinToString("\n")
        } else {
            base
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    IconButton(onClick = {
                        when (step) {
                            ComposerStep.PICK -> onDismiss()
                            ComposerStep.EDIT -> step = ComposerStep.PICK
                            ComposerStep.PREVIEW -> step = ComposerStep.EDIT
                        }
                    }) {
                        Icon(
                            imageVector = if (step == ComposerStep.PICK) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour"
                        )
                    }
                    Text(
                        text = if (step == ComposerStep.PREVIEW) "Aperçu" else "Mon Grin",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    if (step == ComposerStep.EDIT) {
                        if (kind == "image") {
                            ToolToggleButton(
                                active = panel == ComposerPanel.CROP,
                                icon = Icons.Filled.Crop,
                                label = "Recadrer"
                            ) { panel = if (panel == ComposerPanel.CROP) null else ComposerPanel.CROP }
                        }
                        if (kind != "text") {
                            ToolToggleButton(
                                active = panel == ComposerPanel.TEXT,
                                icon = Icons.Filled.Title,
                                label = "Texte"
                            ) { panel = if (panel == ComposerPanel.TEXT) null else ComposerPanel.TEXT }
                        }
                        ToolToggleButton(
                            active = panel == ComposerPanel.STICKERS,
                            icon = Icons.Filled.EmojiEmotions,
                            label = "Emojis et autocollants"
                        ) { panel = if (panel == ComposerPanel.STICKERS) null else ComposerPanel.STICKERS }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // Main Workspace
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    when (step) {
                        ComposerStep.PICK -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.widthIn(max = 380.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(28.dp),
                                    color = MaterialTheme.colorScheme.secondary,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(0.75f)
                                        .clickable {
                                            mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                        }
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(Icons.Filled.Image, contentDescription = "Photo / Vidéo", modifier = Modifier.size(40.dp))
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text("Photo / Vidéo", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(28.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(0.75f)
                                        .clickable {
                                            kind = "text"
                                            step = ComposerStep.EDIT
                                        }
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(Icons.Filled.Title, contentDescription = "Texte", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(40.dp))
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text("Texte", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        ComposerStep.EDIT, ComposerStep.PREVIEW -> {
                            val ratio = when {
                                kind == "text" -> 9f / 16f
                                aspect == "9:16" -> 9f / 16f
                                aspect == "1:1" -> 1f
                                else -> 3f / 4f
                            }
                            val bgColor = if (kind == "text") parseHexColor(bgHex) else Color.Black
                            val fgColor = parseHexColor(textColorHex, Color.White)

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .aspectRatio(ratio, matchHeightConstraintsFirst = true)
                                    .onSizeChanged { previewSize = it }
                                    .clip(RoundedCornerShape(28.dp))
                                    .background(bgColor)
                                    .pointerInput(kind, step) {
                                        if (kind == "image" && step == ComposerStep.EDIT) {
                                            detectDragGestures { change, dragAmount ->
                                                change.consume()
                                                panX = (panX + dragAmount.x).coerceIn(-240f, 240f)
                                                panY = (panY + dragAmount.y).coerceIn(-240f, 240f)
                                            }
                                        }
                                    }
                            ) {
                                if (kind == "image" && mediaUri != null) {
                                    AuthorizedAsyncImage(
                                        ownerUserId = userId,
                                        model = mediaUri.toString(),
                                        repository = repository,
                                        contentDescription = "Aperçu photo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer(
                                                scaleX = zoom,
                                                scaleY = zoom,
                                                translationX = panX,
                                                translationY = panY
                                            )
                                    )
                                } else if (kind == "video" && mediaUri != null) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.fillMaxSize().background(Color(0xFF1A1A1A))
                                    ) {
                                        Icon(Icons.Filled.Videocam, contentDescription = "Vidéo sélectionnée", tint = Color.White, modifier = Modifier.size(56.dp))
                                    }
                                }

                                if (kind == "text") {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.fillMaxWidth().padding(24.dp)
                                    ) {
                                        if (step == ComposerStep.EDIT) {
                                            BasicTextField(
                                                value = text,
                                                onValueChange = { text = it.take(600) },
                                                textStyle = TextStyle(
                                                    fontFamily = SoraFontFamily,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 26.sp,
                                                    color = fgColor,
                                                    textAlign = TextAlign.Center
                                                ),
                                                cursorBrush = SolidColor(fgColor),
                                                decorationBox = { inner ->
                                                    if (text.isEmpty()) {
                                                        Text(
                                                            text = "Écris ton Grin…",
                                                            fontFamily = SoraFontFamily,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 26.sp,
                                                            color = fgColor.copy(alpha = 0.55f),
                                                            textAlign = TextAlign.Center,
                                                            modifier = Modifier.fillMaxWidth()
                                                        )
                                                    }
                                                    inner()
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        } else {
                                            Text(
                                                text = fullTextBody,
                                                fontFamily = SoraFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 26.sp,
                                                color = fgColor,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                        if (step == ComposerStep.EDIT && stickers.isNotEmpty()) {
                                            Spacer(modifier = Modifier.height(10.dp))
                                            Text(stickers.joinToString(" "), fontSize = 32.sp, textAlign = TextAlign.Center)
                                        }
                                    }
                                } else {
                                    if (stickers.isNotEmpty()) {
                                        Text(
                                            text = stickers.joinToString(" "),
                                            fontSize = 36.sp,
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .padding(top = 40.dp)
                                        )
                                    }
                                    if (text.isNotBlank()) {
                                        Text(
                                            text = text,
                                            fontFamily = SoraFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 22.sp,
                                            color = fgColor,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(horizontal = 20.dp, vertical = 32.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom Tool Controls
                if (step == ComposerStep.EDIT) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        if (panel == ComposerPanel.CROP) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                listOf("9:16", "1:1", "orig").forEach { a ->
                                    FilterChip(
                                        selected = aspect == a,
                                        onClick = { aspect = a; panX = 0f; panY = 0f },
                                        label = { Text(if (a == "orig") "Original" else a) },
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Zoom", style = MaterialTheme.typography.bodySmall)
                                Spacer(modifier = Modifier.width(12.dp))
                                Slider(value = zoom, onValueChange = { zoom = it }, valueRange = 1f..3f, modifier = Modifier.weight(1f))
                            }
                        }
                        if (panel == ComposerPanel.TEXT) {
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it.take(200) },
                                placeholder = { Text("Ajouter un texte…") },
                                singleLine = true,
                                colors = ogrinOutlinedTextFieldColors(),
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (panel == ComposerPanel.STICKERS) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                AppConstants.GRIN_STICKERS.take(8).forEach { st ->
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .clickable { if (stickers.size < 8) stickers = stickers + st },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(st, fontSize = 20.sp)
                                    }
                                }
                                if (stickers.isNotEmpty()) {
                                    TextButton(onClick = { stickers = emptyList() }) { Text("Effacer") }
                                }
                            }
                        }

                        if (kind == "text" || panel == ComposerPanel.TEXT) {
                            ColorSwatchRow("Couleur du texte", AppConstants.GRIN_TEXT_COLORS, textColorHex) {
                                textColorHex = it
                            }
                        }
                        if (kind == "text") {
                            ColorSwatchRow("Arrière-plan", AppConstants.GRIN_BG_COLORS, bgHex) {
                                bgHex = it
                            }
                        }

                        Button(
                            onClick = {
                                if (kind == "text" && text.isBlank() && stickers.isEmpty()) {
                                    onShowMessage("Écris quelque chose")
                                } else {
                                    panel = null
                                    step = ComposerStep.PREVIEW
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            Text("Aperçu", fontWeight = FontWeight.Bold)
                        }
                    }
                } else if (step == ComposerStep.PREVIEW) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    val res = when (kind) {
                                        "text" -> {
                                            repository.publishTextGrin(userId, fullTextBody, bgHex, textColorHex)
                                        }
                                        "image" -> {
                                            val uri = mediaUri
                                            if (uri == null) {
                                                Result.failure(IllegalStateException("Image introuvable"))
                                            } else {
                                                val rendered = withContext(Dispatchers.IO) {
                                                    MediaGrinRenderer.renderCroppedImageGrin(
                                                        context = context,
                                                        sourceUri = uri,
                                                        aspect = aspect,
                                                        zoom = zoom,
                                                        panX = panX,
                                                        panY = panY,
                                                        previewSize = previewSize,
                                                        stickers = stickers
                                                    )
                                                }
                                                rendered.fold(
                                                    onSuccess = { jpgBytes ->
                                                        repository.publishMediaGrin(
                                                            userId = userId,
                                                            kind = "image",
                                                            mediaBytes = jpgBytes,
                                                            sourceUri = null,
                                                            caption = fullTextBody,
                                                            textColorHex = textColorHex
                                                        )
                                                    },
                                                    onFailure = { Result.failure(it) }
                                                )
                                            }
                                        }
                                        else -> {
                                            repository.publishMediaGrin(
                                                userId = userId,
                                                kind = kind,
                                                mediaBytes = null,
                                                sourceUri = mediaUri,
                                                caption = fullTextBody,
                                                textColorHex = textColorHex
                                            )
                                        }
                                    }
                                    busy = false
                                    res.onSuccess {
                                        onShowMessage("Ton Grin du jour est en ligne")
                                        onPublished()
                                    }.onFailure {
                                        onShowMessage(it.message ?: "Publication impossible, réessaie")
                                    }
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            else Text("Publier mon Grin", fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Visible 24 h, puis supprimé automatiquement",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolToggleButton(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    colors: List<String>,
    selectedHex: String,
    onSelect: (String) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(110.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            colors.forEach { hex ->
                val selected = hex == selectedHex
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(parseHexColor(hex))
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
                )
            }
        }
    }
}
