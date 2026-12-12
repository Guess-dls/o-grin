package com.ogrin.app.ui.screens.grins

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ogrin.app.data.model.GrinPrivacySettings
import com.ogrin.app.data.model.Profile
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.ui.components.UserAvatar
import kotlinx.coroutines.launch

private val GRIN_PRIVACY_MODES = listOf(
    Triple("contacts", "Mes contacts", "Tous mes contacts voient mes Grins"),
    Triple("except", "Contacts sauf…", "Exclure certaines personnes"),
    Triple("only", "Partager uniquement avec…", "Seules les personnes choisies")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrinPrivacySheet(
    userId: String,
    repository: OGrinRepository,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifs by repository.grinNotifsFlow.collectAsState(initial = false)
    var mode by remember { mutableStateOf("contacts") }
    var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var contacts by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch { repository.setGrinNotifs(userId, true) }
        } else {
            onShowMessage("Notifications refusées")
        }
    }

    LaunchedEffect(userId) {
        val loaded = repository.getGrinPrivacy(userId)
        mode = loaded.mode
        selectedIds = loaded.userIds
        contacts = repository.loadContacts(userId)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Qui peut voir mes Grins", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Fermer")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GRIN_PRIVACY_MODES.forEach { (value, label, hint) ->
                    val selected = mode == value
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { mode = value }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(
                                        2.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(label, fontWeight = FontWeight.SemiBold)
                                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (mode != "contacts") {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "${if (mode == "except") "Masquer à" else "Partager avec"} (${selectedIds.size})",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (contacts.isEmpty()) {
                    Text("Aucun contact pour l'instant.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                        items(contacts, key = { it.id }) { contact ->
                            val checked = contact.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        selectedIds = if (checked) selectedIds - contact.id else selectedIds + contact.id
                                    }
                                    .padding(horizontal = 6.dp, vertical = 8.dp)
                            ) {
                                UserAvatar(
                                    name = contact.displayName,
                                    url = contact.avatarUrl,
                                    size = 36.dp,
                                    ownerUserId = userId,
                                    repository = repository
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(contact.displayName, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selectedIds = if (checked) selectedIds - contact.id else selectedIds + contact.id
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Filled.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("M'avertir des nouveaux Grins", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = notifs,
                        onCheckedChange = { enable ->
                            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!granted) {
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    return@Switch
                                }
                            }
                            scope.launch { repository.setGrinNotifs(userId, enable) }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    scope.launch {
                        saving = true
                        repository.saveGrinPrivacy(userId, GrinPrivacySettings(mode, selectedIds))
                            .onSuccess {
                                onShowMessage("Confidentialité mise à jour")
                                onDismiss()
                            }
                            .onFailure {
                                onShowMessage(it.message ?: "Enregistrement refusé")
                            }
                        saving = false
                    }
                },
                enabled = !saving,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Text("Enregistrer", fontWeight = FontWeight.Bold)
            }
        }
    }
}
