package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

// ---------------------------------------------------------------------------
// Background Replacer engine + studio palette + shared Picsart-style bar.
// Used by the Remove BG studio AND the editor's Remove BG panel (as a
// replayable EditOp.SetBackground so undo / export stay lossless).
// ---------------------------------------------------------------------------

/**
 * Fully declarative background replacement spec (serialisable to JSON so the
 * edit graph can replay it on the untouched original during export).
 *
 * @param kind        transparent | color | gradient | blur | photo
 * @param colorHex    #RRGGBB for the "color" kind
 * @param gradient    index into [STUDIO_GRADIENTS]
 * @param feather     0..100 edge smooth / feather amount
 * @param shadow      0..100 drop shadow strength behind the subject
 */
data class BackgroundSpec(
    val kind: String = "transparent",
    val colorHex: String = "#FFFFFF",
    val gradient: Int = 0,
    val feather: Int = 0,
    val shadow: Int = 30,
) {
    fun toJson(): String {
        val o = org.json.JSONObject()
        o.put("kind", kind)
        o.put("color", colorHex)
        o.put("gradient", gradient)
        o.put("feather", feather)
        o.put("shadow", shadow)
        return o.toString()
    }

    companion object {
        fun fromJson(json: String): BackgroundSpec? = runCatching {
            val o = org.json.JSONObject(json)
            BackgroundSpec(
                kind = o.optString("kind", "transparent"),
                colorHex = o.optString("color", "#FFFFFF"),
                gradient = o.optInt("gradient", 0),
                feather = o.optInt("feather", 0).coerceIn(0, 100),
                shadow = o.optInt("shadow", 0).coerceIn(0, 100),
            )
        }.getOrNull()
    }
}

/** 20 curated studio solid colors (hex, display name). */
val STUDIO_SOLIDS: List<Pair<String, String>> = listOf(
    "#FFFFFF" to "White",
    "#0A0A0C" to "Black",
    "#38BDF8" to "Ice Blue",
    "#F5EFE0" to "Soft Cream",
    "#8E9196" to "Studio Gray",
    "#A8B5A0" to "Sage",
    "#F08080" to "Coral",
    "#1B2A4A" to "Navy",
    "#E4D3B4" to "Warm Sand",
    "#0EA5E9" to "Sky",
    "#F43F5E" to "Rose",
    "#22C55E" to "Green",
    "#F59E0B" to "Amber",
    "#8B5CF6" to "Violet",
    "#F9C6C9" to "Blush",
    "#BEE3C8" to "Mint",
    "#7C5C46" to "Cocoa",
    "#6C8CBC" to "Slate Blue",
    "#2E2E33" to "Charcoal",
    "#FB923C" to "Sunset",
)

/** 8 studio gradients as ARGB int pairs (drawn top-left -> bottom-right). */
val STUDIO_GRADIENTS: List<IntArray> = listOf(
    intArrayOf(0xFF7DD3FC.toInt(), 0xFF0EA5E9.toInt()),  // Ice Fade
    intArrayOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()),  // Deep Purple
    intArrayOf(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),  // Sunset Gold
    intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt()),  // Emerald
    intArrayOf(0xFFEE0979.toInt(), 0xFFFF6A00.toInt()),  // Flamingo
    intArrayOf(0xFF396AFC.toInt(), 0xFF2948FF.toInt()),  // Royal
    intArrayOf(0xFFF5EFE0.toInt(), 0xFFE4D3B4.toInt()),  // Studio Paper
    intArrayOf(0xFF2E2E33.toInt(), 0xFF0A0A0C.toInt()),  // Charcoal Night
)

object BackgroundComposer {

    /** Pixel blur radius for a 0..100 feather percent at the given size. */
    fun featherRadius(bmp: Bitmap, percent: Int): Int =
        ((percent.coerceIn(0, 100) / 100f) * min(bmp.width, bmp.height) * 0.012f)
            .toInt().coerceIn(0, 48)

