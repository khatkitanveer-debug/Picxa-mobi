package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ===========================================================================
// Text Studio render engine. Shared by the live canvas, the editor preview
// and the full-resolution export (non-destructive: the recipe is a JSON
// payload stored on each overlay item, burned at export resolution).
// ===========================================================================

object TextStudioRenderer {

    private val imageCache = HashMap<String, Bitmap>()

    /** Decoded, downscaled bitmap for image layers / tray thumbs (cached). */
    fun imageFor(path: String, maxSide: Int): Bitmap? {
        val key = "$path@$maxSide"
        imageCache[key]?.let { if (!it.isRecycled) return it }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= maxSide || opts.outHeight / (sample * 2) >= maxSide) {
                sample *= 2
            }
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            if (imageCache.size > 24) {
                imageCache.values.firstOrNull()?.recycle()
                imageCache.clear()
            }
            imageCache[key] = bmp
            bmp
        }.getOrNull()
    }

    private fun typefaceOf(font: String, fontPath: String): Typeface {
        if (fontPath.isNotBlank()) {
            runCatching { return Typeface.createFromFile(fontPath) }
        }
        return runCatching { Typeface.create(font, Typeface.NORMAL) }.getOrDefault(Typeface.SANS_SERIF)
    }

    private fun joinOf(name: String): Paint.Join = when (name) {
        "miter" -> Paint.Join.MITER
        "bevel" -> Paint.Join.BEVEL
        else -> Paint.Join.ROUND
    }

    private fun parseColor(hex: String, fallback: Int = Color.WHITE): Int = runCatching {
        Color.parseColor(hex)
    }.getOrDefault(fallback)

    private fun withAlpha(color: Int, alpha01: Float): Int =
        ((alpha01.coerceIn(0f, 1f) * 255f).toInt() shl 24) or (color and 0x00FFFFFF)

    private fun shade(color: Int, factor: Float): Int {
        val r = ((color shr 16 and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = ((color shr 8 and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (color and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
    }

    /** Draw one text layer. Coordinates are absolute pixels on the canvas. */
    fun drawTextLayer(
        canvas: Canvas,
        payload: JSONObject,
        cx: Float,
        cy: Float,
        scale: Float,
        rotation: Float,
        minDim: Float,
    ) {
        val text = payload.optString("text", "")
        if (text.isBlank()) return
        val size = (payload.optDouble("size", 0.08) * minDim).toFloat().coerceAtLeast(4f)
        val opacity = payload.optDouble("opacity", 1.0).toFloat().coerceIn(0.05f, 1f)
        val fillHex = payload.optString("color", "#FFFFFF")
        val fillColor = parseColor(fillHex)
        val useGradient = payload.optBoolean("gradient", false)
        val grad1 = parseColor(payload.optString("grad1", "#FFFFFF"))
        val grad2 = parseColor(payload.optString("grad2", PicxelColors.AccentHex))
        val letterSp = payload.optDouble("letterSpacing", 0.0).toFloat()
        val lineHeightMult = payload.optDouble("lineHeight", 1.0).toFloat()

        // shadow engine
        val shadowOn = payload.optBoolean("shadow", false)
        val shadowBlur = (payload.optDouble("shadowBlur", 0.12) * minDim).toFloat()
        val shadowDx = (payload.optDouble("shadowDx", 0.03) * minDim).toFloat()
        val shadowDy = (payload.optDouble("shadowDy", 0.05) * minDim).toFloat()
        val shadowColor = withAlpha(
            parseColor(payload.optString("shadowColor", "#000000")),
            payload.optDouble("shadowOpacity", 0.7).toFloat(),
        )

        // stroke engine
        val strokeW = (payload.optDouble("stroke", 0.0) * minDim).toFloat()
        val strokeColor = parseColor(payload.optString("strokeColor", "#000000"))
        val strokeJoin = joinOf(payload.optString("strokeJoin", "round"))

        // 3D extrusion engine
        val d3On = payload.optBoolean("d3", false)
        val d3Depth = (payload.optDouble("d3Depth", 0.05) * minDim).toFloat()
        val d3TiltX = payload.optDouble("d3TiltX", 0.0).toFloat()
        val d3TiltY = payload.optDouble("d3TiltY", 0.0).toFloat()
        val d3Color = parseColor(payload.optString("d3Color", "#1A1A1A"))

        val bendDeg = payload.optDouble("bend", 0.0).toFloat().coerceIn(-180f, 180f)

        val base = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = typefaceOf(payload.optString("font", "sans-serif"), payload.optString("fontPath", ""))
            letterSpacing = letterSp
            alpha = (opacity * 255f).toInt()
        }

        val strokePaint = TextPaint(base).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            color = strokeColor
        }

        val shadowPaint = TextPaint(base).apply {
            color = Color.TRANSPARENT
            setShadowLayer(shadowBlur, shadowDx, shadowDy, shadowColor)
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)
        canvas.scale(scale, scale)

        val fillPaint = TextPaint(base)
        if (useGradient) {
            val lines = text.split("\n")
            val tw = lines.maxOf { base.measureText(it) }
            fillPaint.shader = LinearGradient(
                -tw / 2f, -size / 2f, tw / 2f, lines.size * size * lineHeightMult,
                grad1, grad2, Shader.TileMode.CLAMP,
            )
        }

        // 3D extrusion: back-to-front shaded layers
        fun drawPass(paint: TextPaint, dx: Float = 0f, dy: Float = 0f) {
            if (bendDeg == 0f) drawFlat(canvas, text, paint, size, lineHeightMult, dx, dy)
            else drawArc(canvas, text, paint, size, bendDeg, dx, dy)
        }

        if (d3On) {
            val steps = ceil(d3Depth / 3f).toInt().coerceIn(2, 14)
            val dirX = sin(Math.toRadians(d3TiltX.toDouble())).toFloat()
            val dirY = cos(Math.toRadians(d3TiltY.toDouble())).toFloat()
            for (i in steps downTo 1) {
                val t = i.toFloat() / steps
                val layerPaint = TextPaint(base).apply {
                    color = shade(fillColor, 0.35f + 0.55f * (1f - t))
                }
                drawPass(layerPaint, dirX * d3Depth * t, dirY * d3Depth * t)
            }
        }
        if (shadowOn) drawPass(shadowPaint)
        if (strokeW > 0f) drawPass(strokePaint)
        drawPass(fillPaint)

        canvas.restore()
    }

    /** Multiline flat text via StaticLayout (correct Indic/complex shaping). */
    private fun drawFlat(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        size: Float,
        lineHeightMult: Float,
        dx: Float,
        dy: Float,
    ) {
        val lines = text.split("\n")
        val maxW = lines.maxOf { paint.measureText(it) }.coerceAtLeast(1f)
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, ceil(maxW).toInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing((lineHeightMult - 1f) * size, 1f)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(dx - layout.width / 2f, dy - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    /** Arc-bent text: glyphs placed along the circle implied by bend degrees. */
    private fun drawArc(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        size: Float,
        bendDeg: Float,
        dx: Float,
        dy: Float,
    ) {
        val chars = text.filter { it != '\n' }
        if (chars.isEmpty()) return
        val widths = FloatArray(chars.length)
        paint.getTextWidths(chars, widths)
        val total = widths.sum().coerceAtLeast(1f)
        val sign = if (bendDeg > 0) 1f else -1f
        val radius = total / abs(Math.toRadians(bendDeg.toDouble())).toFloat().coerceAtLeast(0.02f)
        val centerShift = radius * sign
        var angle = -(total / radius) / 2f * sign
        for ((i, ch) in chars.withIndex()) {
            val half = (widths[i] / radius) / 2f
            canvas.save()
            canvas.translate(dx, dy)
            canvas.rotate(Math.toDegrees((angle + half).toDouble()).toFloat())
            canvas.translate(0f, -centerShift)
            canvas.rotate(90f * sign)
            val cw = paint.measureText(ch.toString())
            canvas.drawText(ch.toString(), -cw / 2f, 0f, paint)
            canvas.restore()
            angle += widths[i] / radius * sign
        }
    }
}

// ===========================================================================
// Local persistence: autosaved projects, saved images tray, custom fonts.
// ===========================================================================

object TextStudioStore {

    data class Project(val id: String, val name: String, val updatedAt: Long)

    private fun root(): File = File(AppContext.get().filesDir, "text_studio").apply { mkdirs() }
    private fun projectsDir(): File = File(root(), "projects").apply { mkdirs() }
    fun stickersDir(): File = File(root(), "stickers").apply { mkdirs() }
    fun fontsDir(): File = File(root(), "fonts").apply { mkdirs() }

    // ------------------------------------------------------------- projects

    fun listProjects(): List<Project> =
        projectsDir().listFiles { f -> f.isDirectory }
            ?.map { dir ->
                val meta = File(dir, "recipe.json")
                var name = dir.name
                var updated = dir.lastModified()
                runCatching {
                    val json = JSONObject(meta.readText())
                    name = json.optString("name", name)
                    updated = json.optLong("updatedAt", updated)
                }
                Project(dir.name, name, updated)
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()

    fun saveProject(id: String?, name: String, recipe: JSONObject, thumb: Bitmap): String {
        val dir = File(projectsDir(), id ?: "p_${System.currentTimeMillis()}")
        dir.mkdirs()
        recipe.put("name", name)
        recipe.put("updatedAt", System.currentTimeMillis())
        File(dir, "recipe.json").writeText(recipe.toString())
        File(dir, "thumb.jpg").outputStream().use { os ->
            val scaled = if (maxOf(thumb.width, thumb.height) > 320) {
                val s = 320f / maxOf(thumb.width, thumb.height)
                Bitmap.createScaledBitmap(thumb, (thumb.width * s).toInt(), (thumb.height * s).toInt(), true)
            } else {
                thumb
            }
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, os)
            if (scaled !== thumb) scaled.recycle()
        }
        return dir.name
    }

    fun loadRecipe(id: String): JSONObject? = runCatching {
        JSONObject(File(File(projectsDir(), id), "recipe.json").readText())
    }.getOrNull()

    fun renameProject(id: String, name: String) {
        val meta = File(File(projectsDir(), id), "recipe.json")
        runCatching {
            val json = JSONObject(meta.readText())
            json.put("name", name)
            meta.writeText(json.toString())
        }
    }

    fun duplicateProject(id: String): String? {
        val src = File(projectsDir(), id)
        if (!src.isDirectory) return null
        val dest = File(projectsDir(), "p_${System.currentTimeMillis()}")
        src.copyRecursively(dest, overwrite = true)
        return dest.name
    }

    fun deleteProject(id: String) {
        File(projectsDir(), id).deleteRecursively()
    }

    // ------------------------------------------------------- saved images

    fun listStickers(): List<File> =
        stickersDir().listFiles { f -> f.isFile && f.extension == "png" }?.sortedBy { it.name } ?: emptyList()

    fun importSticker(uri: Uri): File? {
        val f = File(stickersDir(), "s_${System.currentTimeMillis()}.png")
        return runCatching {
            AppContext.get().contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
            if (f.length() > 0) f else null
        }.getOrNull()
    }

    fun deleteSticker(f: File) {
        f.delete()
        TextStudioRenderer.imageFor(f.absolutePath, 32)?.recycle()
    }

    // ------------------------------------------------------------- fonts

    fun listFonts(): List<File> =
        fontsDir().listFiles { f -> f.isFile && (f.extension == "ttf" || f.extension == "otf") }
            ?.sortedBy { it.name } ?: emptyList()

    fun importFont(uri: Uri, displayName: String): File? {
        val ext = if (displayName.contains(".otf", true)) "otf" else "ttf"
        val f = File(fontsDir(), "f_${System.currentTimeMillis()}.$ext")
        return runCatching {
            AppContext.get().contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
            if (f.length() > 0) f else null
        }.getOrNull()
    }

    // ------------------------------------------------------------ styles

    private val stylesPrefs get() = AppContext.get().getSharedPreferences("text_studio_styles", 0)

    data class Style(val name: String, val payload: JSONObject)

    fun listStyles(): List<Style> = runCatching {
        val arr = JSONArray(stylesPrefs.getString("styles", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Style(o.optString("name"), o.optJSONObject("payload") ?: JSONObject())
        }
    }.getOrDefault(emptyList())

    fun saveStyle(name: String, payload: JSONObject) {
        val arr = JSONArray(stylesPrefs.getString("styles", "[]"))
        val o = JSONObject().put("name", name).put("payload", payload)
        arr.put(o)
        stylesPrefs.edit().putString("styles", arr.toString()).apply()
    }

    fun deleteStyle(name: String) {
        val arr = JSONArray(stylesPrefs.getString("styles", "[]"))
        val out = JSONArray()
        (0 until arr.length()).forEach { i ->
            val o = arr.optJSONObject(i) ?: return@forEach
            if (o.optString("name") != name) out.put(o)
        }
        stylesPrefs.edit().putString("styles", out.toString()).apply()
    }
}

// ===========================================================================
// Text Studio screen.
// ===========================================================================

/** Payload keys edited by the studio engines. */
private val ENGINE_KEYS = listOf(
    "shadow", "shadowBlur", "shadowDx", "shadowDy", "shadowColor", "shadowOpacity",
    "bend", "stroke", "strokeColor", "strokeJoin",
    "d3", "d3Depth", "d3TiltX", "d3TiltY", "d3Color",
    "letterSpacing", "lineHeight", "opacity", "gradient", "grad1", "grad2", "size",
)

private val STANDARD_PRESETS: List<Pair<String, JSONObject>> = listOf(
    "Headline" to JSONObject()
        .put("font", "sans-serif-black").put("size", 0.16).put("color", "#FFFFFF")
        .put("stroke", 0.004).put("strokeColor", "#000000")
        .put("shadow", true).put("shadowBlur", 0.05).put("shadowOpacity", 0.6),
    "Elegant" to JSONObject()
        .put("font", "serif").put("size", 0.09).put("color", "#F5E6C8")
        .put("letterSpacing", 0.12).put("shadow", true).put("shadowBlur", 0.08).put("shadowOpacity", 0.45),
    "Neon" to JSONObject()
        .put("font", "sans-serif").put("size", 0.11).put("color", "#4FC3F7")
        .put("shadow", true).put("shadowBlur", 0.18).put("shadowDx", 0.0).put("shadowDy", 0.0)
        .put("shadowColor", "#4FC3F7").put("shadowOpacity", 0.9),
    "Poster" to JSONObject()
        .put("font", "sans-serif-black").put("size", 0.14).put("gradient", true)
        .put("grad1", "#F7971E").put("grad2", "#E5397E").put("stroke", 0.003),
    "Arc Script" to JSONObject()
        .put("font", "cursive").put("size", 0.10).put("bend", 45.0)
        .put("color", "#B388FF").put("shadow", true).put("shadowBlur", 0.06),
    "Stamp" to JSONObject()
        .put("font", "monospace").put("size", 0.07).put("color", "#FFFFFF")
        .put("stroke", 0.006).put("strokeColor", "#FFFFFF").put("opacity", 0.85),
)

@Composable
fun TextStudioScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()

    // ------- layer state
    val selectedId = remember { mutableStateOf<Long?>(null) }
    val draftPayload = remember { mutableStateOf(JSONObject().put("text", "Your text")) }
    val studioUndo = remember { mutableStateOf(listOf<List<OverlayItem>>()) }

    // ------- canvas composition
    val studioBmp = remember { mutableStateOf<Bitmap?>(null) }
    val composeTick = remember { mutableIntStateOf(0) }
    var composeJob by remember { mutableStateOf<Job?>(null) }

    // ------- background selector state
    val bgMode = remember { mutableStateOf("photo") } // photo|color|wheel|checker|gradient|gallery
    val bgColor = remember { mutableStateOf("#101010") }
    val wheelH = remember { mutableFloatStateOf(0.08f) }
    val wheelS = remember { mutableFloatStateOf(0.65f) }
    val wheelB = remember { mutableFloatStateOf(0.95f) }
    val gradientIdx = remember { mutableIntStateOf(0) }
    val bgBitmap = remember { mutableStateOf<Bitmap?>(null) }
    val recentUris = remember { mutableStateOf(listOf<String>()) }

    // ------- sheet UI state
    val inputText = remember { mutableStateOf("Your text") }
    val fontKey = remember { mutableStateOf("sans-serif") }
    val customFonts = remember { mutableStateOf(listOf<File>()) }
    val styleTab = remember { mutableStateOf("standard") }
    val myStyles = remember { mutableStateOf(TextStudioStore.listStyles()) }
    val stickers = remember { mutableStateOf(TextStudioStore.listStickers()) }
    val projects = remember { mutableStateOf(TextStudioStore.listProjects()) }
    val showSeeAll = remember { mutableStateOf(false) }
    val showSaveStyle = remember { mutableStateOf(false) }
    val saving = remember { mutableStateOf(false) }
    val savedMsg = remember { mutableStateOf("") }
    val pendingRecipe = remember { mutableStateOf<JSONObject?>(null) }

    // ------- pickers
    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val bmp = withContext(Dispatchers.IO) { PicxelRustBridge.decodeUri(uri, 1600) }
            if (bmp != null) {
                bgBitmap.value?.recycle()
                bgBitmap.value = bmp
                bgMode.value = "gallery"
            }
        }
    }
    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val f = TextStudioStore.importSticker(uri)
            if (f != null) {
                stickers.value = TextStudioStore.listStickers()
                val item = OverlayItem(
                    id = EditorViewModel.newOverlayId(), kind = "sticker",
                    payload = JSONObject().put("path", f.absolutePath).put("size", 0.25).toString(),
                )
                vm.addOverlay(item)
                selectedId.value = item.id
                composeTick.value++
            }
        }
    }
    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val name = AppContext.get().contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else "font.ttf"
            } ?: "font.ttf"
            TextStudioStore.importFont(uri, name)?.let {
                customFonts.value = TextStudioStore.listFonts()
                fontKey.value = "path:${it.absolutePath}"
            }
        }
    }

    // ------- helpers
    // Local computed property with a custom getter is not allowed in a
    // composable body — use a local function so every call site re-resolves
    // the selected overlay at invocation time.
    fun selectedOverlay(): OverlayItem? = vm.overlays.firstOrNull { it.id == selectedId.value }

    fun currentPayload(): JSONObject {
        val s = selectedOverlay()
        return if (s != null) JSONObject(s.payload) else draftPayload.value
    }

    fun pushUndo() {
        // snapshot stack: append the CURRENT overlay list as ONE entry
        studioUndo.value = (studioUndo.value + listOf(vm.overlays.toList())).takeLast(15)
    }

    fun mutatePayload(edit: (JSONObject) -> Unit) {
        val p = currentPayload()
        edit(p)
        val s = selectedOverlay()
        if (s != null) vm.updateOverlay(s.copy(payload = p.toString())) else draftPayload.value = p
        composeTick.value++
    }

    fun setFont(key: String) {
        fontKey.value = key
        mutatePayload { p ->
            if (key.startsWith("path:")) {
                p.put("fontPath", key.removePrefix("path:")).put("font", "sans-serif")
            } else {
                p.put("font", key).put("fontPath", "")
            }
        }
    }

    // ------- canvas composition (debounced)
    fun composeStudio() {
        val base = vm.proxy.value ?: return
        composeJob?.cancel()
        composeJob = scope.launch(Dispatchers.Default) {
            delay(60)
            val out = base.copy(Bitmap.Config.ARGB_8888, true)
            val c = Canvas(out)
            val w = out.width.toFloat()
            val h = out.height.toFloat()
            when (bgMode.value) {
                "photo" -> { /* base already holds the photo */ }
                "color" -> c.drawColor(Color.parseColor(bgColor.value))
                "wheel" -> c.drawColor(
                    android.graphics.Color.HSVToColor(
                        floatArrayOf(wheelH.value * 360f, wheelS.value, wheelB.value),
                    ),
                )
                "checker" -> {
                    val cell = 24f
                    var y = 0f
                    while (y < h) {
                        var x = 0f
                        while (x < w) {
                            val dark = ((x / cell).toInt() + (y / cell).toInt()) % 2 == 0
                            c.drawRect(x, y, min(x + cell, w), min(y + cell, h), Paint().apply {
                                color = if (dark) 0xFF2A2A2A.toInt() else 0xFF3C3C3C.toInt()
                            })
                            x += cell
                        }
                        y += cell
                    }
                }
                "gradient" -> {
                    val pairs = listOf(
                        intArrayOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()),
                        intArrayOf(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),
                        intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt()),
                        intArrayOf(0xFFEE0979.toInt(), 0xFFFF6A00.toInt()),
                        intArrayOf(0xFF396AFC.toInt(), 0xFF2948FF.toInt()),
                        intArrayOf(0xFF232526.toInt(), 0xFF414345.toInt()),
                    )
                    val p = pairs[gradientIdx.value % pairs.size]
                    c.drawRect(0f, 0f, w, h, Paint().apply {
                        shader = LinearGradient(0f, 0f, w, h, p[0], p[1], Shader.TileMode.CLAMP)
                    })
                }
                "gallery" -> {
                    val pb = bgBitmap.value
                    if (pb != null && !pb.isRecycled) {
                        val s = maxOf(w / pb.width, h / pb.height)
                        val dw = pb.width * s
                        val dh = pb.height * s
                        c.drawBitmap(
                            pb, null,
                            android.graphics.RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
                            Paint(Paint.FILTER_BITMAP_FLAG),
                        )
                    }
                }
            }
            vm.drawOverlays(c, vm.overlays, out.width, out.height)
            val old = studioBmp.value
            studioBmp.value = out
            old?.recycle()
        }
    }

    LaunchedEffect(
        composeTick.value, vm.overlays.size, bgMode.value, bgColor.value,
        wheelH.value, wheelS.value, wheelB.value, gradientIdx.value, bgBitmap.value,
    ) { composeStudio() }

    // selection changes must repaint selection marker too
    LaunchedEffect(selectedId.value, vm.overlays.toList()) { composeStudio() }

    // ------- recent gallery photos
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val list = mutableListOf<String>()
            val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED)
            AppContext.get().contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (c.moveToNext() && list.size < 8) {
                    list.add(Uri.withAppendedPath(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol).toString(),
                    ).toString())
                }
            }
            recentUris.value = list
            customFonts.value = TextStudioStore.listFonts()
        }
    }

    // ------- reopen a saved project (waits for vm proxy, then restores layers)
    LaunchedEffect(pendingRecipe.value) {
        val recipe = pendingRecipe.value ?: return@LaunchedEffect
        // wait until the image is decoded
        var waited = 0
        while (vm.proxy.value == null && waited < 8000) {
            delay(100); waited += 100
        }
        if (vm.proxy.value == null) return@LaunchedEffect
        val layers = recipe.optJSONArray("layers") ?: JSONArray()
        pushUndo()
        vm.overlays.clear()
        for (i in 0 until layers.length()) {
            val o = layers.optJSONObject(i) ?: continue
            vm.overlays.add(
                OverlayItem(
                    id = EditorViewModel.newOverlayId(),
                    kind = o.optString("kind", "text"),
                    payload = o.optString("payload", "{}"),
                    cx = o.optDouble("cx", 0.5).toFloat(),
                    cy = o.optDouble("cy", 0.5).toFloat(),
                    scale = o.optDouble("scale", 1.0).toFloat(),
                    rotation = o.optDouble("rotation", 0.0).toFloat(),
                ),
            )
        }
        val bg = recipe.optJSONObject("bg")
        if (bg != null) {
            bgMode.value = bg.optString("mode", "photo")
            bgColor.value = bg.optString("color", bgColor.value)
            gradientIdx.value = bg.optInt("gradient", 0)
            wheelH.value = bg.optDouble("wheelH", 0.0).toFloat()
            wheelS.value = bg.optDouble("wheelS", 0.0).toFloat()
            wheelB.value = bg.optDouble("wheelB", 1.0).toFloat()
        }
        pendingRecipe.value = null
        composeTick.value++
    }

    // ------- autosave (debounced 1.5s)
    var autosaveJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(composeTick.value, vm.overlays.size) {
        autosaveJob?.cancel()
        autosaveJob = launch {
            delay(1500)
            if (saving.value) return@launch
            withContext(Dispatchers.IO) {
                val base = vm.proxy.value ?: return@withContext
                val bmp = studioBmp.value ?: return@withContext
                val recipe = JSONObject()
                    .put("uri", vm.sourceUriString() ?: "")
                    .put("bg", JSONObject()
                        .put("mode", bgMode.value)
                        .put("color", bgColor.value)
                        .put("gradient", gradientIdx.value)
                        .put("wheelH", wheelH.value.toDouble())
                        .put("wheelS", wheelS.value.toDouble())
                        .put("wheelB", wheelB.value.toDouble()))
                val arr = JSONArray()
                vm.overlays.forEach { o ->
                    arr.put(JSONObject()
                        .put("kind", o.kind)
                        .put("payload", o.payload)
                        .put("cx", o.cx.toDouble())
                        .put("cy", o.cy.toDouble())
                        .put("scale", o.scale.toDouble())
                        .put("rotation", o.rotation.toDouble()))
                }
                recipe.put("layers", arr)
                TextStudioStore.saveProject("autosave", "Autosaved", recipe, bmp)
                projects.value = TextStudioStore.listProjects()
            }
        }
    }

    // ================================================================= body
    Box(Modifier.fillMaxSize().background(PicxelColors.Background)) {
        Column(Modifier.fillMaxSize()) {
            // ------------------------------------------------- top bar
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = PicxelColors.TextPrimary)
                }
                Text("Text Studio", color = PicxelColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    val last = studioUndo.value.lastOrNull()
                    if (last != null) {
                        pushUndo()
                        vm.overlays.clear()
                        vm.overlays.addAll(last)
                        studioUndo.value = studioUndo.value.dropLast(1)
                        composeTick.value++
                    }
                }, enabled = studioUndo.value.isNotEmpty()) {
                    Icon(Icons.Filled.Undo, contentDescription = "Undo", tint = PicxelColors.TextPrimary)
                }
                IconButton(onClick = {
                    saving.value = true
                    scope.launch {
                        applyBackgroundAsLayer(
                            vm,
                            bgMode.value,
                            bgBitmap.value,
                            bgColor.value,
                            gradientIdx.value,
                            wheelH.value,
                            wheelS.value,
                            wheelB.value,
                        )
                        saving.value = false
                        onClose()
                    }
                }, enabled = vm.proxy.value != null && !saving.value) {
                    if (saving.value) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = PicxelColors.Accent)
                    } else {
                        Icon(Icons.Filled.Check, contentDescription = "Done", tint = PicxelColors.Ok)
                    }
                }
            }

            // ------------------------------------------------- canvas
            Box(
                Modifier.weight(1f).fillMaxWidth().background(PicxelColors.Canvas),
                contentAlignment = Alignment.Center,
            ) {
                StudioCanvas(
                    bitmap = studioBmp.value,
                    selected = selectedOverlay(),
                    onSelect = { nx, ny ->
                        val hit = vm.selectOverlay(nx, ny)
                        selectedId.value = hit?.id
                        if (hit != null && hit.kind == "text") {
                            val p = JSONObject(hit.payload)
                            inputText.value = p.optString("text", inputText.value)
                            val f = p.optString("fontPath", "")
                            fontKey.value = if (f.isNotBlank()) "path:$f" else p.optString("font", "sans-serif")
                        }
                        composeTick.value++
                    },
                    onTransform = { dnx, dny, zoom, rotDeg ->
                        val s = selectedOverlay() ?: return@StudioCanvas
                        vm.updateOverlay(
                            s.copy(
                                cx = (s.cx + dnx).coerceIn(-0.2f, 1.2f),
                                cy = (s.cy + dny).coerceIn(-0.2f, 1.2f),
                                scale = (s.scale * zoom).coerceIn(0.1f, 6f),
                                rotation = s.rotation + rotDeg,
                            ),
                        )
                        composeTick.value++
                    },
                    onCanvasTransform = { panX, panY, zoom ->
                        // no canvas pan/zoom in studio: keep the layout stable
                    },
                )
                if (vm.busy.value) {
                    CircularProgressIndicator(color = PicxelColors.Accent, modifier = Modifier.size(32.dp))
                }
            }

            // ------------------------------------------------- bottom sheet
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(PicxelColors.Panel)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState())
                    .height(330.dp),
            ) {
                // text input + add
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = inputText.value,
                        onValueChange = {
                            inputText.value = it
                            if (selectedOverlay()?.kind == "text") {
                                mutatePayload { p -> p.put("text", it) }
                            }
                        },
                        label = { Text("Text") },
                        modifier = Modifier.weight(1f),
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = PicxelColors.TextPrimary),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val payload = JSONObject(draftPayload.value.toString())
                        payload.put("text", inputText.value)
                        val fp = fontPayload(fontKey.value)
                        fp.keys().forEach { k -> payload.put(k, fp.get(k)) }
                        val item = OverlayItem(
                            id = EditorViewModel.newOverlayId(), kind = "text",
                            payload = payload.toString(), cx = 0.5f, cy = 0.42f,
                        )
                        pushUndo()
                        vm.addOverlay(item)
                        selectedId.value = item.id
                        composeTick.value++
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                        Text("Add")
                    }
                }
                Spacer(Modifier.height(6.dp))

                // fonts
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "sans-serif", "sans-serif-light", "sans-serif-black",
                        "sans-serif-medium", "sans-serif-condensed", "serif", "monospace", "cursive",
                    ).forEach { f ->
                        FilterChip(
                            selected = fontKey.value == f,
                            onClick = { setFont(f) },
                            label = { Text(f.removePrefix("sans-serif-").ifEmpty { "sans" }, fontSize = 10.sp) },
                        )
                    }
                    customFonts.value.forEach { f ->
                        FilterChip(
                            selected = fontKey.value == "path:${f.absolutePath}",
                            onClick = { setFont("path:${f.absolutePath}") },
                            label = { Text(f.nameWithoutExtension.take(12), fontSize = 10.sp) },
                        )
                    }
                    FilterChip(selected = false, onClick = {
                        fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*"))
                    }, label = { Text("+ Import font", fontSize = 10.sp) })
                }
                Spacer(Modifier.height(6.dp))

                // style tabs
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = styleTab.value == "standard",
                        onClick = { styleTab.value = "standard" },
                        label = { Text("Standard") },
                    )
                    FilterChip(
                        selected = styleTab.value == "mine",
                        onClick = { styleTab.value = "mine" },
                        label = { Text("My Styles") },
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSaveStyle.value = true }, enabled = true) {
                        Text("Save style", fontSize = 11.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (styleTab.value == "standard") {
                        STANDARD_PRESETS.forEach { (name, preset) ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    mutatePayload { p ->
                                        preset.keys().forEach { k -> p.put(k, preset.get(k)) }
                                    }
                                    if (preset.optString("font").isNotEmpty()) {
                                        fontKey.value = preset.optString("font")
                                    }
                                },
                                label = { Text(name, fontSize = 11.sp) },
                            )
                        }
                    } else {
                        myStyles.value.forEach { style ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    mutatePayload { p ->
                                        style.payload.keys().forEach { k -> p.put(k, style.payload.get(k)) }
                                    }
                                },
                                label = { Text(style.name, fontSize = 11.sp) },
                            )
                        }
                        if (myStyles.value.isEmpty()) {
                            Text(
                                "No saved styles yet — tweak a layer, then Save style.",
                                color = PicxelColors.TextSecondary, fontSize = 10.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))

                // ---- engines
                EngineSection("Shadow") {
                    val p = currentPayload()
                    ToggleRow("Enable shadow", p.optBoolean("shadow", false)) { v -> mutatePayload { it.put("shadow", v) } }
                    SliderCell("Blur", p.optDouble("shadowBlur", 0.12), 0f..0.3f) { v -> mutatePayload { it.put("shadowBlur", v) } }
                    SliderCell("Offset X", p.optDouble("shadowDx", 0.03), -0.15f..0.15f) { v -> mutatePayload { it.put("shadowDx", v) } }
                    SliderCell("Offset Y", p.optDouble("shadowDy", 0.05), -0.15f..0.15f) { v -> mutatePayload { it.put("shadowDy", v) } }
                    SliderCell("Opacity", p.optDouble("shadowOpacity", 0.7), 0f..1f) { v -> mutatePayload { it.put("shadowOpacity", v) } }
                    ColorRow("Shadow color", p.optString("shadowColor", "#000000")) { v -> mutatePayload { it.put("shadowColor", v) } }
                }
                EngineSection("Bend") {
                    val p = currentPayload()
                    SliderCell(
                        "Arc radius",
                        p.optDouble("bend", 0.0),
                        -180f..180f,
                        valueText = "%.0f°".format(p.optDouble("bend", 0.0)),
                    ) { v -> mutatePayload { it.put("bend", v) } }
                }
                EngineSection("Stroke") {
                    val p = currentPayload()
                    SliderCell("Width", p.optDouble("stroke", 0.0), 0f..0.03f) { v -> mutatePayload { it.put("stroke", v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("round", "miter", "bevel").forEach { j ->
                            FilterChip(
                                selected = p.optString("strokeJoin", "round") == j,
                                onClick = { mutatePayload { it.put("strokeJoin", j) } },
                                label = { Text(j, fontSize = 10.sp) },
                            )
                        }
                    }
                    ColorRow("Stroke color", p.optString("strokeColor", "#000000")) { v -> mutatePayload { it.put("strokeColor", v) } }
                }
                EngineSection("3D") {
                    val p = currentPayload()
                    ToggleRow("Enable 3D", p.optBoolean("d3", false)) { v -> mutatePayload { it.put("d3", v) } }
                    SliderCell("Depth", p.optDouble("d3Depth", 0.05), 0f..0.18f) { v -> mutatePayload { it.put("d3Depth", v) } }
                    SliderCell("Tilt X", p.optDouble("d3TiltX", 0.0), -80f..80f) { v -> mutatePayload { it.put("d3TiltX", v) } }
                    SliderCell("Tilt Y", p.optDouble("d3TiltY", 0.0), -80f..80f) { v -> mutatePayload { it.put("d3TiltY", v) } }
                    ColorRow("Depth shading", p.optString("d3Color", "#1A1A1A")) { v -> mutatePayload { it.put("d3Color", v) } }
                }
                EngineSection("Typography") {
                    val p = currentPayload()
                    SliderCell("Size", p.optDouble("size", 0.08), 0.02f..0.30f, valueText = "%.0f%%".format(p.optDouble("size", 0.08) * 100)) { v -> mutatePayload { it.put("size", v) } }
                    SliderCell("Letter spacing", p.optDouble("letterSpacing", 0.0), -0.05f..0.35f) { v -> mutatePayload { it.put("letterSpacing", v) } }
                    SliderCell("Line height", p.optDouble("lineHeight", 1.0), 0.8f..2.2f) { v -> mutatePayload { it.put("lineHeight", v) } }
                    SliderCell("Opacity", p.optDouble("opacity", 1.0), 0.05f..1f) { v -> mutatePayload { it.put("opacity", v) } }
                    ToggleRow("Gradient fill", p.optBoolean("gradient", false)) { v -> mutatePayload { it.put("gradient", v) } }
                    ColorRow("Color", p.optString("color", "#FFFFFF")) { v -> mutatePayload { it.put("color", v) } }
                    ColorRow("Gradient start", p.optString("grad1", "#FFFFFF")) { v -> mutatePayload { it.put("grad1", v) } }
                    ColorRow("Gradient end", p.optString("grad2", PicxelColors.AccentHex)) { v -> mutatePayload { it.put("grad2", v) } }
                }
                Spacer(Modifier.height(8.dp))

                // ---- background selector
                Text("Background", color = PicxelColors.TextPrimary, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("photo", "wheel", "checker", "color", "gradient", "gallery").forEach { m ->
                        FilterChip(
                            selected = bgMode.value == m,
                            onClick = {
                                bgMode.value = m
                                if (m == "gallery" && bgBitmap.value == null) {
                                    bgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                            },
                            label = {
                                Text(
                                    when (m) {
                                        "photo" -> "Photo"
                                        "wheel" -> "Color wheel"
                                        "checker" -> "Transparent"
                                        "color" -> "Solid"
                                        "gradient" -> "Gradients"
                                        else -> "Gallery"
                                    },
                                    fontSize = 10.sp,
                                )
                            },
                        )
                    }
                }
                when (bgMode.value) {
                    "wheel" -> {
                        SliderCell("Hue", wheelH.value.toDouble(), 0f..1f) { wheelH.value = it; composeTick.value++ }
                        SliderCell("Saturation", wheelS.value.toDouble(), 0f..1f) { wheelS.value = it; composeTick.value++ }
                        SliderCell("Brightness", wheelB.value.toDouble(), 0f..1f) { wheelB.value = it; composeTick.value++ }
                    }
                    "color" -> {
                        Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("#FFFFFF", "#000000", "#101010", "#F5F5F5", "#1A237E", "#B71C1C", "#E8F5E9", "#FFF3E0", "#4FC3F7", "#E5397E")
                                .forEach { col ->
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(parseColorSafe(col))
                                            .border(
                                                width = if (bgColor.value == col) 2.dp else 1.dp,
                                                color = if (bgColor.value == col) PicxelColors.Accent else PicxelColors.Divider,
                                                shape = RoundedCornerShape(14.dp),
                                            )
                                            .clickable { bgColor.value = col; composeTick.value++ },
                                    )
                                }
                        }
                    }
                    "gradient" -> {
                        Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (0..5).forEach { g ->
                                FilterChip(
                                    selected = gradientIdx.value == g,
                                    onClick = { gradientIdx.value = g; composeTick.value++ },
                                    label = { Text("Style ${g + 1}", fontSize = 10.sp) },
                                )
                            }
                        }
                    }
                    "gallery" -> {
                        Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            recentUris.value.forEach { u ->
                                val thumb = remember(u) { PicxelRustBridge.decodeUri(Uri.parse(u), 160) }
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = "Recent photo",
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                scope.launch(Dispatchers.IO) {
                                                    val full = PicxelRustBridge.decodeUri(Uri.parse(u), 1600)
                                                    if (full != null) {
                                                        bgBitmap.value?.recycle()
                                                        bgBitmap.value = full
                                                        bgMode.value = "gallery"
                                                        composeTick.value++
                                                    }
                                                }
                                            },
                                    )
                                }
                            }
                            FilterChip(selected = false, onClick = {
                                bgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }, label = { Text("+ Pick", fontSize = 10.sp) })
                        }
                    }
                    else -> {}
                }
                Spacer(Modifier.height(8.dp))

                // ---- saved images tray
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Saved images", color = PicxelColors.TextPrimary, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("Import", fontSize = 11.sp) }
                }
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stickers.value.forEach { f ->
                        val bmp = remember(f.absolutePath) { TextStudioRenderer.imageFor(f.absolutePath, 96) }
                        Box {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Saved image",
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            pushUndo()
                                            val item = OverlayItem(
                                                id = EditorViewModel.newOverlayId(), kind = "sticker",
                                                payload = JSONObject().put("path", f.absolutePath).put("size", 0.25).toString(),
                                            )
                                            vm.addOverlay(item)
                                            selectedId.value = item.id
                                            composeTick.value++
                                        },
                                )
                            }
                            Text(
                                "×",
                                color = PicxelColors.TextPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .background(PicxelColors.Danger, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 4.dp)
                                    .clickable {
                                        TextStudioStore.deleteSticker(f)
                                        stickers.value = TextStudioStore.listStickers()
                                    },
                            )
                        }
                    }
                    if (stickers.value.isEmpty()) {
                        Text("Import PNG logos to drop them onto the canvas anytime.", color = PicxelColors.TextSecondary, fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))

                // ---- projects (Autosaved + See All)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Projects", color = PicxelColors.TextPrimary, fontSize = 12.sp)
                    Text("  Autosaved", color = PicxelColors.TextSecondary, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSeeAll.value = true }) { Text("See all", fontSize = 11.sp) }
                }
                Row(Modifier.fillMaxWidth().horizontalScrollRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    projects.value.take(6).forEach { proj ->
                        val recipe = remember(proj.id) { TextStudioStore.loadRecipe(proj.id) }
                        val thumb = remember(proj.id) {
                            recipe?.let { r ->
                                runCatching { BitmapFactory.decodeFile(File(File(AppContext.get().filesDir, "text_studio/projects"), "${proj.id}/thumb.jpg").absolutePath) }.getOrNull()
                            }
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            Column(
                                Modifier
                                    .width(72.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PicxelColors.PanelRaised)
                                    .clickable {
                                        val uri = recipe?.optString("uri") ?: ""
                                        if (uri.isNotBlank()) {
                                            pendingRecipe.value = recipe
                                            vm.load(Uri.parse(uri))
                                        }
                                    }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (thumb != null) {
                                    Image(bitmap = thumb.asImageBitmap(), contentDescription = null, modifier = Modifier.size(64.dp))
                                } else {
                                    Box(Modifier.size(64.dp).background(PicxelColors.Canvas))
                                }
                                Text(proj.name.take(10), fontSize = 9.sp, color = PicxelColors.TextPrimary, maxLines = 1)
                                Text(
                                    SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(proj.updatedAt)),
                                    fontSize = 8.sp, color = PicxelColors.TextSecondary,
                                )
                            }
                            IconButton(onClick = { menu = true }, modifier = Modifier.align(Alignment.TopEnd).size(20.dp)) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Project menu", tint = PicxelColors.TextSecondary, modifier = Modifier.size(14.dp))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; showRenameFor.value = proj.id })
                                DropdownMenuItem(text = { Text("Duplicate") }, onClick = {
                                    menu = false
                                    TextStudioStore.duplicateProject(proj.id)
                                    projects.value = TextStudioStore.listProjects()
                                })
                                DropdownMenuItem(text = { Text("Delete", color = PicxelColors.Danger) }, onClick = {
                                    menu = false
                                    TextStudioStore.deleteProject(proj.id)
                                    projects.value = TextStudioStore.listProjects()
                                })
                            }
                        }
                    }
                    if (projects.value.isEmpty()) {
                        Text("Edits autosave here as re-editable projects.", color = PicxelColors.TextSecondary, fontSize = 10.sp)
                    }
                }
            }
        }

        // See-all projects dialog
        if (showSeeAll.value) {
            AlertDialog(
                onDismissRequest = { showSeeAll.value = false },
                title = { Text("All projects") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        TextStudioStore.listProjects().forEach { proj ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${proj.name} — ${SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(proj.updatedAt))}",
                                    modifier = Modifier.weight(1f),
                                    fontSize = 12.sp,
                                    color = PicxelColors.TextPrimary,
                                )
                                TextButton(onClick = {
                                    showSeeAll.value = false
                                    val recipe = TextStudioStore.loadRecipe(proj.id)
                                    val uri = recipe?.optString("uri") ?: ""
                                    if (uri.isNotBlank()) {
                                        pendingRecipe.value = recipe
                                        vm.load(Uri.parse(uri))
                                    }
                                }) { Text("Open") }
                                TextButton(onClick = {
                                    TextStudioStore.deleteProject(proj.id)
                                    projects.value = TextStudioStore.listProjects()
                                }) { Text("Delete", color = PicxelColors.Danger) }
                            }
                        }
                        if (TextStudioStore.listProjects().isEmpty()) Text("No projects yet.")
                    }
                },
                confirmButton = { TextButton(onClick = { showSeeAll.value = false }) { Text("Close") } },
            )
        }

        // rename dialog
        if (showRenameFor.value.isNotBlank()) {
            val newName = remember(showRenameFor.value) { mutableStateOf(TextStudioStore.listProjects().firstOrNull { it.id == showRenameFor.value }?.name ?: "") }
            AlertDialog(
                onDismissRequest = { showRenameFor.value = "" },
                title = { Text("Rename project") },
                text = {
                    OutlinedTextField(value = newName.value, onValueChange = { newName.value = it }, label = { Text("Name") })
                },
                confirmButton = {
                    TextButton(onClick = {
                        TextStudioStore.renameProject(showRenameFor.value, newName.value)
                        projects.value = TextStudioStore.listProjects()
                        showRenameFor.value = ""
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showRenameFor.value = "" }) { Text("Cancel") } },
            )
        }

        // save style dialog
        if (showSaveStyle.value) {
            val styleName = remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showSaveStyle.value = false },
                title = { Text("Save current style") },
                text = {
                    Column {
                        Text("Saves the selected layer's (or draft's) full style as a reusable preset.", fontSize = 11.sp, color = PicxelColors.TextSecondary)
                        OutlinedTextField(value = styleName.value, onValueChange = { styleName.value = it }, label = { Text("Style name") })
                    }
                },
                confirmButton = {
                    TextButton(enabled = styleName.value.isNotBlank(), onClick = {
                        TextStudioStore.saveStyle(styleName.value.trim(), currentPayload())
                        myStyles.value = TextStudioStore.listStyles()
                        styleTab.value = "mine"
                        showSaveStyle.value = false
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showSaveStyle.value = false }) { Text("Cancel") } },
            )
        }
    }
}

