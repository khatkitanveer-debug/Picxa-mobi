package com.arwalabs.picxel

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Picxel design language: Picsart Pro deep matte dark editor with an Ice Blue
// accent. #121212 app background, #181818 canvas, #1C1C1E floating sheets,
// #242424 raised pills, #2C2C30 hairline borders, #38BDF8 / #7DD3FC ice blue
// active accents. Inactive icons/labels stay neutral white/gray — only the
// tapped element highlights.
// ---------------------------------------------------------------------------

object PicxelColors {
    const val AccentHex = "#7DD3FC"
    val Background = Color(0xFF121212)
    val Canvas = Color(0xFF181818)       // plain matte dark gray canvas
    val Panel = Color(0xFF1C1C1E)
    val PanelRaised = Color(0xFF242424)
    val Divider = Color(0xFF2C2C30)
    val BorderStrong = Color(0xFF34343A)
    val TextPrimary = Color(0xFFE4E4E7)
    val TextSecondary = Color(0xFFA1A1AA)
    val Accent = Color(0xFF38BDF8)       // Ice Blue — active elements only
    val AccentSoft = Color(0xFF7DD3FC)   // lighter ice blue for gradients
    val AiBlue = Color(0xFF0EA5E9)       // AI badge gradient partner
    val Danger = Color(0xFFEF4444)
    val Ok = Color(0xFF4ADE80)
    val MaskRed = Color(0x80E11D48)      // semi-transparent red object mask
}

private val PicxelScheme = darkColorScheme(
    primary = PicxelColors.Accent,
    onPrimary = Color(0xFF0B1220),
    secondary = PicxelColors.AccentSoft,
    onSecondary = Color(0xFF0B1220),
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
