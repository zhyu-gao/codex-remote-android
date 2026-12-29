package com.codex.remote.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val LocalDarkTheme = staticCompositionLocalOf { false }
val LocalChatFontScale = staticCompositionLocalOf { 1.0f }
val LocalAccentColor = staticCompositionLocalOf { "blue" }

val BgLight: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF0B1220) else Color(0xFFF4F6FB)
val CardWhite: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF131D31) else Color(0xFFFFFFFF)
val PrimaryBlue: Color
    @Composable get() {
        val dark = LocalDarkTheme.current
        return when (LocalAccentColor.current) {
            "indigo" -> if (dark) Color(0xFFA5B4FC) else Color(0xFF4F46E5)
            "emerald" -> if (dark) Color(0xFF34D399) else Color(0xFF059669)
            else -> if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
        }
    }
val TextMain: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFEBF1FA) else Color(0xFF142038)
val TextMuted: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF94A3B8) else Color(0xFF64748B)
val BorderLight: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF24334D) else Color(0xFFE4EBF4)
val BubbleUser: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF1D3557) else Color(0xFFE8F2FF)
val BubbleUserText: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFE0EDFF) else Color(0xFF1E3A8A)
val SuccessGreen: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFF4ADE80) else Color(0xFF16A34A)
val DangerRed: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFF87171) else Color(0xFFDC2626)
val WarnAmber: Color
    @Composable get() = if (LocalDarkTheme.current) Color(0xFFFBBF24) else Color(0xFFD97706)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0EDFF),
    onPrimaryContainer = Color(0xFF1E3A8A),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF16233B),
    surface = Color.White,
    onSurface = Color(0xFF16233B),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF16233B),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE6ECF5),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    surfaceTint = Color.Transparent,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1220),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE8EEF9),
    surface = Color(0xFF151F33),
    onSurface = Color(0xFFE8EEF9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF26354E),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF451A1A),
    surfaceTint = Color.Transparent,
)

@Composable
fun CodexTheme(
    dark: Boolean = false,
    chatFontScale: Float = 1.0f,
    accent: String = "blue",
    content: @Composable () -> Unit,
) {
    val lightPrimary = when (accent) {
        "indigo" -> Color(0xFF4F46E5)
        "emerald" -> Color(0xFF059669)
        else -> Color(0xFF2563EB)
    }
    val lightContainer = when (accent) {
        "indigo" -> Color(0xFFE0E7FF)
        "emerald" -> Color(0xFFD1FAE5)
        else -> Color(0xFFE0EDFF)
    }
    val darkPrimary = when (accent) {
        "indigo" -> Color(0xFFA5B4FC)
        "emerald" -> Color(0xFF34D399)
        else -> Color(0xFF60A5FA)
    }
    val darkContainer = when (accent) {
        "indigo" -> Color(0xFF2A2B5F)
        "emerald" -> Color(0xFF113B2E)
        else -> Color(0xFF1E3A5F)
    }
    val scheme = if (dark) {
        DarkColors.copy(primary = darkPrimary, primaryContainer = darkContainer)
    } else {
        LightColors.copy(primary = lightPrimary, primaryContainer = lightContainer)
    }
    CompositionLocalProvider(
        LocalDarkTheme provides dark,
        LocalChatFontScale provides chatFontScale,
        LocalAccentColor provides accent,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
