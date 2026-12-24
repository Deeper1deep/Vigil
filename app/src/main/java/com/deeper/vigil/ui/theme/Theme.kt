package com.deeper.vigil.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The app palette. Every screen takes its colours from here. */
object VigilColors {
    val Bg = Color(0xFF0B1018)
    val Surface1 = Color(0xFF131C29)
    val Surface2 = Color(0xFF18222F)
    val Surface3 = Color(0xFF1F2A3A)
    val Line = Color(0x1AFFFFFF)
    val Text = Color(0xFFE9F0FA)
    val TextSecondary = Color(0xFF93A1B5)
    val TextTertiary = Color(0xFF63718A)
    val Primary = Color(0xFF4D8DFF)
    val Accent = Color(0xFF73D9E8)
    val Ok = Color(0xFF4DD191)
    val Warn = Color(0xFFFFB44D)
    val Bad = Color(0xFFFF6B7A)
}

private val VigilScheme = darkColorScheme(
    primary = VigilColors.Primary,
    onPrimary = Color.White,
    secondary = VigilColors.Accent,
    onSecondary = Color(0xFF06121A),
    background = VigilColors.Bg,
    onBackground = VigilColors.Text,
    surface = VigilColors.Surface1,
    onSurface = VigilColors.Text,
    surfaceVariant = VigilColors.Surface2,
    onSurfaceVariant = VigilColors.TextSecondary,
    error = VigilColors.Bad,
    onError = Color.White,
    outline = Color(0xFF2A3648),
)

private val VigilType = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 36.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, lineHeight = 16.sp),
)

@Composable
fun VigilTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VigilScheme, typography = VigilType, content = content)
}