    /**
     * Compose the cutout over the requested background with optional edge
     * feathering and a soft drop shadow. Returns a NEW bitmap; the input is
     * left untouched.
     */
    fun compose(cutout: Bitmap, spec: BackgroundSpec, source: Bitmap?, photoBg: Bitmap? = null): Bitmap {
        val subject = if (spec.feather > 0) feather(cutout, featherRadius(cutout, spec.feather)) else cutout
        val w = subject.width
        val h = subject.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        when (spec.kind) {
            "color" -> runCatching { c.drawColor(android.graphics.Color.parseColor(spec.colorHex)) }
                .onFailure { c.drawColor(android.graphics.Color.WHITE) }
            "gradient" -> {
                val pair = STUDIO_GRADIENTS[spec.gradient.coerceIn(0, STUDIO_GRADIENTS.size - 1)]
                val paint = Paint().apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, w.toFloat(), h.toFloat(),
                        pair[0], pair[1],
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                }
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            }
            "blur" -> {
                val src = source
                if (src != null && !src.isRecycled) {
                    runCatching {
                        val sw = (w / 6).coerceAtLeast(16)
                        val sh = (h / 6).coerceAtLeast(16)
                        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
                        val blurred = if (PicxelRustBridge.isNativeAvailable) {
                            PicxelRustBridge.rgbaBytesToBitmap(
                                PicxelRustBridge.applyEffect(small.toRgbaBytes(), sw, sh, "blur_gaussian", 90, 0, 0, 0f),
                                sw, sh,
                            )
                        } else {
                            small
                        }
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                        val scaled = Bitmap.createScaledBitmap(blurred, w, h, true)
                        c.drawBitmap(scaled, 0f, 0f, paint)
                        scaled.recycle()
                        if (blurred !== small) blurred.recycle()
                        small.recycle()
                    }
                }
            }
            "photo" -> {
                val pb = photoBg
                if (pb != null && !pb.isRecycled) {
                    val s = maxOf(w / pb.width.toFloat(), h / pb.height.toFloat())
                    val dw = pb.width * s
                    val dh = pb.height * s
                    c.drawBitmap(
                        pb, null,
                        android.graphics.RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
                        Paint(Paint.FILTER_BITMAP_FLAG),
                    )
                }
            }
            else -> { /* transparent — nothing drawn behind the subject */ }
        }
        drawSubject(c, subject, spec.shadow, spec.kind != "transparent", w, h)
        if (subject !== cutout) subject.recycle()
        return out
    }

    /** Subject draw with an optional soft realistic drop shadow. */
    private fun drawSubject(c: Canvas, subject: Bitmap, shadowPercent: Int, showShadow: Boolean, w: Int, h: Int) {
        val strength = shadowPercent.coerceIn(0, 100) / 100f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (showShadow && strength > 0.01f) {
            // Silhouette approach: recolor the cutout to solid black (alpha
            // preserved), blur it, then draw it offset behind the subject —
            // hardware canvases ignore Paint.shadowLayer for bitmaps.
            runCatching {
                val sil = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(sil).drawBitmap(
                    subject, 0f, 0f,
                    Paint(Paint.FILTER_BITMAP_FLAG).apply {
                        colorFilter = PorterDuffColorFilter(0xFF000000.toInt(), PorterDuff.Mode.SRC_IN)
                    },
                )
                val blurred = if (PicxelRustBridge.isNativeAvailable) {
                    runCatching {
                        PicxelRustBridge.rgbaBytesToBitmap(
                            PicxelRustBridge.applyEffect(
                                sil.toRgbaBytes(), w, h, "blur_gaussian",
                                (28 + 42 * strength).toInt(), 0, 0, 0f,
                            ),
                            w, h,
                        )
                    }.getOrElse { sil }
                } else sil
                val sp = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (200 * strength).toInt().coerceIn(0, 220)
                }
                c.drawBitmap(blurred, 0f, h * 0.014f * (0.5f + strength), sp)
                if (blurred !== sil) blurred.recycle()
                sil.recycle()
            }
        }
        c.drawBitmap(subject, 0f, 0f, paint)
    }

    /**
     * Edge feather / smooth: box-blur the ALPHA channel only (two passes),
     * leaving RGB untouched so colors never bleed into the background.
     */
    fun feather(cutout: Bitmap, radiusPx: Int): Bitmap {
        if (radiusPx <= 0) return cutout
        val w = cutout.width
        val h = cutout.height
        if (w <= 0 || h <= 0 || cutout.isRecycled) return cutout
        val px = IntArray(w * h)
        cutout.getPixels(px, 0, w, 0, 0, w, h)
        val a = ByteArray(w * h)
        for (i in a.indices) a[i] = (px[i] ushr 24).toByte()
        val r = radiusPx.coerceIn(1, 60)
        blurAlpha(a, w, h, r)
        blurAlpha(a, w, h, r)
        val out = cutout.copy(Bitmap.Config.ARGB_8888, true)
        for (i in a.indices) {
            px[i] = ((a[i].toInt() and 0xFF) shl 24) or (px[i] and 0x00FFFFFF)
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Separable box blur (horizontal + vertical) over a byte alpha plane. */
    private fun blurAlpha(a: ByteArray, w: Int, h: Int, r: Int) {
        val tmp = ByteArray(a.size)
        val win = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            for (i in -r..r) sum += a[row + i.coerceIn(0, w - 1)].toInt() and 0xFF
            for (x in 0 until w) {
                tmp[row + x] = (sum / win).toByte()
                val outIdx = row + (x - r).coerceIn(0, w - 1)
                val inIdx = row + (x + r + 1).coerceIn(0, w - 1)
                sum += (a[inIdx].toInt() and 0xFF) - (a[outIdx].toInt() and 0xFF)
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (i in -r..r) sum += tmp[i.coerceIn(0, h - 1) * w + x].toInt() and 0xFF
            for (y in 0 until h) {
                a[y * w + x] = (sum / win).toByte()
                val outIdx = (y - r).coerceIn(0, h - 1) * w + x
                val inIdx = (y + r + 1).coerceIn(0, h - 1) * w + x
                sum += (tmp[inIdx].toInt() and 0xFF) - (tmp[outIdx].toInt() and 0xFF)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared Picsart-style Background Replacer bar
// ---------------------------------------------------------------------------

/**
 * Full background replacer control bar: quick options (Transparent /
 * White / Black / Ice Blue / Custom), 20 studio solids, 8 gradients, a
 * custom hex picker, Edge Smooth and Drop Shadow sliders, plus Apply / Reset.
 */
@Composable
fun BackgroundReplacerBar(
    spec: BackgroundSpec,
    onSpecChange: (BackgroundSpec) -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    showPhotoAndBlur: Boolean = false,
    onPickPhotoBg: (() -> Unit)? = null,
    hasPhotoBg: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    var customOpen by remember { mutableStateOf(false) }

    fun update(s: BackgroundSpec) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSpecChange(s)
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Background",
            color = PicxelColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )

        // ---- quick options -------------------------------------------------
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackgroundSwatch(
                selected = spec.kind == "transparent",
                onClick = { update(spec.copy(kind = "transparent")) },
            ) {
                CheckerboardTile(Modifier.size(30.dp))
            }
            listOf(
                "#FFFFFF" to "White",
                "#0A0A0C" to "Black",
                "#38BDF8" to "Ice Blue",
            ).forEach { (hex, _) ->
                BackgroundSwatch(
                    selected = spec.kind == "color" && spec.colorHex.equals(hex, ignoreCase = true),
                    onClick = { update(spec.copy(kind = "color", colorHex = hex)) },
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .background(
                                Color(android.graphics.Color.parseColor(hex)),
                                RoundedCornerShape(15.dp),
                            ),
                    )
                }
            }
            BackgroundSwatch(
                selected = customOpen || (spec.kind == "color" &&
                    STUDIO_SOLIDS.none { it.first.equals(spec.colorHex, ignoreCase = true) }),
                onClick = { customOpen = !customOpen; update(spec.copy(kind = "color")) },
            ) {
                // mini color-wheel tile (four quadrant pie)
                ComposeCanvas(Modifier.size(30.dp)) {
                    val r = size.minDimension / 2f
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val colors = listOf(
                        Color(0xFFEF4444), Color(0xFF22C55E),
                        Color(0xFF38BDF8), Color(0xFFF59E0B),
                    )
                    colors.forEachIndexed { i, col ->
                        drawArc(
                            color = col,
                            startAngle = 90f * i,
                            sweepAngle = 90f,
                            useCenter = true,
                            topLeft = Offset(cx - r, cy - r),
                            size = Size(r * 2f, r * 2f),
                        )
                    }
                }
            }
            if (showPhotoAndBlur) {
                BackgroundSwatch(
                    selected = spec.kind == "blur",
                    onClick = { update(spec.copy(kind = "blur")) },
                ) {
                    Text("Blur", fontSize = 9.sp, color = PicxelColors.TextPrimary)
                }
                BackgroundSwatch(
                    selected = spec.kind == "photo",
                    onClick = {
                        update(spec.copy(kind = "photo"))
                        if (!hasPhotoBg) onPickPhotoBg?.invoke()
                    },
                ) {
                    Icon(
                        PicxelIcons.Resize,
                        contentDescription = "Photo background",
                        tint = PicxelColors.TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // ---- 20 studio solids ---------------------------------------------
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            STUDIO_SOLIDS.forEach { (hex, name) ->
                BackgroundSwatch(
                    selected = spec.kind == "color" && spec.colorHex.equals(hex, ignoreCase = true),
                    onClick = { update(spec.copy(kind = "color", colorHex = hex)) },
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .background(
                                Color(android.graphics.Color.parseColor(hex)),
                                RoundedCornerShape(15.dp),
                            ),
                    )
                }
            }
        }

        // ---- 8 studio gradients --------------------------------------------
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            STUDIO_GRADIENTS.forEachIndexed { gi, pair ->
                BackgroundSwatch(
                    selected = spec.kind == "gradient" && spec.gradient == gi,
                    onClick = { update(spec.copy(kind = "gradient", gradient = gi)) },
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(pair[0]), Color(pair[1])),
                                ),
                                RoundedCornerShape(15.dp),
                            ),
                    )
                }
            }
        }

        // ---- custom color wheel / hex picker --------------------------------
        if (customOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Custom color", color = PicxelColors.TextSecondary, fontSize = 11.sp)
                HexColorField(
                    value = spec.colorHex,
                    onValidHex = { update(spec.copy(kind = "color", colorHex = it)) },
                )
                Slider(
                    value = hueOf(spec.colorHex),
                    onValueChange = { hue ->
                        update(spec.copy(kind = "color", colorHex = hslToHex(hue, satOf(spec.colorHex))))
                    },
                    valueRange = 0f..360f,
                    colors = SliderDefaults.colors(
                        thumbColor = PicxelColors.Accent,
                        activeTrackColor = PicxelColors.Accent,
                        inactiveTrackColor = PicxelColors.Divider,
                    ),
                )
                Slider(
                    value = satOf(spec.colorHex),
                    onValueChange = { sat ->
                        update(spec.copy(kind = "color", colorHex = hslToHex(hueOf(spec.colorHex), sat)))
                    },
                    valueRange = 0.1f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = PicxelColors.Accent,
                        activeTrackColor = PicxelColors.Accent,
                        inactiveTrackColor = PicxelColors.Divider,
                    ),
                )
            }
        }

        // ---- subject controls: Edge Smooth + Drop Shadow --------------------
        SliderRow("Edge Smooth / Feather", spec.feather.toFloat(), 0f..100f, valueText = "${spec.feather}") {
            update(spec.copy(feather = it.toInt()))
        }
        SliderRow("Drop Shadow", spec.shadow.toFloat(), 0f..100f, valueText = "${spec.shadow}") {
            update(spec.copy(shadow = it.toInt()))
        }

        // ---- Apply / Reset ---------------------------------------------------
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Reset") { onReset() }
            ActionButton("Apply") { onApply() }
        }
    }
}

