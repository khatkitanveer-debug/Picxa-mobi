package com.arwalabs.picxel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

// ---------------------------------------------------------------------------
// Small shared premium-UI building blocks: shimmer skeletons, status pills,
// empty / error states, lightweight app prefs and the recent-drafts store.
// ---------------------------------------------------------------------------

/** Matte dark shimmer placeholder used while images / AI results load. */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, cornerRadius: Int = 14) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shimmerAlpha",
    )
    Box(
        modifier
            .clip(RoundedCornerShape(cornerRadius.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        PicxelColors.PanelRaised.copy(alpha = alpha),
                        PicxelColors.Divider.copy(alpha = alpha),
                        PicxelColors.PanelRaised.copy(alpha = alpha),
                    ),
                ),
            ),
    )
}

/** Ice Blue live-status pill shown over shimmer states and long AI jobs. */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC1C1C1E),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x2A38BDF8)),
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(PicxelColors.Accent, CircleShape),
            )
            Text(
                text,
                color = PicxelColors.AccentSoft,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Premium Ice Blue orbital loader: a morphing sweep arc rotating around a
 * faint track ring with a softly pulsing glow core. Replaces the plain
 * CircularProgressIndicator across AI Enhance / Remove BG / AI Auto / the
 * online Effects sync.
 */
@Composable
fun OrbitalLoader(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val transition = rememberInfiniteTransition(label = "orbital")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1700, easing = LinearEasing)),
        label = "orbitalRotation",
    )
    val sweep by transition.animateFloat(
        initialValue = 26f,
        targetValue = 168f,
        animationSpec = infiniteRepeatable(
            tween(950, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbitalSweep",
    )
    val glow by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbitalGlow",
    )
    Canvas(modifier.size(size)) {
        val stroke = this.size.minDimension * 0.085f
        val r = this.size.minDimension / 2f - stroke
        drawCircle(
            color = PicxelColors.PanelRaised,
            radius = r,
            style = Stroke(width = stroke),
        )
        rotate(degrees = rotation) {
            drawArc(
                color = PicxelColors.Accent.copy(alpha = 0.30f),
                startAngle = 0f,
                sweepAngle = sweep * 0.62f,
                useCenter = false,
                style = Stroke(width = stroke * 1.7f, cap = StrokeCap.Round),
            )
            drawArc(
                color = PicxelColors.Accent,
                startAngle = sweep,
                sweepAngle = (168f - sweep).coerceAtLeast(18f),
                useCenter = false,
                style = Stroke(width = stroke * 1.7f, cap = StrokeCap.Round),
            )
        }
        drawCircle(
            color = PicxelColors.AccentSoft.copy(alpha = glow * 0.9f),
            radius = stroke * 1.1f,
        )
    }
}

/**
 * Shimmering Ice Blue scanline sweeping vertically over the image canvas
 * while an AI job (Remove BG / AI Enhance) is running.
 */
@Composable
fun ScanlineOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "scanline")
    val y by transition.animateFloat(
        initialValue = -0.18f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(2100, easing = LinearEasing)),
        label = "scanlineY",
    )
    Canvas(modifier.fillMaxSize()) {
        val h = size.height
        val cy = y * h
        val band = (h * 0.16f).coerceAtLeast(90f)
        val top = ((cy - band / 2f) / h).coerceIn(0f, 1f)
        val bottom = ((cy + band / 2f) / h).coerceIn(0f, 1f)
        if (bottom > top) {
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.5f to Color(0x2438BDF8),
                    1f to Color.Transparent,
                    startY = top * h,
                    endY = bottom * h,
                ),
                topLeft = Offset(0f, top * h),
                size = androidx.compose.ui.geometry.Size(size.width, (bottom - top) * h),
            )
        }
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color(0x0038BDF8),
                0.5f to Color(0x9938BDF8),
                1f to Color(0x0038BDF8),
                startY = (cy - 2f).coerceAtLeast(0f),
                endY = (cy + 2f).coerceAtMost(h),
            ),
            topLeft = Offset(0f, (cy - 2f).coerceAtLeast(0f)),
            size = androidx.compose.ui.geometry.Size(
                size.width,
                ((cy + 2f).coerceAtMost(h) - (cy - 2f).coerceAtLeast(0f)).coerceAtLeast(1f),
            ),
        )
    }
}

/** Minimalist empty / error state: icon + one-line message + one retry button. */
@Composable
fun EmptyState(
    icon: ImageVector,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = PicxelColors.PanelRaised,
            border = androidx.compose.foundation.BorderStroke(1.dp, PicxelColors.Divider),
        ) {
            Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = PicxelColors.TextSecondary,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Text(
            message,
            color = PicxelColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        if (actionLabel != null && onAction != null) {
            ActionButton(actionLabel, onClick = onAction)
        }
    }
}

// ---------------------------------------------------------------------------
// Lightweight app-level prefs (default export format etc.)
// ---------------------------------------------------------------------------

object PicxelPrefs {
    private const val PREFS = "picxel_settings"

    private fun prefs() = AppContext.get().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Default export format: "png" (preserve transparency) or "jpeg". */
    fun exportFormat(): String = prefs().getString("exportFormat", "jpeg") ?: "jpeg"

    fun setExportFormat(value: String) {
        prefs().edit().putString("exportFormat", value).apply()
    }
}

// ---------------------------------------------------------------------------
// Recent drafts / history: the last saved results (downscaled JPEGs in the
// app cache) so the user can resume editing straight from the Home screen.
// ---------------------------------------------------------------------------

data class Draft(val file: File, val time: Long)

object DraftStore {
    private const val MAX_DRAFTS = 6

    private fun dir(context: Context): File = File(context.cacheDir, "drafts").apply { mkdirs() }

    private fun indexFile(context: Context): File = File(dir(context), "drafts.json")

    /** Save a downscaled copy of the finished image and record it first. */
    fun record(context: Context, bitmap: Bitmap?) {
        val src = bitmap ?: return
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return
        runCatching {
            val longSide = maxOf(src.width, src.height)
            val s = (720f / longSide).coerceAtMost(1f)
            val w = (src.width * s).toInt().coerceAtLeast(16)
            val h = (src.height * s).toInt().coerceAtLeast(16)
            val thumb = Bitmap.createScaledBitmap(src, w, h, true)
            val f = File(dir(context), "draft_${System.currentTimeMillis()}.jpg")
            f.outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (thumb !== src) thumb.recycle()
            val entries = load(context).toMutableList()
            entries.add(0, Draft(f, System.currentTimeMillis()))
            // prune: keep the newest MAX_DRAFTS and delete their files
            while (entries.size > MAX_DRAFTS) {
                val removed = entries.removeAt(entries.size - 1)
                removed.file.delete()
            }
            val json = org.json.JSONArray()
            entries.forEach { d ->
                json.put(
                    org.json.JSONObject()
                        .put("file", d.file.absolutePath)
                        .put("time", d.time),
                )
            }
            indexFile(context).writeText(json.toString())
        }
    }

    /** Newest-first list of usable drafts (missing files are skipped). */
    fun load(context: Context): List<Draft> {
        val idx = indexFile(context)
        if (!idx.exists()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(idx.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val f = File(o.optString("file", ""))
                if (f.exists() && f.length() > 64) Draft(f, o.optLong("time", 0L)) else null
            }
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
        indexFile(context).delete()
    }

    /** Open a draft in the editor (routed through PendingImage like a pick). */
    fun openInEditor(draft: Draft): Boolean {
        if (!draft.file.exists()) return false
        PendingImage.uri = Uri.fromFile(draft.file)
        PendingImage.target = null
        return true
    }
}