// -------------------------------------------------------------- small state

private val showRenameFor = mutableStateOf("")

// -------------------------------------------------------------- composable helpers

@Composable
private fun StudioCanvas(
    bitmap: Bitmap?,
    selected: OverlayItem?,
    onSelect: (Float, Float) -> Unit,
    onTransform: (dnx: Float, dny: Float, zoom: Float, rotDeg: Float) -> Unit,
    onCanvasTransform: (panX: Float, panY: Float, zoom: Float) -> Unit,
) {
    var canvasW by remember { mutableIntStateOf(1) }
    var canvasH by remember { mutableIntStateOf(1) }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { canvasW = it.width; canvasH = it.height }
            .pointerInput(bitmap, onSelect) {
                detectTapGestures { pos ->
                    bitmap ?: return@detectTapGestures
                    val g = geometry(bitmap, canvasW, canvasH)
                    onSelect(
                        ((pos.x - g[0]) / g[2]).coerceIn(0f, 1f),
                        ((pos.y - g[1]) / g[3]).coerceIn(0f, 1f),
                    )
                }
            }
            .pointerInput(bitmap, onTransform) {
                detectTransformGestures { centroid, pan, zoom, rotation ->
                    bitmap ?: return@detectTransformGestures
                    val g = geometry(bitmap, canvasW, canvasH)
                    val dnx = pan.x / g[2].coerceAtLeast(1f)
                    val dny = pan.y / g[3].coerceAtLeast(1f)
                    if (zoom != 1f || rotation != 0f) {
                        onTransform(dnx, dny, zoom, rotation)
                    } else {
                        onTransform(dnx, dny, 1f, 0f)
                    }
                    onCanvasTransform(pan.x, pan.y, zoom)
                }
            },
    ) {
        if (bitmap != null) {
            val g = geometry(bitmap, canvasW, canvasH)
            val wDp = with(LocalDensity.current) { g[2].toDp() }
            val hDp = with(LocalDensity.current) { g[3].toDp() }
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(wDp, hDp),
            )
            selected?.let { s ->
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset { IntOffset((g[0] + s.cx * g[2] - 16f).toInt(), (g[1] + s.cy * g[3] - 16f).toInt()) },
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .border(2.dp, PicxelColors.Accent, RoundedCornerShape(16.dp)),
                    )
                }
            }
        }
    }
}

