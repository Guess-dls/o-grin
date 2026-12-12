package com.ogrin.app.ui.screens.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ogrin.app.R
import com.ogrin.app.data.model.*
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.*
import com.ogrin.app.ui.screens.grins.GrinBar
import com.ogrin.app.ui.theme.ogrinOutlinedTextFieldColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChatsScreen(
    userId: String,
    repository: OGrinRepository,
    prefs: UserPreferences,
    isOnline: Boolean,
    unreadTotal: Int,
    onOpenChat: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStorageSettings: () -> Unit,
    onOpenAllGrins: (Boolean) -> Unit,
    onOpenGrinGroup: (Int, List<GrinGroup>) -> Unit,
    onOpenGrinPrivacy: () -> Unit,
    onSelectTab: (BottomTab) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val summaries by repository.observeChatSummaries(userId).collectAsState(initial = emptyList())
    val myProfile by repository.observeProfile(userId).collectAsState(initial = null)
    val grinGroups by repository.observeGrinGroups(userId).collectAsState(initial = emptyList())

    var filter by rememberSaveable { mutableStateOf("") }
    var langOpen by remember { mutableStateOf(false) }
    var pickingNewChat by remember { mutableStateOf(false) }

    val hasArchived = summaries.any { it.archived }
    val shown = remember(summaries, filter) {
        val q = filter.trim().lowercase()
        summaries
            .filter { !it.archived }
            .filter { row ->
                q.isEmpty() ||
                    row.other?.displayName?.lowercase()?.contains(q) == true ||
                    row.other?.username?.lowercase()?.contains(q) == true
            }
    }
    val activeUnread = shown.sumOf { it.unreadCount }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            OGrinBottomNav(
                selectedTab = BottomTab.CHATS,
                unreadTotal = unreadTotal,
                onSelect = onSelectTab
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { pickingNewChat = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.testTag("new_chat_fab")
            ) {
                Icon(Icons.Filled.AddComment, contentDescription = "Nouvelle discussion")
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            if (!isOnline) {
                Surface(
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Filled.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Hors connexion — messages enregistrés localement",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondary
                        )
                    }
                }
            }

            // Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.logo_ogrin),
                        contentDescription = "O'Grin",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Discussions",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Vos conversations en un seul endroit",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { langOpen = !langOpen },
                        modifier = Modifier.testTag("chats_translate_button")
                    ) {
                        Box {
                            Icon(
                                Icons.Filled.Translate,
                                contentDescription = "Traduction automatique",
                                tint = if (prefs.translation) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (prefs.translation) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("chats_settings_button")
                    ) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = "Paramètres",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                AnimatedVisibility(visible = langOpen) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Traduction automatique", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text("Traduire vos conversations", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = prefs.translation,
                                    onCheckedChange = { on ->
                                        scope.launch {
                                            repository.updatePreferences(userId) { it.copy(translation = on) }
                                                .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                                        }
                                    }
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            LanguageDropdownRow(
                                label = "Ma langue (messages reçus)",
                                selectedCode = prefs.language,
                                onSelect = { code ->
                                    scope.launch {
                                        repository.updatePreferences(userId) { it.copy(language = code) }
                                            .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                                    }
                                }
                            )
                            LanguageDropdownRow(
                                label = "Langue de mes envois",
                                selectedCode = prefs.outgoingLanguage,
                                onSelect = { code ->
                                    scope.launch {
                                        repository.updatePreferences(userId) { it.copy(outgoingLanguage = code) }
                                            .onFailure { onShowMessage(it.message ?: "Enregistrement refusé") }
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                GrinBar(
                    myUserId = userId,
                    myProfile = myProfile,
                    groups = grinGroups,
                    repository = repository,
                    onOpenGroup = { idx -> onOpenGrinGroup(idx, grinGroups) },
                    onCompose = { onOpenAllGrins(true) },
                    onOpenAllGrins = { onOpenAllGrins(false) },
                    onOpenPrivacy = onOpenGrinPrivacy
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Rechercher une discussion...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filter.isNotEmpty()) {
                            IconButton(onClick = { filter = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    singleLine = true,
                    colors = ogrinOutlinedTextFieldColors(),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chats_search_input")
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (hasArchived) {
                    item(key = "archived_banner") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .clickable(onClick = onOpenStorageSettings)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Icon(Icons.Filled.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text("Discussions archivées", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                item(key = "section_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Text(
                                text = "MESSAGES",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${shown.size} conversation${if (shown.size > 1) "s" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                        if (activeUnread > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                shape = CircleShape
                            ) {
                                Text(
                                    text = "$activeUnread message${if (activeUnread > 1) "s" else ""} non lu${if (activeUnread > 1) "s" else ""}",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                if (summaries.isEmpty()) {
                    item(key = "empty_chats") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 24.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.ChatBubbleOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text("Aucune discussion", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Commencez une nouvelle conversation pour échanger avec vos contacts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            FilledIconButton(
                                onClick = { pickingNewChat = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Filled.AddComment, contentDescription = "Nouvelle discussion")
                            }
                        }
                    }
                } else if (shown.isEmpty()) {
                    item(key = "no_search_results") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp)
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Aucun résultat", fontWeight = FontWeight.Medium)
                            Text("Essayez un autre nom ou identifiant.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    items(shown, key = { it.conversationId }) { row ->
                        val hasUnread = row.unreadCount > 0
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (hasUnread) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else Color.Transparent,
                            border = if (hasUnread) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_row_${row.conversationId}")
                                .clickable { onOpenChat(row.conversationId) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                            ) {
                                Box {
                                    UserAvatar(
                                        name = row.other?.displayName ?: "?",
                                        url = row.other?.avatarUrl,
                                        size = 52.dp,
                                        ownerUserId = userId,
                                        repository = repository
                                    )
                                    if (hasUnread) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 2.dp, y = (-2).dp)
                                                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary)
                                                .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                                                .padding(horizontal = 5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = badgeLabel(row.unreadCount),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = row.other?.displayName ?: "Compte supprimé",
                                            fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = formatChatTimestamp(row.lastAt),
                                            fontSize = 11.sp,
                                            fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (hasUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = row.lastPreview ?: "Nouvelle discussion",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (hasUnread) FontWeight.Medium else FontWeight.Normal,
                                            color = if (hasUnread) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (row.pinned) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Épinglée",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.primary,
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
        }
    }

    if (pickingNewChat) {
        NewChatDialog(
            userId = userId,
            repository = repository,
            onDismiss = { pickingNewChat = false },
            onPickProfile = { profile ->
                scope.launch {
                    val res = repository.startDirectConversation(userId, profile.id)
                    res.onSuccess { convId ->
                        pickingNewChat = false
                        onOpenChat(convId)
                    }.onFailure {
                        onShowMessage("Impossible d'ouvrir la discussion")
                    }
                }
            }
        )
    }
}

@Composable
fun LanguageDropdownRow(
    label: String,
    selectedCode: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = SUPPORTED_LANGUAGES.firstOrNull { it.code == selectedCode }?.label ?: selectedCode

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(selectedLabel, fontSize = 13.sp)
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                SUPPORTED_LANGUAGES.forEach { lang ->
                    DropdownMenuItem(
                        text = { Text(lang.label) },
                        onClick = {
                            expanded = false
                            onSelect(lang.code)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NewChatDialog(
    userId: String,
    repository: OGrinRepository,
    onDismiss: () -> Unit,
    onPickProfile: (Profile) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        val term = query.trim()
        if (term.length < 2) {
            results = emptyList()
            searchError = null
            searching = false
            return@LaunchedEffect
        }
        searching = true
        searchError = null
        delay(250)
        repository.searchContacts(userId, term)
            .onSuccess {
                results = it
                searchError = null
            }
            .onFailure {
                results = emptyList()
                searchError = it.message ?: "Recherche impossible"
            }
        searching = false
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer")
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text("Nouvelle discussion", style = MaterialTheme.typography.titleMedium)
                        Text("Retrouvez un contact sur O'Grin", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.Group, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Rechercher par nom ou identifiant...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        colors = ogrinOutlinedTextFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_chat_search_input")
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Saisissez au moins 2 caractères.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (searching) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (searchError != null) {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(32.dp)
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Recherche impossible", fontWeight = FontWeight.Medium)
                                Text(searchError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (query.trim().length >= 2 && results.isEmpty()) {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(32.dp)
                            ) {
                                Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Aucun contact trouvé", fontWeight = FontWeight.Medium)
                                Text("Vérifiez le nom ou l'identifiant.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        items(results, key = { it.id }) { profile ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onPickProfile(profile) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                UserAvatar(
                                    name = profile.displayName,
                                    url = profile.avatarUrl,
                                    size = 48.dp,
                                    ownerUserId = userId,
                                    repository = repository
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(profile.displayName, fontWeight = FontWeight.SemiBold)
                                    Text("@${profile.username}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Démarrer", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
