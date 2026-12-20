package com.auxi.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.auxi.app.AuxiThemeMode
import com.auxi.app.R

@Immutable
data class AuxiColors(
    val surface: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outlineVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val error: Color,
    val isDark: Boolean
)

val DarkAuxiColors = AuxiColors(
    surface = Color(0xFF0E0E10),
    surfaceContainer = Color(0xFF1A1A1E),
    surfaceContainerHigh = Color(0xFF222227),
    surfaceContainerHighest = Color(0xFF2B2B31),
    onSurface = Color(0xFFF4F3EF),
    onSurfaceVariant = Color(0xFF9A9893),
    outlineVariant = Color(0xFF2A2A2E),
    primary = Color(0xFFB8252F),
    onPrimary = Color(0xFFFFFFFF),
    onPrimaryContainer = Color(0xFFFFDAD7),
    secondary = Color(0xFF2F5AF2),
    onSecondary = Color(0xFFFFFFFF),
    onSecondaryContainer = Color(0xFFDCE4FF),
    tertiary = Color(0xFF2E9E6E),
    error = Color(0xFFFF6B63),
    isDark = true
)

fun resolveAuxiColors(
    themeMode: AuxiThemeMode,
    customColor1: Color = DarkAuxiColors.primary,
    customColor2: Color = DarkAuxiColors.secondary
): AuxiColors {
    return when (themeMode) {
        AuxiThemeMode.DEFAULT -> DarkAuxiColors
        AuxiThemeMode.CUSTOM -> {
            DarkAuxiColors.copy(
                primary = customColor1,
                onPrimary = Color.White,
                onPrimaryContainer = lerp(customColor1, Color.White, 0.72f),
                secondary = customColor2,
                onSecondary = Color.White,
                onSecondaryContainer = lerp(customColor2, Color.White, 0.72f)
            )
        }
    }
}

val LocalAuxiColors = staticCompositionLocalOf { DarkAuxiColors }

// Fixed application colors keep the default appearance consistent across devices.
private val DefaultAuxiScheme = darkColorScheme(
    primary = Color(0xFFB8C5D8), onPrimary = Color(0xFF253144),
    primaryContainer = Color(0xFF354255), onPrimaryContainer = Color(0xFFD9E4F7),
    secondary = Color(0xFFADB9CB), onSecondary = Color(0xFF273344),
    secondaryContainer = Color(0xFF344052), onSecondaryContainer = Color(0xFFD7E3F4),
    surface = Color(0xFF111316), surfaceContainer = Color(0xFF1C1F23),
    surfaceContainerHigh = Color(0xFF262A2F), surfaceContainerHighest = Color(0xFF30353B),
    onSurface = Color(0xFFE3E5E9), onSurfaceVariant = Color(0xFFB9BEC7),
    outlineVariant = Color(0xFF373C43)
)

@Composable
fun auxiMaterialScheme(mode: AuxiThemeMode, accent: Color, secondary: Color): ColorScheme {
    fun foreground(color: Color) = if (color.luminance() > .42f) Color.Black else Color.White
    return if (mode == AuxiThemeMode.CUSTOM) DefaultAuxiScheme.copy(
        primary = accent, onPrimary = foreground(accent),
        secondary = secondary, onSecondary = foreground(secondary),
        onSecondaryContainer = lerp(secondary, Color.White, .72f)
    ) else DefaultAuxiScheme
}

fun ColorScheme.toAuxiColors(dark: Boolean) = AuxiColors(
    surface, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest,
    onSurface, onSurfaceVariant, outlineVariant, primary, onPrimary, onPrimaryContainer,
    secondary, onSecondary, onSecondaryContainer, tertiary, error, dark
)

object AuxiTypography {
    val Display = FontFamily(
        Font(R.font.space_grotesk_regular, FontWeight.Normal),
        Font(R.font.space_grotesk_medium, FontWeight.Medium)
    )
    val Mono = FontFamily(
        Font(R.font.space_mono_regular, FontWeight.Normal),
        Font(R.font.space_mono_bold, FontWeight.Bold)
    )
}

@Composable
fun auxiColors(): AuxiColors = LocalAuxiColors.current
