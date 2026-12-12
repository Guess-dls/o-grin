package com.ogrin.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.ogrin.app.data.model.UserPreferences

data class OGrinExtraColors(
    val bubbleOut: Color,
    val bubbleOutForeground: Color,
    val bubbleIn: Color,
    val bubbleInForeground: Color,
    val success: Color,
    val primaryGlow: Color
)

val LocalOGrinColors = staticCompositionLocalOf {
    OGrinExtraColors(
        bubbleOut = BrandOrange,
        bubbleOutForeground = Color.White,
        bubbleIn = Color.White,
        bubbleInForeground = BrandBlack,
        success = BrandSuccess,
        primaryGlow = BrandOrangeGlow
    )
}

@Composable
fun OGrinTheme(
    prefs: UserPreferences = UserPreferences(),
    content: @Composable () -> Unit
) {
    val darkTheme = when (prefs.theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }

    val (primaryColor, glowColor) = when (prefs.accent) {
        "rose" -> BrandRose to BrandRoseGlow
        "green" -> BrandGreen to BrandGreenGlow
        else -> BrandOrange to BrandOrangeGlow
    }

    val colorScheme: ColorScheme = if (darkTheme) {
        darkColorScheme(
            primary = primaryColor,
            onPrimary = Color.White,
            primaryContainer = primaryColor.copy(alpha = 0.18f),
            onPrimaryContainer = primaryColor,
            secondary = BrandDarkSurface,
            onSecondary = BrandIvory,
            background = BrandDarkBg,
            onBackground = BrandIvory,
            surface = BrandBlack,
            onSurface = BrandIvory,
            surfaceVariant = BrandDarkSurface,
            onSurfaceVariant = if (prefs.highContrast) BrandIvory else BrandLightGrey,
            outline = if (prefs.highContrast) BrandIvory else BrandBorderDark,
            error = BrandDestructive,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = primaryColor,
            onPrimary = Color.White,
            primaryContainer = primaryColor.copy(alpha = 0.14f),
            onPrimaryContainer = primaryColor,
            secondary = BrandBeige,
            onSecondary = BrandBlack,
            background = BrandIvory,
            onBackground = BrandBlack,
            surface = Color.White,
            onSurface = BrandBlack,
            surfaceVariant = BrandBeige,
            onSurfaceVariant = if (prefs.highContrast) BrandBlack else BrandGrey,
            outline = if (prefs.highContrast) BrandBlack else BrandBorderLight,
            error = BrandDestructive,
            onError = Color.White
        )
    }

    val extra = OGrinExtraColors(
        bubbleOut = primaryColor,
        bubbleOutForeground = Color.White,
        bubbleIn = if (darkTheme) BrandDarkSurface else Color.White,
        bubbleInForeground = if (darkTheme) BrandIvory else BrandBlack,
        success = BrandSuccess,
        primaryGlow = glowColor
    )

    val textOffset = when (prefs.textSize) {
        "small" -> -2f
        "large" -> 2f
        else -> 0f
    }
    val scale = ((prefs.fontSize + textOffset).coerceIn(12f, 26f)) / 16f

    CompositionLocalProvider(LocalOGrinColors provides extra) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ogrinTypography(scale),
            content = content
        )
    }
}

fun parseHexColor(hex: String, fallback: Color = BrandOrange): Color {
    return runCatching {
        val clean = hex.removePrefix("#")
        val value = clean.toLong(16)
        when (clean.length) {
            6 -> Color(0xFF000000L or value)
            8 -> Color(value)
            else -> fallback
        }
    }.getOrDefault(fallback)
}

@Composable
fun ogrinOutlinedTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
    errorTextColor = MaterialTheme.colorScheme.onSurface,
    focusedContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
    unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedPrefixColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedPrefixColor = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
fun ogrinLightCardTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = BrandBlack,
    unfocusedTextColor = BrandBlack,
    disabledTextColor = BrandBlack.copy(alpha = 0.55f),
    errorTextColor = BrandBlack,
    focusedContainerColor = Color(0xFFFFFCFA),
    unfocusedContainerColor = Color(0xFFFAF6F2),
    disabledContainerColor = Color(0xFFF3EFEA),
    cursorColor = BrandOrange,
    focusedBorderColor = BrandOrange,
    unfocusedBorderColor = Color(0xFFD5CCC3),
    focusedLabelColor = BrandOrange,
    unfocusedLabelColor = BrandGrey,
    focusedPlaceholderColor = BrandGrey,
    unfocusedPlaceholderColor = BrandGrey,
    focusedLeadingIconColor = BrandOrange,
    unfocusedLeadingIconColor = BrandGrey,
    focusedTrailingIconColor = BrandGrey,
    unfocusedTrailingIconColor = BrandGrey,
    focusedPrefixColor = BrandGrey,
    unfocusedPrefixColor = BrandGrey
)
