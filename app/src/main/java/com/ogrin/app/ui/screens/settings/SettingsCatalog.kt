package com.ogrin.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.Normalizer

data class SettingsSectionMeta(
    val id: String,
    val label: String,
    val hint: String,
    val icon: ImageVector,
    val destructive: Boolean = false
)

val SETTINGS_SECTIONS = listOf(
    SettingsSectionMeta(
        id = "profile",
        label = "Mon profil",
        hint = "Photo, nom, identifiant, biographie",
        icon = Icons.Filled.Person
    ),
    SettingsSectionMeta(
        id = "account",
        label = "Compte",
        hint = "E-mail, mot de passe, suppression",
        icon = Icons.Filled.Key
    ),
    SettingsSectionMeta(
        id = "privacy",
        label = "Confidentialité et sécurité",
        hint = "Visibilité, blocages, éphémères, lecture",
        icon = Icons.Filled.Shield
    ),
    SettingsSectionMeta(
        id = "notifications",
        label = "Notifications",
        hint = "Sons, vibrations, ne pas déranger",
        icon = Icons.Filled.Notifications
    ),
    SettingsSectionMeta(
        id = "appearance",
        label = "Apparence",
        hint = "Thème clair sombre, couleurs, bulles, fonds",
        icon = Icons.Filled.Palette
    ),
    SettingsSectionMeta(
        id = "storage",
        label = "Discussions et stockage",
        hint = "Archives, sauvegarde, téléchargements, qualité",
        icon = Icons.Filled.Storage
    ),
    SettingsSectionMeta(
        id = "calls",
        label = "Appels",
        hint = "Audio, vidéo, micro, caméra",
        icon = Icons.Filled.Phone
    ),
    SettingsSectionMeta(
        id = "accessibility",
        label = "Accessibilité",
        hint = "Texte, contraste, animations",
        icon = Icons.Filled.AccessibilityNew
    ),
    SettingsSectionMeta(
        id = "advanced",
        label = "Fonctionnalités avancées",
        hint = "Traduction, réactions, sessions",
        icon = Icons.Filled.AutoAwesome
    ),
    SettingsSectionMeta(
        id = "help",
        label = "Aide et assistance",
        hint = "FAQ, support, conditions, confidentialité",
        icon = Icons.AutoMirrored.Filled.HelpOutline
    ),
    SettingsSectionMeta(
        id = "logout",
        label = "Déconnexion",
        hint = "Cet appareil ou tous les appareils",
        icon = Icons.AutoMirrored.Filled.Logout,
        destructive = true
    )
)

private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

private fun normalizeForSearch(input: String): String {
    val nfd = Normalizer.normalize(input, Normalizer.Form.NFD)
    return DIACRITICS_REGEX.replace(nfd, "").lowercase()
}

fun searchSettingsSections(query: String): List<SettingsSectionMeta> {
    val term = normalizeForSearch(query.trim())
    return if (term.isEmpty()) SETTINGS_SECTIONS
    else SETTINGS_SECTIONS.filter { normalizeForSearch("${it.label} ${it.hint}").contains(term) }
}

@Composable
fun SettingsSectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
fun SettingsItemRow(
    icon: ImageVector,
    label: String,
    hint: String? = null,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val iconTint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val iconBg = if (destructive) MaterialTheme.colorScheme.error.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            if (!hint.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun SettingsToggleRow(
    icon: ImageVector,
    label: String,
    hint: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    testTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsItemRow(
        icon = icon,
        label = label,
        hint = hint,
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
            )
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> SettingsChoiceRow(
    icon: ImageVector,
    label: String,
    value: T,
    options: List<Pair<T, String>>,
    onChange: (T) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 50.dp)
        ) {
            options.forEach { (optVal, optLabel) ->
                val selected = value == optVal
                FilterChip(
                    selected = selected,
                    onClick = { onChange(optVal) },
                    label = { Text(optLabel, fontSize = 13.sp) },
                    shape = CircleShape
                )
            }
        }
    }
}

@Composable
fun SettingsUnavailableRow(
    icon: ImageVector,
    label: String,
    reason: String
) {
    SettingsItemRow(
        icon = icon,
        label = label,
        hint = reason,
        trailing = {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = "Indisponible",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    )
}