/** Compact hex input with live validation (#RRGGBB). */
@Composable
private fun HexColorField(value: String, onValidHex: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value.uppercase()) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val cleaned = raw.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)
            text = cleaned
            val parsed = runCatching { android.graphics.Color.parseColor(cleaned) }.getOrNull()
            if (parsed != null && cleaned.length == 7) onValidHex(cleaned)
        },
        placeholder = { Text("#38BDF8", fontSize = 12.sp, color = PicxelColors.TextSecondary) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = PicxelColors.Accent,
            unfocusedBorderColor = PicxelColors.Divider,
            focusedTextColor = PicxelColors.TextPrimary,
            unfocusedTextColor = PicxelColors.TextPrimary,
            cursorColor = PicxelColors.Accent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Checkerboard mini tile used by the Transparent quick swatch. */
@Composable
fun CheckerboardTile(modifier: Modifier = Modifier) {
    ComposeCanvas(modifier) {
        val cell = size.width / 4f
        var x = 0f
        while (x < size.width) {
            var y = 0f
            while (y < size.height) {
                drawRect(
                    color = if (((x / cell + y / cell).toInt() % 2) == 0)
                        Color(0xFFB9B9C0) else Color(0xFF6E6E76),
                    topLeft = Offset(x, y),
                    size = Size(cell, cell),
                )
                y += cell
            }
            x += cell
        }
    }
}

/** Circular background swatch with an ice-blue ring when selected. */
@Composable
fun BackgroundSwatch(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(42.dp)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .then(
                if (selected) {
                    Modifier
                        .background(PicxelColors.PanelRaised, CircleShape)
                        .border(2.dp, PicxelColors.Accent, CircleShape)
                } else {
                    Modifier
                        .background(PicxelColors.PanelRaised, CircleShape)
                        .border(1.dp, PicxelColors.Divider, CircleShape)
                },
            ),
    ) {
        content()
    }
}

// ---------------------------------------------------------------------------
// Color helpers
// ---------------------------------------------------------------------------

private fun hslToHex(hue: Float, sat: Float): String {
    val c = android.graphics.Color.HSVToColor(floatArrayOf(hue.coerceIn(0f, 360f), sat.coerceIn(0f, 1f), 0.62f))
    return "#%06X".format(c and 0xFFFFFF)
}

private fun hueOf(hex: String): Float = hsvOf(hex)[0]

private fun satOf(hex: String): Float = hsvOf(hex)[1].coerceAtLeast(0.1f)

private fun hsvOf(hex: String): FloatArray = runCatching {
    val c = android.graphics.Color.parseColor(hex)
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(
        (c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, hsv,
    )
    hsv
}.getOrDefault(floatArrayOf(203f, 0.9f, 0.62f))