private fun geometry(bitmap: Bitmap, canvasW: Int, canvasH: Int): FloatArray {
    val s = min(canvasW.toFloat() / bitmap.width, canvasH.toFloat() / bitmap.height)
    val dw = bitmap.width * s
    val dh = bitmap.height * s
    return floatArrayOf((canvasW - dw) / 2f, (canvasH - dh) / 2f, dw, dh)
}

@Composable
private fun Modifier.horizontalScrollRow(): Modifier =
    this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
private fun EngineSection(title: String, content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PicxelColors.PanelRaised)
            .clickable { expanded = !expanded }
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = PicxelColors.TextPrimary, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(if (expanded) "Hide" else "Tune", color = PicxelColors.Accent, fontSize = 11.sp)
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PicxelColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        FilterChip(selected = value, onClick = { onChange(!value) }, label = { Text(if (value) "On" else "Off", fontSize = 10.sp) })
    }
}

@Composable
private fun SliderCell(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Float>,
    valueText: String = "%.2f".format(value),
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, color = PicxelColors.TextSecondary, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            Text(valueText, color = PicxelColors.TextPrimary, fontSize = 10.sp)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it) },
            valueRange = range,
            modifier = Modifier.height(26.dp),
        )
    }
}

@Composable
private fun ColorRow(label: String, current: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = PicxelColors.TextSecondary, fontSize = 10.sp, modifier = Modifier.weight(1f))
        listOf("#FFFFFF", "#000000", "#E5397E", "#B388FF", "#FFD54F", "#4FC3F7", "#66BB6A", "#1A1A1A")
            .forEach { col ->
                Box(
                    Modifier
                        .size(20.dp)
                        .padding(1.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(parseColorSafe(col))
                        .border(
                            width = if (current.equals(col, true)) 2.dp else 0.dp,
                            color = PicxelColors.TextPrimary,
                            shape = RoundedCornerShape(10.dp),
                        )
                        .clickable { onChange(col) },
                )
            }
    }
}

