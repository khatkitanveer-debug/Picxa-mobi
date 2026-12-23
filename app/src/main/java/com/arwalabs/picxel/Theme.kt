package com.arwalabs.picxel

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Picxel design language: Picsart-inspired deep matte dark-gray editor.
// #121212 canvas, #1E1E1E sheets, #242424 raised panels, crisp white text,
// subtle magenta active indicators.
// ---------------------------------------------------------------------------

object PicxelColors {
    const val AccentHex = "#E5397E"
    val Background = Color(0xFF121212)
    val Canvas = Color(0xFF121212)
    val Panel = Color(0xFF1E1E1E)
    val PanelRaised = Color(0xFF242424)
    val Divider = Color(0xFF333333)
    val TextPrimary = Color(0xFFF2F2F2)
    val TextSecondary = Color(0xFF9E9E9E)
    val Accent = Color(0xFFE5397E)       // magenta
    val AccentSoft = Color(0xFFB388FF)   // purple highlight
    val Danger = Color(0xFFEF5350)
    val Ok = Color(0xFF66BB6A)
    val MaskRed = Color(0x80E5394B)      // semi-transparent red object mask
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
