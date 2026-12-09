package com.muvio.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object MuvioColors {
    val Canvas = Color(0xFF111318)
    val Rail = Color(0xFF14171F)
    val Panel = Color(0xFF191D26)
    val Elevated = Color(0xFF212633)
    val Line = Color(0x14FFFFFF)
    val LineStrong = Color(0x28FFFFFF)
    val Text = Color(0xFFF4F5F7)
    val Muted = Color(0xFFA5AAB6)
    val Subdued = Color(0xFF798090)
    val Accent = Color(0xFFFFBF86)
    val AccentSoft = Color(0x26FFBF86)
    val AccentInk = Color(0xFF26170C)
    val Coral = Color(0xFFE87D4B)
    val Ok = Color(0xFF8FD4A4)
    val OkSoft = Color(0x228FD4A4)
    val Danger = Color(0xFFFF9B8E)
    val DangerSoft = Color(0x22FF9B8E)
}

private val MuvioDarkScheme = darkColorScheme(
    primary = MuvioColors.Accent,
    onPrimary = MuvioColors.AccentInk,
    secondary = MuvioColors.Coral,
    background = MuvioColors.Canvas,
    onBackground = MuvioColors.Text,
    surface = MuvioColors.Panel,
    onSurface = MuvioColors.Text,
    surfaceVariant = MuvioColors.Elevated,
    onSurfaceVariant = MuvioColors.Muted,
    outline = MuvioColors.LineStrong,
    outlineVariant = MuvioColors.Line,
    error = MuvioColors.Danger,
)

@Composable
fun MuvioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MuvioDarkScheme,
        content = content,
    )
}
