package com.turbodownloader.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.turbodownloader.app.data.ThemeMode

object TurboColors {
    val Blue = Color(0xFF3D7BFF)
    val BlueBright = Color(0xFF5B9CFF)
    val Cyan = Color(0xFF00C2FF)
    val Navy = Color(0xFF0B1A3A)
    val Ink = Color(0xFF05070D)
    val Surface = Color(0xFF0C1322)
    val SurfaceHigh = Color(0xFF131D33)
    val Outline = Color(0xFF26324D)
    val Success = Color(0xFF2ECC71)
    val Warning = Color(0xFFFFB020)
    val Error = Color(0xFFFF5A6A)

    val brandGradient = Brush.linearGradient(listOf(Blue, Cyan))
    val headerGradient = Brush.verticalGradient(listOf(Navy, Ink))
}

private val DarkScheme = darkColorScheme(
    primary = TurboColors.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF13306B),
    onPrimaryContainer = Color(0xFFD9E4FF),
    secondary = TurboColors.Cyan,
    onSecondary = Color(0xFF00202B),
    secondaryContainer = Color(0xFF0E2A3D),
    onSecondaryContainer = Color(0xFFBDEBFF),
    background = TurboColors.Ink,
    onBackground = Color(0xFFE6EAF2),
    surface = TurboColors.Surface,
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = TurboColors.SurfaceHigh,
    onSurfaceVariant = Color(0xFFA9B4CC),
    surfaceContainer = TurboColors.Surface,
    surfaceContainerHigh = TurboColors.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF1A2640),
    surfaceContainerLow = Color(0xFF090F1C),
    outline = TurboColors.Outline,
    outlineVariant = Color(0xFF1C2740),
    error = TurboColors.Error,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1F5FE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF001A4D),
    secondary = Color(0xFF0089B8),
    background = Color(0xFFF4F7FC),
    onBackground = Color(0xFF0B1220),
    surface = Color.White,
    onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE6ECF7),
    onSurfaceVariant = Color(0xFF46536B),
    outline = Color(0xFFB7C2D6),
    error = Color(0xFFD32F45),
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
)

@Composable
fun TurboTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = AppTypography,
        content = content,
    )
}
