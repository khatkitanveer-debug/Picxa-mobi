package com.arwalabs.picxel

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Picxel design language: authentic Picsart Pro deep matte dark editor.
// #0D0D0F canvas, #18181B floating sheets, #1E1E22 raised pills,
// #27272A hairline borders, #E11D8F / #D946EF magenta-purple accents.
// ---------------------------------------------------------------------------

object PicxelColors {
    const val AccentHex = "#E11D8F"
    val Background = Color(0xFF0D0D0F)
    val Canvas = Color(0xFF0D0D0F)
    val Panel = Color(0xFF18181B)
    val PanelRaised = Color(0xFF1E1E22)
    val Divider = Color(0xFF27272A)
    val BorderStrong = Color(0xFF2E2E34)
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFFA1A1AA)
    val Accent = Color(0xFFE11D8F)       // Picsart magenta
    val AccentSoft = Color(0xFFD946EF)   // vivid orchid-purple
    val AiPurple = Color(0xFF9333EA)     // AI badge gradient partner
    val Danger = Color(0xFFEF4444)
    val Ok = Color(0xFF4ADE80)
    val MaskRed = Color(0x80E11D48)      // semi-transparent red object mask
}

private val PicxelScheme = darkColorScheme(
    primary = PicxelColors.Accent,
    onPrimary = Color.White,
    secondary = PicxelColors.AccentSoft,
    onSecondary = Color.Black,
    background = PicxelColors.Background,
    onBackground = PicxelColors.TextPrimary,
    surface = PicxelColors.Panel,
    onSurface = PicxelColors.TextPrimary,
    surfaceVariant = PicxelColors.PanelRaised,
    onSurfaceVariant = PicxelColors.TextSecondary,
    outline = PicxelColors.Divider,
    error = PicxelColors.Danger,
)

@Composable
fun PicxelTheme(content: @Composable () -> Unit) {
    // The editor is intentionally dark-only; light system theme is ignored
    // so screenshots and exports stay consistent (same as Picsart/Snapseed).
    isSystemInDarkTheme()
    MaterialTheme(colorScheme = PicxelScheme, content = content)
}