private fun parseColorSafe(hex: String): androidx.compose.ui.graphics.Color =
    runCatching {
        androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(androidx.compose.ui.graphics.Color.White)

private fun fontPayload(key: String): JSONObject =
    if (key.startsWith("path:")) {
        JSONObject().put("fontPath", key.removePrefix("path:")).put("font", "sans-serif")
    } else {
        JSONObject().put("font", key).put("fontPath", "")
    }

/**
 * Commit the chosen studio background as a non-destructive blend layer so the
 * full-resolution export matches the studio canvas exactly.
 */
private suspend fun applyBackgroundAsLayer(
    vm: EditorViewModel,
    mode: String,
    galleryBitmap: Bitmap?,
    colorHex: String,
    gradientIdx: Int,
    wheelH: Float,
    wheelS: Float,
    wheelB: Float,
): Boolean {
    val base = vm.proxy.value ?: return false
    if (mode == "photo") return false
    val w = base.width
    val h = base.height
    val bg = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bg)
    when (mode) {
        "color" -> c.drawColor(Color.parseColor(colorHex))
        "wheel" -> c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(wheelH * 360f, wheelS, wheelB)))
        "checker" -> { /* keep transparency: leave bitmap clear */ }
        "gradient" -> {
            val pairs = listOf(
                intArrayOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()),
                intArrayOf(0xFFF7971E.toInt(), 0xFFFFD200.toInt()),
                intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt()),
                intArrayOf(0xFFEE0979.toInt(), 0xFFFF6A00.toInt()),
                intArrayOf(0xFF396AFC.toInt(), 0xFF2948FF.toInt()),
                intArrayOf(0xFF232526.toInt(), 0xFF414345.toInt()),
            )
            val p = pairs[gradientIdx % pairs.size]
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), p[0], p[1], Shader.TileMode.CLAMP)
            })
        }
        "gallery" -> {
            val pb = galleryBitmap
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
    }
    val idx = vm.putAsset(bg)
    vm.commit(EditOp.BlendLayer(idx, "normal", 1f))
    return true
}
