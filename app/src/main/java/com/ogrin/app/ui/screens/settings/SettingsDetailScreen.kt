package com.ogrin.app.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.data.repository.OGrinRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDetailScreen(
    sectionId: String,
    userId: String,
    prefs: UserPreferences,
    repository: OGrinRepository,
    onBack: () -> Unit,
    onOpenSection: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    onSignedOut: () -> Unit
) {
    BackHandler { onBack() }

    val section = SETTINGS_SECTIONS.firstOrNull { it.id == sectionId }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = section?.label ?: "Réglage",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_detail_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            when (sectionId) {
                "profile" -> ProfileSettingsContent(userId, repository, onShowMessage)
                "account" -> AccountSettingsContent(repository, onShowMessage, onSignedOut)
                "privacy" -> PrivacySettingsContent(userId, prefs, repository, onOpenSection, onShowMessage)
                "notifications" -> NotificationsSettingsContent(userId, prefs, repository, onOpenSection, onShowMessage)
                "appearance" -> AppearanceSettingsContent(userId, prefs, repository, onShowMessage)
                "storage" -> StorageSettingsContent(userId, prefs, repository, onOpenChat, onShowMessage)
                "calls" -> CallsSettingsContent(onShowMessage)
                "accessibility" -> AccessibilitySettingsContent(userId, prefs, repository, onShowMessage)
                "advanced" -> AdvancedSettingsContent(userId, prefs, repository, onShowMessage)
                "help" -> HelpSettingsContent(userId, repository, onShowMessage)
                "logout" -> LogoutSettingsContent(repository, onShowMessage, onSignedOut)
                else -> {
                    Text(
                        text = "Section introuvable.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
        }
    }
}
