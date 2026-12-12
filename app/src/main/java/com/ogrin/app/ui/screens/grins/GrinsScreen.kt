package com.ogrin.app.ui.screens.grins

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ogrin.app.data.model.GrinGroup
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.*
import com.ogrin.app.ui.theme.SoraFontFamily
import com.ogrin.app.ui.theme.parseHexColor

@Composable
fun GrinsScreen(
    userId: String,
    initialOpenComposer: Boolean,
    repository: OGrinRepository,
    isOnline: Boolean,
    unreadTotal: Int,
    onSelectTab: (BottomTab) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val groups by repository.observeGrinGroups(userId).collectAsState(initial = emptyList())
    val myProfile by repository.observeProfile(userId).collectAsState(initial = null)

    var openViewerIndex by remember { mutableStateOf<Int?>(null) }
    var composing by remember(initialOpenComposer) { mutableStateOf(initialOpenComposer) }
    var privacyOpen by remember { mutableStateOf(false) }

    val mineIdx = groups.indexOfFirst { it.author.id == userId }
    val others = groups.mapIndexedNotNull { idx, g -> if (g.author.id != userId) idx to g else null }
    val fresh = others.filter { (_, g) -> g.unseen }
    val seen = others.filter { (_, g) -> !g.unseen }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            OGrinBottomNav(
                selectedTab = BottomTab.GRINS,
                unreadTotal = unreadTotal,
                onSelect = onSelectTab
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Text("Grin du jour", style = MaterialTheme.typography.headlineMedium)
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(Icons.Filled.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(
                        onClick = { privacyOpen = true },
                        modifier = Modifier.testTag("grins_privacy_button")
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Confidentialité des Grins")
                    }
                }
            }

            item(key = "my_grin_card") {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_grin_card")
                        .clickable {
                            if (mineIdx >= 0) openViewerIndex = mineIdx else composing = true
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Box(modifier = Modifier.size(64.dp)) {
                            GrinRing(
                                active = mineIdx >= 0,
                                seen = false,
                                modifier = Modifier.align(Alignment.Center)
                            ) {
                                UserAvatar(
                                    name = myProfile?.displayName ?: "Moi",
                                    url = myProfile?.avatarUrl,
                                    size = 54.dp,
                                    ownerUserId = userId,
                                    repository = repository
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .clickable { composing = true }
                                    .testTag("my_grin_add_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Publier un Grin", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Mon Grin", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            val sub = if (mineIdx >= 0) {
                                val g = groups[mineIdx]
                                val last = g.grins.last()
                                "${g.grins.size} publication${if (g.grins.size > 1) "s" else ""} · ${formatTimeAgo(last.createdAt)}"
                            } else {
                                "Partager un moment"
                            }
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (others.isEmpty()) {
                item(key = "empty_others") {
                    Text(
                        text = "Aucun Grin de vos contacts pour le moment.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp)
                    )
                }
            }

            if (fresh.isNotEmpty()) {
                item(key = "fresh_section") {
                    GrinGridSection(title = "Nouveaux", userId = userId, repository = repository, items = fresh, onOpen = { openViewerIndex = it })
                }
            }

            if (seen.isNotEmpty()) {
                item(key = "seen_section") {
                    GrinGridSection(title = "Déjà vus", userId = userId, repository = repository, items = seen, onOpen = { openViewerIndex = it })
                }
            }
        }
        }
    }

    if (openViewerIndex != null && groups.getOrNull(openViewerIndex!!) != null) {
        GrinViewerOverlay(
            userId = userId,
            groups = groups,
            startIndex = openViewerIndex!!,
            repository = repository,
            isOnline = isOnline,
            onShowMessage = onShowMessage,
            onDismiss = { openViewerIndex = null }
        )
    }

    if (composing) {
        GrinComposerOverlay(
            userId = userId,
            repository = repository,
            onShowMessage = onShowMessage,
            onPublished = { composing = false },
            onDismiss = { composing = false }
        )
    }

    if (privacyOpen) {
        GrinPrivacySheet(
            userId = userId,
            repository = repository,
            onShowMessage = onShowMessage,
            onDismiss = { privacyOpen = false }
        )
    }
}

@Composable
private fun GrinGridSection(
    title: String,
    userId: String,
    repository: OGrinRepository,
    items: List<Pair<Int, GrinGroup>>,
    onOpen: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val rows = items.chunked(2)
        rows.forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                pair.forEach { (idx, group) ->
                    GrinGridCard(
                        userId = userId,
                        repository = repository,
                        group = group,
                        modifier = Modifier.weight(1f)
                    ) { onOpen(idx) }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GrinGridCard(
    userId: String,
    repository: OGrinRepository,
    group: GrinGroup,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val last = group.grins.last()
    Box(
        modifier = modifier
            .aspectRatio(0.75f)
            .clip(RoundedCornerShape(24.dp))
            .background(
                if (last.kind == "text") parseHexColor(last.bg) else MaterialTheme.colorScheme.secondary
            )
            .clickable(onClick = onClick)
    ) {
        if (last.kind == "image" && last.mediaPath != null) {
            AuthorizedAsyncImage(
                ownerUserId = userId,
                model = last.mediaPath,
                repository = repository,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                bucket = "grins",
                modifier = Modifier.fillMaxSize()
            )
        } else if (last.kind == "text") {
            Text(
                text = last.body,
                fontFamily = SoraFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = parseHexColor(last.textColor, Color.White),
                textAlign = TextAlign.Center,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(14.dp)
            )
        } else if (last.kind == "video") {
            Icon(Icons.Filled.Videocam, contentDescription = null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(36.dp))
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))))
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 28.dp)
        ) {
            Column {
                Text(group.author.displayName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = formatTimeAgo(last.createdAt) + if (group.grins.size > 1) " · ${group.grins.size}" else ""
                Text(meta, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
            }
        }

        Box(modifier = Modifier.align(Alignment.TopStart).padding(10.dp)) {
            GrinRing(active = true, seen = !group.unseen) {
                UserAvatar(
                    name = group.author.displayName,
                    url = group.author.avatarUrl,
                    size = 32.dp,
                    ownerUserId = userId,
                    repository = repository
                )
            }
        }
    }
}
