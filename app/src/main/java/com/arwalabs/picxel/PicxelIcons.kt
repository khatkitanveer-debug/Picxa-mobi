package com.arwalabs.picxel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Crisp 1.75dp-stroke Lucide / Phosphor-style vector icons matching the sleek
 * Picsart Pro dark interface across top bar, bottom bar, 4-column Tools popover,
 * and Effects controls.
 */
object PicxelIcons {

    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 1.75f,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }.build()

    // ------------------------------------------------------------- Top bar

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(18f, 6f); lineTo(6f, 18f)
            moveTo(6f, 6f); lineTo(18f, 18f)
        }
    }

    val Back: ImageVector by lazy {
        strokeIcon("Back") {
            moveTo(15f, 18f); lineTo(9f, 12f); lineTo(15f, 6f)
        }
    }

    val ArrowNext: ImageVector by lazy {
        strokeIcon("ArrowNext") {
            moveTo(5f, 12f); lineTo(19f, 12f)
            moveTo(13f, 6f); lineTo(19f, 12f); lineTo(13f, 18f)
        }
    }

    val Undo: ImageVector by lazy {
        strokeIcon("Undo") {
            moveTo(9f, 14f); lineTo(4f, 9f); lineTo(9f, 4f)
            moveTo(4f, 9f); lineTo(15f, 9f)
            arcTo(5f, 5f, 0f, false, true, 15f, 19f)
            lineTo(12f, 19f)
        }
    }

    val Redo: ImageVector by lazy {
        strokeIcon("Redo") {
            moveTo(15f, 14f); lineTo(20f, 9f); lineTo(15f, 4f)
            moveTo(20f, 9f); lineTo(9f, 9f)
            arcTo(5f, 5f, 0f, false, false, 9f, 19f)
            lineTo(12f, 19f)
        }
    }

    val Download: ImageVector by lazy {
        strokeIcon("Download") {
            moveTo(12f, 4f); lineTo(12f, 15f)
            moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
            moveTo(5f, 19f); lineTo(19f, 19f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f)
        }
    }

    // --------------------------------------------------------- Bottom bar (7)

    val Tools: ImageVector by lazy {
        strokeIcon("Tools") {
            // Clean crop-like corner tool icon matching Picsart bottom bar
            moveTo(7f, 3f); lineTo(7f, 16f)
            curveTo(7f, 16.6f, 7.4f, 17f, 8f, 17f)
            lineTo(21f, 17f)
            moveTo(3f, 7f); lineTo(16f, 7f)
            curveTo(16.6f, 7f, 17f, 7.4f, 17f, 8f)
            lineTo(17f, 21f)
        }
    }

    /** Crisp italic "fx" stroke vector matching Picsart's Effects icon. */
    val Fx: ImageVector by lazy {
        strokeIcon("Fx", strokeWidth = 1.75f) {
            // italic 'f'
            moveTo(11.8f, 6.2f)
            curveTo(10.8f, 5.5f, 9.2f, 5.8f, 8.7f, 7.4f)
            lineTo(6.3f, 17.6f)
            curveTo(6.0f, 18.8f, 5.1f, 19.3f, 4.2f, 19.0f)
            moveTo(5.6f, 11.2f); lineTo(10.5f, 11.2f)
            // italic 'x'
            moveTo(12.2f, 11.4f); lineTo(17.8f, 17.6f)
            moveTo(18.2f, 11.4f); lineTo(11.8f, 17.6f)
        }
    }

    val Retouch: ImageVector by lazy {
        strokeIcon("Retouch") {
            // Clean portrait face with sparkle dots
            moveTo(12f, 20f)
            arcTo(7f, 7f, 0f, true, false, 12f, 6f)
            arcTo(7f, 7f, 0f, true, false, 12f, 20f)
            close()
            moveTo(6.5f, 11f); lineTo(5f, 11f)
            moveTo(19f, 11f); lineTo(17.5f, 11f)
            moveTo(14.5f, 4.5f); lineTo(15.2f, 6f); lineTo(16.7f, 6.7f)
            lineTo(15.2f, 7.4f); lineTo(14.5f, 8.9f)
            lineTo(13.8f, 7.4f); lineTo(12.3f, 6.7f); lineTo(13.8f, 6f)
            close()
        }
    }

    val RemoveBg: ImageVector by lazy {
        strokeIcon("RemoveBg") {
            // Rounded square with checkerboard split
            moveTo(5f, 4f); lineTo(19f, 4f)
            curveTo(19.6f, 4f, 20f, 4.4f, 20f, 5f)
            lineTo(20f, 19f)
            curveTo(20f, 19.6f, 19.6f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            curveTo(4.4f, 20f, 4f, 19.6f, 4f, 19f)
            lineTo(4f, 5f)
            curveTo(4f, 4.4f, 4.4f, 4f, 5f, 4f)
            close()
            moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(12f, 4f); lineTo(12f, 20f)
            moveTo(4f, 8f); lineTo(12f, 8f)
            moveTo(12f, 16f); lineTo(20f, 16f)
        }
    }

    val Sticker: ImageVector by lazy {
        strokeIcon("Sticker") {
            moveTo(14.5f, 20f); lineTo(6f, 20f)
            curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f)
            lineTo(4f, 6f)
            curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f)
            lineTo(18f, 4f)
            curveTo(19.1f, 4f, 20f, 4.9f, 20f, 6f)
            lineTo(20f, 14.5f)
            lineTo(14.5f, 20f)
            close()
            moveTo(14.5f, 20f); lineTo(14.5f, 15.5f)
            curveTo(14.5f, 14.9f, 14.9f, 14.5f, 15.5f, 14.5f)
            lineTo(20f, 14.5f)
            moveTo(9f, 10f); lineTo(9.05f, 10f)
            moveTo(14.5f, 10f); lineTo(14.55f, 10f)
        }
    }

    val Cutout: ImageVector by lazy {
        strokeIcon("Cutout") {
            // Scissors
            moveTo(6f, 8.5f); arcTo(2.5f, 2.5f, 0f, true, false, 6f, 3.5f); arcTo(2.5f, 2.5f, 0f, true, false, 6f, 8.5f)
            close()
            moveTo(6f, 20.5f); arcTo(2.5f, 2.5f, 0f, true, false, 6f, 15.5f); arcTo(2.5f, 2.5f, 0f, true, false, 6f, 20.5f)
            close()
            moveTo(8f, 7.6f); lineTo(19f, 18f)
            moveTo(8f, 16.4f); lineTo(19f, 6f)
        }
    }

    val Text: ImageVector by lazy {
        strokeIcon("Text") {
            moveTo(5f, 4f); lineTo(19f, 4f)
            curveTo(19.6f, 4f, 20f, 4.4f, 20f, 5f)
            lineTo(20f, 19f)
            curveTo(20f, 19.6f, 19.6f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            curveTo(4.4f, 20f, 4f, 19.6f, 4f, 19f)
            lineTo(4f, 5f)
            curveTo(4f, 4.4f, 4.4f, 4f, 5f, 4f)
            close()
            moveTo(8.5f, 8.5f); lineTo(15.5f, 8.5f)
            moveTo(12f, 8.5f); lineTo(12f, 16f)
        }
    }

    // --------------------------------------------------------- Tools Grid (18)

    val Crop: ImageVector by lazy { Tools }

    val FreeCrop: ImageVector by lazy {
        strokeIcon("FreeCrop") {
            moveTo(7f, 6f)
            curveTo(10f, 3f, 14f, 5f, 13f, 8f)
            curveTo(12f, 10.5f, 17.5f, 10f, 18.5f, 13.5f)
            curveTo(19.5f, 17f, 15.5f, 20f, 11.5f, 19f)
            curveTo(8f, 18f, 9f, 14.5f, 6.5f, 13f)
            curveTo(4f, 11.5f, 4.5f, 8.5f, 7f, 6f)
            close()
        }
    }

    val ShapeCrop: ImageVector by lazy {
        strokeIcon("ShapeCrop") {
            moveTo(12f, 4.5f)
            lineTo(20f, 18.5f)
            lineTo(4f, 18.5f)
            close()
        }
    }

    val Dispersion: ImageVector by lazy {
        strokeIcon("Dispersion") {
            moveTo(4f, 5f); lineTo(9.5f, 5f); lineTo(6.75f, 10f); close()
            moveTo(13f, 5f); lineTo(18.5f, 5f); lineTo(15.75f, 10f); close()
            moveTo(8.5f, 13.5f); lineTo(14f, 13.5f); lineTo(11.25f, 18.5f); close()
            moveTo(17.5f, 14f); lineTo(20f, 14f); lineTo(18.75f, 16.5f); close()
        }
    }

    val Clone: ImageVector by lazy {
        strokeIcon("Clone") {
            moveTo(9f, 14f); arcTo(5f, 5f, 0f, true, false, 9f, 4f); arcTo(5f, 5f, 0f, true, false, 9f, 14f)
            close()
            moveTo(15f, 20f); arcTo(5f, 5f, 0f, true, false, 15f, 10f); arcTo(5f, 5f, 0f, true, false, 15f, 20f)
            close()
        }
    }

    val AiReplace: ImageVector by lazy {
        strokeIcon("AiReplace") {
            moveTo(4f, 9f); lineTo(4f, 6f); curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f); lineTo(16f, 4f)
            moveTo(13f, 2f); lineTo(16f, 4f); lineTo(13f, 6f)
            moveTo(20f, 15f); lineTo(20f, 18f); curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f); lineTo(8f, 20f)
            moveTo(11f, 18f); lineTo(8f, 20f); lineTo(11f, 22f)
            moveTo(12f, 8.5f); lineTo(12.9f, 11.1f); lineTo(15.5f, 12f)
            lineTo(12.9f, 12.9f); lineTo(12f, 15.5f)
            lineTo(11.1f, 12.9f); lineTo(8.5f, 12f); lineTo(11.1f, 11.1f)
            close()
        }
    }

    val Stretch: ImageVector by lazy {
        strokeIcon("Stretch") {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
            moveTo(4f, 10f); curveTo(9f, 8f, 15f, 12f, 20f, 10f)
            moveTo(4f, 14.5f); curveTo(9f, 12.5f, 15f, 16.5f, 20f, 14.5f)
            moveTo(9.5f, 5f); curveTo(8.5f, 10f, 10.5f, 14f, 9.5f, 19f)
            moveTo(14.5f, 5f); curveTo(13.5f, 10f, 15.5f, 14f, 14.5f, 19f)
        }
    }

    val Motion: ImageVector by lazy {
        strokeIcon("Motion") {
            moveTo(15.5f, 17f); arcTo(4.5f, 4.5f, 0f, true, false, 15.5f, 8f); arcTo(4.5f, 4.5f, 0f, true, false, 15.5f, 17f)
            close()
            moveTo(12f, 16f); curveTo(8f, 16f, 6.5f, 12.5f, 7f, 9.5f)
            curveTo(7.4f, 7.5f, 9.2f, 6f, 11.5f, 6f)
            moveTo(8f, 14.5f); curveTo(5f, 14f, 3.5f, 11f, 4f, 8f)
        }
    }

    val Selection: ImageVector by lazy {
        strokeIcon("Selection") {
            // Dashed square corners
            moveTo(4f, 7f); lineTo(4f, 4f); lineTo(7f, 4f)
            moveTo(17f, 4f); lineTo(20f, 4f); lineTo(20f, 7f)
            moveTo(20f, 17f); lineTo(20f, 20f); lineTo(17f, 20f)
            moveTo(7f, 20f); lineTo(4f, 20f); lineTo(4f, 17f)
            moveTo(11f, 4f); lineTo(13f, 4f)
            moveTo(11f, 20f); lineTo(13f, 20f)
            moveTo(4f, 11f); lineTo(4f, 13f)
            moveTo(20f, 11f); lineTo(20f, 13f)
        }
    }

    val Curves: ImageVector by lazy {
        strokeIcon("Curves") {
            moveTo(4f, 4f); lineTo(4f, 20f); lineTo(20f, 20f)
            moveTo(4f, 19f)
            curveTo(8.5f, 19f, 9.5f, 6f, 15f, 6f)
            curveTo(17.5f, 6f, 18.5f, 5f, 20f, 4.5f)
            moveTo(10.5f, 12f); arcTo(1.5f, 1.5f, 0f, true, false, 10.5f, 9f); arcTo(1.5f, 1.5f, 0f, true, false, 10.5f, 12f)
            close()
        }
    }

    val Adjust: ImageVector by lazy {
        strokeIcon("Adjust") {
            moveTo(4f, 7f); lineTo(10f, 7f)
            moveTo(14f, 7f); lineTo(20f, 7f)
            moveTo(12f, 9f); arcTo(2f, 2f, 0f, true, false, 12f, 5f); arcTo(2f, 2f, 0f, true, false, 12f, 9f)
            close()
            moveTo(4f, 12f); lineTo(6f, 12f)
            moveTo(10f, 12f); lineTo(20f, 12f)
            moveTo(8f, 14f); arcTo(2f, 2f, 0f, true, false, 8f, 10f); arcTo(2f, 2f, 0f, true, false, 8f, 14f)
            close()
            moveTo(4f, 17f); lineTo(14f, 17f)
            moveTo(18f, 17f); lineTo(20f, 17f)
            moveTo(16f, 19f); arcTo(2f, 2f, 0f, true, false, 16f, 15f); arcTo(2f, 2f, 0f, true, false, 16f, 19f)
            close()
        }
    }

    val Enhance: ImageVector by lazy {
        strokeIcon("Enhance") {
            moveTo(12f, 16f); arcTo(4f, 4f, 0f, true, false, 12f, 8f); arcTo(4f, 4f, 0f, true, false, 12f, 16f)
            close()
            moveTo(12f, 3f); lineTo(12f, 5.2f)
            moveTo(12f, 18.8f); lineTo(12f, 21f)
            moveTo(3f, 12f); lineTo(5.2f, 12f)
            moveTo(18.8f, 12f); lineTo(21f, 12f)
            moveTo(5.6f, 5.6f); lineTo(7.2f, 7.2f)
            moveTo(16.8f, 16.8f); lineTo(18.4f, 18.4f)
            moveTo(18.4f, 5.6f); lineTo(16.8f, 7.2f)
            moveTo(7.2f, 16.8f); lineTo(5.6f, 18.4f)
        }
    }

    val TiltShift: ImageVector by lazy {
        strokeIcon("TiltShift") {
            moveTo(4f, 5.5f); lineTo(20f, 5.5f)
            moveTo(4f, 18.5f); lineTo(20f, 18.5f)
            moveTo(12f, 15f); arcTo(3f, 3f, 0f, true, false, 12f, 9f); arcTo(3f, 3f, 0f, true, false, 12f, 15f)
            close()
        }
    }

    val Perspective: ImageVector by lazy {
        strokeIcon("Perspective") {
            moveTo(5f, 5f); lineTo(19f, 7.5f); lineTo(19f, 16.5f); lineTo(5f, 19f); close()
            moveTo(5f, 12f); lineTo(19f, 12f)
            moveTo(11f, 6.1f); lineTo(11f, 17.9f)
            moveTo(15f, 6.8f); lineTo(15f, 17.2f)
        }
    }

    val Resize: ImageVector by lazy {
        strokeIcon("Resize") {
            moveTo(4f, 9f); lineTo(4f, 6f); curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f); lineTo(18f, 4f)
            curveTo(19.1f, 4f, 20f, 4.9f, 20f, 6f); lineTo(20f, 18f)
            curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f); lineTo(14f, 20f)
            moveTo(4f, 13f); lineTo(10f, 13f); curveTo(10.6f, 13f, 11f, 13.4f, 11f, 14f); lineTo(11f, 20f)
            lineTo(4f, 20f); close()
            moveTo(13f, 11f); lineTo(17f, 7f)
            moveTo(14f, 7f); lineTo(17f, 7f); lineTo(17f, 10f)
        }
    }

    val FlipRotate: ImageVector by lazy {
        strokeIcon("FlipRotate") {
            moveTo(19f, 10f)
            arcTo(7.5f, 7.5f, 0f, false, false, 6.2f, 6.7f)
            moveTo(5f, 14f)
            arcTo(7.5f, 7.5f, 0f, false, false, 17.8f, 17.3f)
            moveTo(19f, 5.5f); lineTo(19f, 10f); lineTo(14.5f, 10f)
            moveTo(5f, 18.5f); lineTo(5f, 14f); lineTo(9.5f, 14f)
        }
    }

    val AiEnhance: ImageVector by lazy {
        strokeIcon("AiEnhance") {
            moveTo(5f, 5f); lineTo(19f, 5f); curveTo(19.6f, 5f, 20f, 5.4f, 20f, 6f)
            lineTo(20f, 18f); curveTo(20f, 18.6f, 19.6f, 19f, 19f, 19f); lineTo(5f, 19f)
            curveTo(4.4f, 19f, 4f, 18.6f, 4f, 18f); lineTo(4f, 6f); curveTo(4f, 5.4f, 4.4f, 5f, 5f, 5f); close()
            moveTo(4f, 15.5f); lineTo(9f, 10.5f); lineTo(13.5f, 15f); lineTo(16.5f, 12f); lineTo(20f, 15.5f)
            moveTo(16.5f, 8.2f); lineTo(17.1f, 9.6f); lineTo(18.5f, 10.2f)
            lineTo(17.1f, 10.8f); lineTo(16.5f, 12.2f); lineTo(15.9f, 10.8f); lineTo(14.5f, 10.2f); lineTo(15.9f, 9.6f); close()
        }
    }

    val AiExpand: ImageVector by lazy {
        strokeIcon("AiExpand") {
            moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
            moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
            moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
            moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
            moveTo(4f, 4f); lineTo(9.5f, 9.5f)
            moveTo(20f, 4f); lineTo(14.5f, 9.5f)
            moveTo(20f, 20f); lineTo(14.5f, 14.5f)
            moveTo(4f, 20f); lineTo(9.5f, 14.5f)
        }
    }

    // --------------------------------------------------------- AI / Effects

    /** Image + AI icon used inside the bottom-right magenta "Edit with AI" badge. */
    val AiImageBadge: ImageVector by lazy {
        strokeIcon("AiImageBadge", strokeWidth = 1.75f) {
            moveTo(4f, 6f); curveTo(4f, 4.9f, 4.9f, 4f, 6f, 4f); lineTo(13f, 4f)
            moveTo(20f, 11f); lineTo(20f, 18f); curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f)
            lineTo(6f, 20f); curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f); lineTo(4f, 6f)
            moveTo(4f, 16f); lineTo(8.5f, 11.5f); lineTo(13f, 16f); lineTo(16f, 13f); lineTo(20f, 17f)
            moveTo(16.5f, 2.5f); lineTo(17.3f, 4.7f); lineTo(19.5f, 5.5f)
            lineTo(17.3f, 6.3f); lineTo(16.5f, 8.5f); lineTo(15.7f, 6.3f); lineTo(13.5f, 5.5f); lineTo(15.7f, 4.7f)
            close()
        }
    }

    val Sparkle: ImageVector by lazy {
        strokeIcon("Sparkle") {
            moveTo(12f, 3f); lineTo(14.2f, 9.8f); lineTo(21f, 12f)
            lineTo(14.2f, 14.2f); lineTo(12f, 21f); lineTo(9.8f, 14.2f)
            lineTo(3f, 12f); lineTo(9.8f, 9.8f); close()
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            moveTo(20f, 12f); arcTo(8f, 8f, 0f, true, false, 17.6f, 17.7f)
            moveTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f)
        }
    }

    val HeartOutline: ImageVector by lazy {
        strokeIcon("HeartOutline", strokeWidth = 1.9f) {
            moveTo(12f, 20.2f)
            curveTo(12f, 20.2f, 4f, 15.2f, 4f, 9.3f)
            curveTo(4f, 6.3f, 6.3f, 4.2f, 8.9f, 4.2f)
            curveTo(10.4f, 4.2f, 11.4f, 5.0f, 12f, 6.1f)
            curveTo(12.6f, 5.0f, 13.6f, 4.2f, 15.1f, 4.2f)
            curveTo(17.7f, 4.2f, 20f, 6.3f, 20f, 9.3f)
            curveTo(20f, 15.2f, 12f, 20.2f, 12f, 20.2f)
            close()
        }
    }

    val HeartFilled: ImageVector by lazy {
        ImageVector.Builder(
            name = "HeartFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 20.2f)
                curveTo(12f, 20.2f, 4f, 15.2f, 4f, 9.3f)
                curveTo(4f, 6.3f, 6.3f, 4.2f, 8.9f, 4.2f)
                curveTo(10.4f, 4.2f, 11.4f, 5.0f, 12f, 6.1f)
                curveTo(12.6f, 5.0f, 13.6f, 4.2f, 15.1f, 4.2f)
                curveTo(17.7f, 4.2f, 20f, 6.3f, 20f, 9.3f)
                curveTo(20f, 15.2f, 12f, 20.2f, 12f, 20.2f)
                close()
            }
        }.build()
    }

    // -------------------------------------------------- Home / polish icons

    /** Eye icon — hold-to-compare Before / After button in the editor. */
    val Eye: ImageVector by lazy {
        strokeIcon("Eye") {
            moveTo(2.5f, 12f)
            curveTo(5.0f, 7.2f, 8.4f, 5.0f, 12f, 5.0f)
            curveTo(15.6f, 5.0f, 19.0f, 7.2f, 21.5f, 12.0f)
            curveTo(19.0f, 16.8f, 15.6f, 19.0f, 12f, 19.0f)
            curveTo(8.4f, 19.0f, 5.0f, 16.8f, 2.5f, 12.0f)
            close()
            arcTo(3.2f, 3.2f, 0f, true, false, 12f, 8.8f)
            arcTo(3.2f, 3.2f, 0f, true, false, 12f, 15.2f)
            arcTo(3.2f, 3.2f, 0f, true, false, 12f, 8.8f)
        }
    }

    /** Plus-in-square — "Start Editing" hero action on the Home screen. */
    val PlusSquare: ImageVector by lazy {
        strokeIcon("PlusSquare") {
            moveTo(5f, 5f); lineTo(19f, 5f); curveTo(19.6f, 5f, 20f, 5.4f, 20f, 6f)
            lineTo(20f, 18f); curveTo(20f, 18.6f, 19.6f, 19f, 19f, 19f); lineTo(5f, 19f)
            curveTo(4.4f, 19f, 4f, 18.6f, 4f, 18f); lineTo(4f, 6f); curveTo(4f, 5.4f, 4.4f, 5f, 5f, 5f); close()
            moveTo(12f, 8.5f); lineTo(12f, 15.5f)
            moveTo(8.5f, 12f); lineTo(15.5f, 12f)
        }
    }

    /** Photo grid — Collage shortcut tile. */
    val Collage: ImageVector by lazy {
        strokeIcon("Collage") {
            moveTo(5f, 5f); lineTo(11f, 5f); curveTo(11.6f, 5f, 12f, 5.4f, 12f, 6f)
            lineTo(12f, 11f); curveTo(12f, 11.6f, 11.6f, 12f, 11f, 12f); lineTo(5f, 12f)
            curveTo(4.4f, 12f, 4f, 11.6f, 4f, 11f); lineTo(4f, 6f); curveTo(4f, 5.4f, 4.4f, 5f, 5f, 5f); close()
            moveTo(14f, 5f); lineTo(19f, 5f); curveTo(19.6f, 5f, 20f, 5.4f, 20f, 6f)
            lineTo(20f, 11f); curveTo(20f, 11.6f, 19.6f, 12f, 19f, 12f); lineTo(14f, 12f)
            curveTo(13.4f, 12f, 13f, 11.6f, 13f, 11f); lineTo(13f, 6f); curveTo(13f, 5.4f, 13.4f, 5f, 14f, 5f); close()
            moveTo(5f, 14f); lineTo(11f, 14f); curveTo(11.6f, 14f, 12f, 14.4f, 12f, 15f)
            lineTo(12f, 18f); curveTo(12f, 18.6f, 11.6f, 19f, 11f, 19f); lineTo(5f, 19f)
            curveTo(4.4f, 19f, 4f, 18.6f, 4f, 18f); lineTo(4f, 15f); curveTo(4f, 14.4f, 4.4f, 14f, 5f, 14f); close()
            moveTo(14f, 14f); lineTo(19f, 14f); curveTo(19.6f, 14f, 20f, 14.4f, 20f, 15f)
            lineTo(20f, 18f); curveTo(20f, 18.6f, 19.6f, 19f, 19f, 19f); lineTo(14f, 19f)
            curveTo(13.4f, 19f, 13f, 18.6f, 13f, 18f); lineTo(13f, 15f); curveTo(13f, 14.4f, 13.4f, 14f, 14f, 14f); close()
        }
    }

    /** Blank canvas — new-canvas shortcut tile. */
    val BlankCanvas: ImageVector by lazy {
        strokeIcon("BlankCanvas") {
            moveTo(5f, 5f); lineTo(19f, 5f); curveTo(19.6f, 5f, 20f, 5.4f, 20f, 6f)
            lineTo(20f, 18f); curveTo(20f, 18.6f, 19.6f, 19f, 19f, 19f); lineTo(5f, 19f)
            curveTo(4.4f, 19f, 4f, 18.6f, 4f, 18f); lineTo(4f, 6f); curveTo(4f, 5.4f, 4.4f, 5f, 5f, 5f); close()
            moveTo(8.5f, 15.5f); curveTo(10.5f, 9.0f, 13.5f, 15.5f, 15.5f, 8.5f)
        }
    }

    // -------------------------------------------------- Adjust icon strip

    val AdjustBrightness: ImageVector by lazy {
        strokeIcon("AdjustBrightness") {
            // sun: core circle + 8 rays
            arcTo(3.6f, 3.6f, 0f, true, false, 12f, 8.4f)
            arcTo(3.6f, 3.6f, 0f, true, false, 12f, 15.6f)
            arcTo(3.6f, 3.6f, 0f, true, false, 15.6f, 12f)
            arcTo(3.6f, 3.6f, 0f, true, false, 8.4f, 12f)
            moveTo(12f, 3f); lineTo(12f, 5f)
            moveTo(12f, 19f); lineTo(12f, 21f)
            moveTo(3f, 12f); lineTo(5f, 12f)
            moveTo(19f, 12f); lineTo(21f, 12f)
            moveTo(5.6f, 5.6f); lineTo(7f, 7f)
            moveTo(17f, 17f); lineTo(18.4f, 18.4f)
            moveTo(18.4f, 5.6f); lineTo(17f, 7f)
            moveTo(7f, 17f); lineTo(5.6f, 18.4f)
        }
    }

    val AdjustContrast: ImageVector by lazy {
        strokeIcon("AdjustContrast") {
            // circle with the right half filled
            arcTo(8f, 8f, 0f, true, false, 12f, 4f)
            arcTo(8f, 8f, 0f, true, false, 12f, 20f)
            close()
            moveTo(12f, 4f)
            lineTo(12f, 20f)
        }
    }

    val AdjustClarity: ImageVector by lazy {
        strokeIcon("AdjustClarity") {
            // triangle prism with a focus dot
            moveTo(12f, 4f); lineTo(19f, 18f); lineTo(5f, 18f); close()
            arcTo(1.2f, 1.2f, 0f, true, false, 12f, 10.8f)
            arcTo(1.2f, 1.2f, 0f, true, false, 12f, 13.2f)
        }
    }

    val AdjustSaturation: ImageVector by lazy {
        strokeIcon("AdjustSaturation") {
            // droplet
            moveTo(12f, 3.5f)
            curveTo(12f, 3.5f, 6f, 10.5f, 6f, 14.2f)
            arcTo(6f, 6f, 0f, false, false, 18f, 14.2f)
            curveTo(18f, 10.5f, 12f, 3.5f, 12f, 3.5f)
            close()
        }
    }

    val AdjustHue: ImageVector by lazy {
        strokeIcon("AdjustHue") {
            // color wheel: circle + diagonal spokes
            arcTo(7.5f, 7.5f, 0f, true, false, 12f, 4.5f)
            arcTo(7.5f, 7.5f, 0f, true, false, 12f, 19.5f)
            arcTo(7.5f, 7.5f, 0f, true, false, 19.5f, 12f)
            arcTo(7.5f, 7.5f, 0f, true, false, 4.5f, 12f)
            moveTo(12f, 4.5f); lineTo(12f, 19.5f)
            moveTo(4.5f, 12f); lineTo(19.5f, 12f)
        }
    }

    val AdjustShadows: ImageVector by lazy {
        strokeIcon("AdjustShadows") {
            // square with filled bottom half
            moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close()
            moveTo(4f, 13f); lineTo(20f, 13f); lineTo(20f, 20f); lineTo(4f, 20f); close()
        }
    }

    val AdjustHighlights: ImageVector by lazy {
        strokeIcon("AdjustHighlights") {
            // square with filled top half
            moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close()
            moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 11f); lineTo(4f, 11f); close()
        }
    }

    val AdjustExposure: ImageVector by lazy {
        strokeIcon("AdjustExposure") {
            // square split by a diagonal: + above, - below
            moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close()
            moveTo(4f, 20f); lineTo(20f, 4f)
            moveTo(12f, 7f); lineTo(17f, 7f)
            moveTo(7f, 17f); lineTo(12f, 17f)
        }
    }

    val AdjustTemperature: ImageVector by lazy {
        strokeIcon("AdjustTemperature") {
            // thermometer
            moveTo(10f, 4f)
            arcTo(2f, 2f, 0f, true, true, 14f, 4f)
            lineTo(14f, 13f)
            arcTo(4f, 4f, 0f, true, false, 10f, 13f)
            close()
            moveTo(12f, 10f); lineTo(12f, 16.5f)
        }
    }

    val AdjustVignette: ImageVector by lazy {
        strokeIcon("AdjustVignette") {
            // outer frame + inner dark ring
            moveTo(3f, 5f); lineTo(21f, 5f); lineTo(21f, 19f); lineTo(3f, 19f); close()
            arcTo(5f, 5f, 0f, true, false, 12f, 7f)
            arcTo(5f, 5f, 0f, true, false, 12f, 17f)
            arcTo(5f, 5f, 0f, true, false, 17f, 12f)
            arcTo(5f, 5f, 0f, true, false, 7f, 12f)
        }
    }

    val AdjustWhites: ImageVector by lazy {
        strokeIcon("AdjustWhites") {
            // rising sun: horizon with arrow up
            moveTo(3f, 17f); lineTo(21f, 17f)
            moveTo(7f, 13f); arcTo(5f, 5f, 0f, true, true, 17f, 13f)
            moveTo(12f, 10f); lineTo(12f, 4f)
            moveTo(9.5f, 6.5f); lineTo(12f, 4f); lineTo(14.5f, 6.5f)
        }
    }

    val AdjustBlacks: ImageVector by lazy {
        strokeIcon("AdjustBlacks") {
            // setting sun: horizon with arrow down
            moveTo(3f, 17f); lineTo(21f, 17f)
            moveTo(7f, 13f); arcTo(5f, 5f, 0f, true, true, 17f, 13f)
            moveTo(12f, 4f); lineTo(12f, 10f)
            moveTo(9.5f, 7.5f); lineTo(12f, 10f); lineTo(14.5f, 7.5f)
        }
    }

    val AdjustVibrance: ImageVector by lazy {
        strokeIcon("AdjustVibrance") {
            // droplet with inner highlight — saturation balance
            moveTo(12f, 3.5f)
            arcTo(7.5f, 7.5f, 0f, true, true, 12f, 20.5f)
            arcTo(7.5f, 7.5f, 0f, true, true, 12f, 3.5f)
            close()
            moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, false, 12f, 16f)
        }
    }

    val AdjustStructure: ImageVector by lazy {
        strokeIcon("AdjustStructure") {
            // mid-frequency waves: stacked arcs = wide-band detail
            moveTo(3f, 16f)
            quadTo(7.5f, 10f, 12f, 16f)
            quadTo(16.5f, 22f, 21f, 16f)
            moveTo(3f, 10f)
            quadTo(7.5f, 4f, 12f, 10f)
            quadTo(16.5f, 16f, 21f, 10f)
        }
    }

    val AdjustGrain: ImageVector by lazy {
        strokeIcon("AdjustGrain") {
            // scattered film-grain dots
            moveTo(6f, 7f); lineTo(6.01f, 7f)
            moveTo(12f, 5f); lineTo(12.01f, 5f)
            moveTo(18f, 8f); lineTo(18.01f, 8f)
            moveTo(5f, 13f); lineTo(5.01f, 13f)
            moveTo(11f, 12f); lineTo(11.01f, 12f)
            moveTo(17f, 14f); lineTo(17.01f, 14f)
            moveTo(8f, 18f); lineTo(8.01f, 18f)
            moveTo(14f, 19f); lineTo(14.01f, 19f)
            moveTo(20f, 17f); lineTo(20.01f, 17f)
        }
    }

    val AiAuto: ImageVector by lazy {
        strokeIcon("AiAuto") {
            // magic wand with sparkle — one-tap AI Auto
            moveTo(5f, 19f); lineTo(14f, 10f)
            moveTo(14f, 10f); lineTo(16.5f, 7.5f)
            moveTo(17f, 4f); lineTo(17.01f, 4f)
            moveTo(20.5f, 8f); lineTo(20.51f, 8f)
            moveTo(19f, 12f); lineTo(19.01f, 12f)
            moveTo(14.5f, 2.5f); lineTo(15.5f, 4.5f); lineTo(17.5f, 5.5f); lineTo(15.5f, 6.5f); lineTo(14.5f, 8.5f); lineTo(13.5f, 6.5f); lineTo(11.5f, 5.5f); lineTo(13.5f, 4.5f); close()
        }
    }

    fun forTool(id: String): ImageVector = when (id) {
        "crop" -> Crop
        "freecrop" -> FreeCrop
        "shapecrop" -> ShapeCrop
        "dispersion" -> Dispersion
        "clone" -> Clone
        "ai_replace" -> AiReplace
        "stretch" -> Stretch
        "motion" -> Motion
        "selection" -> Selection
        "curves" -> Curves
        "adjust" -> Adjust
        "enhance" -> Enhance
        "tiltshift" -> TiltShift
        "perspective" -> Perspective
        "resize" -> Resize
        "fliprotate" -> FlipRotate
        "ai_enhance" -> AiEnhance
        "ai_expand" -> AiExpand
        else -> Tools
    }
}
