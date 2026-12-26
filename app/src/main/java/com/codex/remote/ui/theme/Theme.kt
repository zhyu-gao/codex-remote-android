package com.codex.remote.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgLight = Color(0xFFF4F6FA)
val CardWhite = Color(0xFFFFFFFF)
val PrimaryBlue = Color(0xFF2563EB)
val TextMain = Color(0xFF1E293B)
val TextMuted = Color(0xFF64748B)
val BorderLight = Color(0xFFE2E8F0)
val BubbleUser = Color(0xFFDBEAFE)
val BubbleUserText = Color(0xFF1E3A8A)
val SuccessGreen = Color(0xFF16A34A)
val DangerRed = Color(0xFFDC2626)
val WarnAmber = Color(0xFFD97706)

private val LightColors = lightColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0EDFF),
    onPrimaryContainer = Color(0xFF1E3A8A),
    background = BgLight,
    onBackground = TextMain,
    surface = CardWhite,
    onSurface = TextMain,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = TextMain,
    outline = Color(0xFFCBD5E1),
    outlineVariant = BorderLight,
    error = DangerRed,
    errorContainer = Color(0xFFFEE2E2),
)

@Composable
fun CodexTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, content = content)
}
