package com.ogrin.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ogrin.app.R

val SoraFontFamily = FontFamily(
    Font(R.font.sora, FontWeight.Normal),
    Font(R.font.sora, FontWeight.SemiBold),
    Font(R.font.sora, FontWeight.Bold),
    Font(R.font.sora, FontWeight.ExtraBold)
)

val ManropeFontFamily = FontFamily(
    Font(R.font.manrope, FontWeight.Normal),
    Font(R.font.manrope, FontWeight.Medium),
    Font(R.font.manrope, FontWeight.SemiBold),
    Font(R.font.manrope, FontWeight.Bold)
)

fun ogrinTypography(scale: Float = 1f): Typography {
    fun s(base: Float) = (base * scale).sp
    return Typography(
        displayLarge = TextStyle(
            fontFamily = SoraFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = s(32f),
            lineHeight = s(40f)
        ),
        headlineMedium = TextStyle(
            fontFamily = SoraFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = s(24f),
            lineHeight = s(32f)
        ),
        titleLarge = TextStyle(
            fontFamily = SoraFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = s(20f),
            lineHeight = s(28f)
        ),
        titleMedium = TextStyle(
            fontFamily = SoraFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = s(16f),
            lineHeight = s(24f)
        ),
        bodyLarge = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = s(16f),
            lineHeight = s(23f)
        ),
        bodyMedium = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = s(14f),
            lineHeight = s(20f)
        ),
        bodySmall = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = s(12f),
            lineHeight = s(16f)
        ),
        labelLarge = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = s(14f),
            lineHeight = s(20f)
        ),
        labelMedium = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = s(12f),
            lineHeight = s(16f)
        ),
        labelSmall = TextStyle(
            fontFamily = ManropeFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = s(11f),
            lineHeight = s(14f)
        )
    )
}
