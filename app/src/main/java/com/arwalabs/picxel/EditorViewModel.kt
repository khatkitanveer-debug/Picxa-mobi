package com.arwalabs.picxel

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// Edit operations. All coordinates are normalized 0..1 against the bitmap
// dimensions at the time the op is applied, so the exact same list replays
// losslessly on the full-resolution original during export.
// ---------------------------------------------------------------------------

sealed class EditOp {
    abstract fun label(): String

    data class Crop(val x: Float, val y: Float, val w: Float, val h: Float) : EditOp() {
        override fun label() = "Crop"
    }
    data class Rotate90(val times: Int) : EditOp() {
        override fun label() = "Rotate"
    }
    data class RotateFine(val degrees: Float) : EditOp() {
        override fun label() = "Straighten"
    }
    data class Flip(val horizontal: Boolean) : EditOp() {
        override fun label() = "Flip"
    }
    data class Resize(val factor: Float) : EditOp() {
        override fun label() = "Resize"
    }
    data class Perspective(val corners: List<List<Float>>) : EditOp() {
        override fun label() = "Perspective"
        fun toJson(w: Int, h: Int): String {
            val sb = StringBuilder("[")
            corners.forEachIndexed { i, c ->
                sb.append('[').append(c[0] * w).append(',').append(c[1] * h).append(']')
                if (i < corners.size - 1) sb.append(',')
            }
            sb.append(']')
            return sb.toString()
        }
    }
    data class FreeCrop(val polygon: List<List<Float>>) : EditOp() {
        override fun label() = "Free Crop"
        fun toJson(w: Int, h: Int): String = pointsToJson(polygon, w, h)
        /** Pixel-space bounding box of the polygon (matches Rust free_crop). */
        fun bbox(w: Int, h: Int): IntArray {
            val minXF = polygon.minOf { it[0] } * w
            val maxXF = polygon.maxOf { it[0] } * w
            val minYF = polygon.minOf { it[1] } * h
            val maxYF = polygon.maxOf { it[1] } * h
            val minX = minXF.toInt().coerceIn(0, w - 1)
            val minY = minYF.toInt().coerceIn(0, h - 1)
            val maxX = ceil(maxXF).toInt().coerceIn(0, w - 1)
            val maxY = ceil(maxYF).toInt().coerceIn(0, h - 1)
            return intArrayOf(minX, minY, maxX, maxY)
        }
    }
    data class ShapeCrop(val shape: String, val json: String) : EditOp() {
        override fun label() = "Shape Crop"
        fun toJson(w: Int, h: Int): String {
            val src = JSONObject(json)
            src.put("cx", src.optDouble("cx", 0.5) * w)
            src.put("cy", src.optDouble("cy", 0.5) * h)
            src.put("rx", src.optDouble("rx", 0.45) * w)
            src.put("ry", src.optDouble("ry", 0.45) * h)
            return src.toString()
        }
    }
    data class Adjust(val json: String) : EditOp() {
        override fun label() = "Adjust"
    }
    data class Effect(val id: String, val strength: Int, val fade: Int, val blend: Int, val angle: Float) : EditOp() {
        override fun label() = "Effect"
    }
    data class Preset(val presetJson: String, val strength: Int, val fade: Int, val blend: Int) : EditOp() {
        override fun label() = "Effect"
    }
    data class Enhance(val strength: Int) : EditOp() {
        override fun label() = "Enhance"
    }
    data class Curves(val master: String, val r: String, val g: String, val b: String) : EditOp() {
        override fun label() = "Curves"
    }
    data class TiltShift(val json: String) : EditOp() {
        override fun label() = "Tilt Shift"
    }
    data class Warp(val json: String) : EditOp() {
        override fun label() = "Stretch"
        /** Scale normalized stroke coordinates to pixel space. */
        fun scaledJson(w: Int, h: Int): String {
            val obj = JSONObject(json)
            val strokes = obj.optJSONArray("strokes") ?: return json
            val minDim = min(w, h)
            for (i in 0 until strokes.length()) {
                val s = strokes.optJSONObject(i) ?: continue
                s.put("cx", s.optDouble("cx", 0.5) * w)
                s.put("cy", s.optDouble("cy", 0.5) * h)
                s.put("dx", s.optDouble("dx", 0.0) * w)
                s.put("dy", s.optDouble("dy", 0.0) * h)
                s.put("radius", s.optDouble("radius", 0.15) * minDim)
            }
            return obj.toString()
        }
    }
    data class CloneStamp(val json: String) : EditOp() {
        override fun label() = "Clone"
        fun scaledJson(w: Int, h: Int): String {
            val obj = JSONObject(json)
            val dabs = obj.optJSONArray("dabs") ?: return json
            val minDim = min(w, h)
            for (i in 0 until dabs.length()) {
                val d = dabs.optJSONObject(i) ?: continue
                d.put("sx", d.optDouble("sx", 0.0) * w)
                d.put("sy", d.optDouble("sy", 0.0) * h)
                d.put("tx", d.optDouble("tx", 0.0) * w)
                d.put("ty", d.optDouble("ty", 0.0) * h)
                d.put("radius", d.optDouble("radius", 0.03) * minDim)
            }
            return obj.toString()
        }
    }
    data class SpotHeal(val x: Float, val y: Float, val radius: Float) : EditOp() {
        override fun label() = "Spot Heal"
    }
    data class Smooth(val strength: Float) : EditOp() {
        override fun label() = "Smooth"
    }
    data class Dodge(val x: Float, val y: Float, val radius: Float, val strength: Float) : EditOp() {
        override fun label() = "Brighten"
    }
    data class InpaintMask(val maskIndex: Int, val radius: Int) : EditOp() {
        override fun label() = "Remove"
    }
    data class Dispersion(val maskIndex: Int, val json: String) : EditOp() {
        override fun label() = "Dispersion"
    }
    data class MotionTrail(val maskIndex: Int, val json: String) : EditOp() {
        override fun label() = "Motion"
    }
    data class BlendLayer(val layerIndex: Int, val mode: String, val opacity: Float) : EditOp() {
        override fun label() = "Layer"
    }
    data class AiUpscale(val modelId: String = "upscale") : EditOp() {
        override fun label() = "AI Enhance"
    }
    data class AiRemoveBg(val modelId: String = "bg_fast") : EditOp() {
        override fun label() = "Remove BG"
    }
    data class AiRemoveObject(val maskIndex: Int, val useAi: Boolean) : EditOp() {
        override fun label() = "AI Remove"
    }
    data class Expand(val factor: Float, val useAi: Boolean) : EditOp() {
        override fun label() = "AI Expand"
    }
    data class SetBackground(val json: String) : EditOp() {
        override fun label() = "Background"
    }
}

fun pointsToJson(points: List<List<Float>>, w: Int, h: Int): String {
    val sb = StringBuilder("[")
    points.forEachIndexed { i, p ->
        sb.append('[').append(p[0] * w).append(',').append(p[1] * h).append(']')
        if (i < points.size - 1) sb.append(',')
    }
    sb.append(']')
    return sb.toString()
}

/** Draggable text / sticker / brush overlay. Positions are normalized. */
data class OverlayItem(
    val id: Long,
    val kind: String,          // "text" | "sticker" | "brush"
    val payload: String,       // JSON payload (see EditorViewModel drawers)
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    val scale: Float = 1.0f,
    val rotation: Float = 0.0f,
)

// ---------------------------------------------------------------------------
// ViewModel
// ---------------------------------------------------------------------------

class EditorViewModel : ViewModel() {

    var original: Bitmap? = null
        private set

    /** Source content Uri of the loaded image (project autosave / reopen). */
    var sourceUri: Uri? = null
        private set

    fun sourceUriString(): String? = sourceUri?.toString()

    /** Working bitmap (proxy resolution). */
    var proxy = mutableStateOf<Bitmap?>(null)
        private set

    /** Recomposited preview = proxy + overlays. */
    var preview = mutableStateOf<Bitmap?>(null)
        private set

    val ops = mutableListOf<EditOp>()

    /** Painted masks / blend layers referenced by index from ops. */
    val assets = mutableListOf<Bitmap?>()

    val overlays = mutableStateListOf<OverlayItem>()

    val busy = mutableStateOf(false)
    val statusText = mutableStateOf("")
    val canUndo = mutableStateOf(false)
    val canRedo = mutableStateOf(false)

    /** Live status of the running online AI op (Remove BG / AI Enhance). */
    val aiStatus = mutableStateOf("")
    val aiRunning = mutableStateOf(false)

    private var aiJob: Job? = null

    /** Cancel the running online AI op (Remove BG / AI Enhance). */
    fun cancelAi() {
        aiJob?.cancel()
        aiJob = null
    }

    /** True when there is anything worth saving (used by the exit guard). */
    fun hasUnsavedEdits(): Boolean = ops.isNotEmpty() || overlays.isNotEmpty()

    /** Transient operation rendered in the preview only (live slider feedback). */
    private var previewOp = mutableStateOf<EditOp?>(null)

    fun setPreviewOp(op: EditOp?) {
        previewOp.value = op
        recompose()
    }

    /**
     * Retire a preview bitmap slightly later instead of recycling it the
     * instant a new one lands: the UI thread may still be mid-draw on the old
     * bitmap, and an early recycle makes Canvas throw "trying to use a
     * recycled bitmap" (a hard crash while switching tabs quickly).
     */
    private val recycleHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun recycleSoon(bmp: Bitmap?) {
        if (bmp == null || bmp.isRecycled) return
        recycleHandler.postDelayed({
            runCatching { bmp.recycle() }
        }, 350)
    }

    private data class Snap(val bitmap: Bitmap, val opsSize: Int, val overlays: List<OverlayItem>)
    private val undoStack = ArrayDeque<Snap>()
    private val redoStack = ArrayDeque<Snap>()

    private val bgEngine by lazy { BgRemoverEngine() }
    private val objEngine by lazy { ObjectRemoverEngine(AppContext.get()) }
    private val upscaleEngine by lazy { UpscaleEngine() }

    companion object {
        const val PROXY_MAX = 1440
        const val LOAD_MAX_DIM = 4096
        const val EXPORT_MAX_PIXELS = 30_000_000
        private const val TAG = "PicxelEditor"
        private var nextOverlayId = 1L
        fun newOverlayId(): Long = nextOverlayId++
    }

    // ---------------------------------------------------------------- load

    fun load(uri: Uri) {
        busy.value = true
        statusText.value = ""
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Safe import: content:// stream -> private temp file -> EXIF
                // rotation -> mutable ARGB_8888 -> Lanczos cap at LOAD_MAX_DIM.
                val res = ImageImport.import(AppContext.get(), uri, LOAD_MAX_DIM)
                val full = res.bitmap
                if (full == null) {
                    Log.e(TAG, "import failed (${res.error}) for $uri")
                    statusText.value = res.error ?: "Could not open image"
                    return@launch
                }
                val longSide = max(full.width, full.height)
                val scale = (PROXY_MAX.toFloat() / longSide).coerceAtMost(1f)
                val pw = (full.width * scale).toInt().coerceAtLeast(1)
                val ph = (full.height * scale).toInt().coerceAtLeast(1)
                // The proxy must never alias `original` (undo recycles proxies)
                // and must be a mutable ARGB_8888 bitmap for Canvas / Rust reads.
                var p = if (pw == full.width && ph == full.height) {
                    full.copy(Bitmap.Config.ARGB_8888, true)
                } else {
                    Bitmap.createScaledBitmap(full, pw, ph, true)
                }
                if (!p.isMutable || p.config != Bitmap.Config.ARGB_8888) {
                    val m = p.copy(Bitmap.Config.ARGB_8888, true)
                    if (m !== p) p.recycle()
                    p = m
                }
                original = full
                proxy.value = p
                sourceUri = uri
                ops.clear()
                assets.clear()
                overlays.clear()
                undoStack.clear()
                redoStack.clear()
                refreshFlags()
                recompose()
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "out of memory loading $uri", e)
                statusText.value = "Not enough memory to open this photo"
            } catch (e: Exception) {
                Log.e(TAG, "unexpected failure loading $uri", e)
                statusText.value = "Could not open image — ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy.value = false
            }
        }
    }

    /**
     * Open a generated bitmap (Blank Canvas) directly as the editing source —
     * same proxy pipeline, undo stacks and export replay as [load].
     */
    fun loadBitmap(bmp: Bitmap) {
        busy.value = true
        statusText.value = ""
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val full = if (bmp.config == Bitmap.Config.ARGB_8888 && bmp.isMutable) {
                    bmp
                } else {
                    bmp.copy(Bitmap.Config.ARGB_8888, true)
                }
                val longSide = max(full.width, full.height)
                val scale = (PROXY_MAX.toFloat() / longSide).coerceAtMost(1f)
                val pw = (full.width * scale).toInt().coerceAtLeast(1)
                val ph = (full.height * scale).toInt().coerceAtLeast(1)
                var p = if (pw == full.width && ph == full.height) {
                    full.copy(Bitmap.Config.ARGB_8888, true)
                } else {
                    Bitmap.createScaledBitmap(full, pw, ph, true)
                }
                if (!p.isMutable || p.config != Bitmap.Config.ARGB_8888) {
                    val m = p.copy(Bitmap.Config.ARGB_8888, true)
                    if (m !== p) p.recycle()
                    p = m
                }
                original = full
                proxy.value = p
                sourceUri = null
                ops.clear()
                assets.clear()
                overlays.clear()
                undoStack.clear()
                redoStack.clear()
                refreshFlags()
                recompose()
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "out of memory opening canvas", e)
                statusText.value = "Not enough memory to create this canvas"
            } finally {
                busy.value = false
            }
        }
    }

    fun close() {
        original?.recycle()
        original = null
        proxy.value?.recycle()
        proxy.value = null
        preview.value?.recycle()
        preview.value = null
        assets.forEach { it?.recycle() }
        assets.clear()
    }

    // ------------------------------------------------------- undo / redo

    private fun snapshot(): Snap {
        val p = proxy.value ?: error("no image")
        return Snap(p.copy(Bitmap.Config.ARGB_8888, false), ops.size, overlays.toList())
    }

    private fun restoreFrom(snap: Snap) {
        proxy.value?.let { if (it !== snap.bitmap) it.recycle() }
        proxy.value = snap.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        while (ops.size > snap.opsSize) ops.removeAt(ops.size - 1)
        overlays.clear()
        overlays.addAll(snap.overlays)
        refreshFlags()
        recompose()
    }

    private fun refreshFlags() {
        canUndo.value = undoStack.isNotEmpty()
        canRedo.value = redoStack.isNotEmpty()
    }

    /** Take an undo snapshot, then apply + record the op on the proxy. */
    fun commit(op: EditOp) {
        doCommit(op, onStatus = null)
    }

    /**
     * Commit an online AI op with live status text ("Uploading…",
     * "Enhancing…") and a cancellable job — pair with [cancelAi].
     */
    fun commitAi(op: EditOp, onStatus: (String) -> Unit) {
        doCommit(op, onStatus)
    }

    private fun doCommit(op: EditOp, onStatus: ((String) -> Unit)?) {
        if (proxy.value == null || busy.value) return
        busy.value = true
        if (onStatus != null) aiRunning.value = true
        val job = viewModelScope.launch(Dispatchers.Default) {
            var pushedSnap = false
            try {
                undoStack.addLast(snapshot())
                pushedSnap = true
                if (undoStack.size > 10) undoStack.removeFirst()
                redoStack.clear()
                val p = proxy.value ?: return@launch
                val updated = applyOp(p, op, onStatus ?: { })
                proxy.value = updated
                ops.add(op)
                previewOp.value = null
                statusText.value = ""
                refreshFlags()
                recompose()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                if (pushedSnap && undoStack.isNotEmpty()) undoStack.removeLast()
                statusText.value = "Cancelled"
                refreshFlags()
            } catch (t: OutOfMemoryError) {
                if (pushedSnap && undoStack.isNotEmpty()) undoStack.removeLast()
                Log.e(TAG, "op out of memory: ${op.label()}", t)
                statusText.value = "Not enough memory for this operation — try a smaller photo"
                refreshFlags()
            } catch (t: Throwable) {
                if (pushedSnap && undoStack.isNotEmpty()) undoStack.removeLast()
                Log.e(TAG, "op failed: ${op.label()}", t)
                statusText.value = "Error: ${t.message ?: t.javaClass.simpleName}"
                refreshFlags()
            } finally {
                busy.value = false
                if (onStatus != null) {
                    aiRunning.value = false
                    aiStatus.value = ""
                }
            }
        }
        if (onStatus != null) aiJob = job
    }

    fun undo() {
        val cur = undoStack.removeLastOrNull() ?: return
        proxy.value?.let { redoStack.addLast(snapshot()) }
        restoreFrom(cur)
    }

    fun redo() {
        val cur = redoStack.removeLastOrNull() ?: return
        proxy.value?.let { undoStack.addLast(snapshot()) }
        restoreFrom(cur)
    }

    fun addOverlay(item: OverlayItem) {
        overlays.add(item)
        recompose()
    }

    fun updateOverlay(item: OverlayItem) {
        val idx = overlays.indexOfFirst { it.id == item.id }
        if (idx >= 0) overlays[idx] = item
        recompose()
    }

    fun removeOverlay(id: Long) {
        overlays.removeAll { it.id == id }
        recompose()
    }

    fun selectOverlay(pointX: Float, pointY: Float): OverlayItem? {
        // topmost overlay whose center is within a normalized radius
        val hitR = 0.12f
        for (i in overlays.indices.reversed()) {
            val item = overlays[i]
            if (item.kind == "brush") continue
            val dx = pointX - item.cx
            val dy = pointY - item.cy
            if (dx * dx + dy * dy < hitR * hitR) return item
        }
        return null
    }

    /** Store a mask/layer asset and return its index. */
    fun putAsset(bmp: Bitmap): Int {
        assets.add(bmp)
        return assets.size - 1
    }

    // ------------------------------------------------------- AI Auto (Adjust)

    /**
     * Analyze the working proxy (luminance histogram, dynamic range, white
     * balance, saturation) and return balanced Adjust parameters as a JSON
     * object, pre-scaled by the given Strength (0..100). Uses the Rust
     * engine when available and a pure-Kotlin histogram fallback otherwise.
     */
    suspend fun analyzeAutoAdjust(strength: Int): JSONObject? = withContext(Dispatchers.Default) {
        val p = proxy.value ?: return@withContext null
        if (p.isRecycled || p.width <= 0 || p.height <= 0) return@withContext null
        val raw: String? = if (PicxelRustBridge.isNativeAvailable) {
            runCatching {
                PicxelRustBridge.autoAdjustParams(p.toRgbaBytes(), p.width, p.height)
            }.getOrNull()?.takeIf { it.trim().startsWith("{") }
        } else null
        val json = raw ?: analyzeAutoFallback(p).toString()
        scaleAutoStrength(json, strength)
    }

    /** Multiply every suggestion by strength/100 (never exceeds ±100). */
    private fun scaleAutoStrength(rawJson: String, strength: Int): JSONObject {
        val raw = runCatching { JSONObject(rawJson) }.getOrDefault(JSONObject())
        val s = (strength.coerceIn(0, 100)) / 100.0
        val out = JSONObject()
        val keys = listOf(
            "exposure", "brightness", "contrast", "clarity", "structure", "vibrance",
            "saturation", "temperature", "tint", "highlights", "shadows", "whites", "blacks",
        )
        keys.forEach { k ->
            val v = raw.optDouble(k, 0.0)
            if (k != "brightness") {
                val scaled = (v * s).coerceIn(-100.0, 100.0)
                if (kotlin.math.abs(scaled) >= 0.5) out.put(k, kotlin.math.round(scaled))
            }
        }
        return out
    }

    /**
     * Pure-Kotlin histogram analyzer (used when libpicxel_core.so is not
     * loaded). Mirrors the Rust calibration: conservative, balanced values.
     */
    private fun analyzeAutoFallback(bmp: Bitmap): JSONObject {
        val step = max(1, max(bmp.width, bmp.height) / 320)
        val w = bmp.width / step
        val h = bmp.height / step
        val out = JSONObject()
        if (w <= 0 || h <= 0) return out
        val px = IntArray(w * h)
        try {
            val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
            scaled.getPixels(px, 0, w, 0, 0, w, h)
            if (scaled !== bmp) scaled.recycle()
        } catch (_: Throwable) {
            return out
        }
        val hist = IntArray(256)
        var sumL2 = 0.0
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumSat = 0.0
        val n = (w * h).toDouble()
        for (c in px) {
            val r = (c shr 16 and 0xFF).toDouble()
            val g = (c shr 8 and 0xFF).toDouble()
            val b = (c and 0xFF).toDouble()
            val l = 0.299 * r + 0.587 * g + 0.114 * b
            hist[l.toInt().coerceIn(0, 255)]++
            sumL2 += l * l
            sumR += r; sumG += g; sumB += b
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            sumSat += (mx - mn) / 255.0
        }
        val meanWl = (0.299 * sumR + 0.587 * sumG + 0.114 * sumB) / n
        val std = max(0.0, sqrt(sumL2 / n - meanWl * meanWl))
        fun pct(q: Double): Int {
            val target = n * q
            var acc = 0.0
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= target) return v
            }
            return 255
        }
        val p1 = pct(0.01).toFloat(); val p5 = pct(0.05).toFloat()
        val p50 = pct(0.50).toFloat(); val p95 = pct(0.95).toFloat()
        val p99 = pct(0.99).toFloat()
        val meanR = sumR / n; val meanG = sumG / n; val meanB = sumB / n
        val meanSat = sumSat / n
        fun clamp100(v: Double) = v.coerceIn(-100.0, 100.0)
        out.put(
            "exposure",
            clamp100(((110.0 - p50) * 0.22)).let { kotlin.math.round(it) },
        )
        out.put(
            "shadows",
            clamp100(if (p5 < 8.0) ((10.0 - p5) * 2.2).coerceIn(10.0, 30.0).toDouble()
            else if (p5 > 40.0) -((p5 - 40.0) * 0.5).coerceIn(0.0, 12.0).toDouble() else 0.0),
        )
        out.put(
            "highlights",
            clamp100(if (p95 > 240.0) -((p95 - 240.0) * 1.6).coerceIn(6.0, 26.0).toDouble()
            else if (p95 < 150.0) ((150.0 - p95) * 0.30).coerceIn(0.0, 14.0).toDouble() else 0.0),
        )
        out.put("whites", if (p99 > 252.0) -8.0 else if (p99 < 210.0) 10.0 else 0.0)
        out.put("blacks", if (p1 < 3.0) 12.0 else if (p1 > 60.0) -10.0 else 0.0)
        out.put("contrast", clamp100((46.0 - std) * 0.55).let { kotlin.math.round(it) })
        val flat = std < 34.0
        out.put("clarity", if (flat) 10.0 else 5.0)
        out.put("structure", if (flat) 6.0 else 3.0)
        out.put(
            "vibrance",
            clamp100(
                when {
                    meanSat < 0.16 -> ((0.16 - meanSat) * 130.0).coerceIn(6.0, 24.0)
                    meanSat > 0.45 -> -((meanSat - 0.45) * 55.0).coerceIn(0.0, 10.0)
                    else -> 4.0
                },
            ),
        )
        out.put("saturation", if (meanSat > 0.52) -6.0 else 0.0)
        out.put("temperature", clamp100((meanB - meanR) * 0.22).let { kotlin.math.round(it) })
        out.put("tint", clamp100((meanG - (meanR + meanB) * 0.5) * 0.20).let { kotlin.math.round(it) })
        return out
    }

    // ------------------------------------------------------- apply engine

    private suspend fun applyOp(base: Bitmap, op: EditOp, onStatus: (String) -> Unit = { }): Bitmap = withContext(Dispatchers.Default) {
        val w = base.width
        val h = base.height
        val bridge = PicxelRustBridge
        when (op) {
            is EditOp.Crop -> {
                val x = (op.x * w).toInt().coerceIn(0, w - 1)
                val y = (op.y * h).toInt().coerceIn(0, h - 1)
                val cw = (op.w * w).toInt().coerceAtLeast(1).coerceAtMost(w - x)
                val ch = (op.h * h).toInt().coerceAtLeast(1).coerceAtMost(h - y)
                Bitmap.createBitmap(base, x, y, cw, ch)
            }
            is EditOp.Rotate90 -> {
                val m = Matrix()
                m.postRotate(90f * op.times)
                Bitmap.createBitmap(base, 0, 0, w, h, m, true)
            }
            is EditOp.RotateFine -> {
                val out = bridge.rotateFine(base.toRgbaBytes(), w, h, op.degrees)
                val rad = Math.toRadians(op.degrees.toDouble())
                val nw = ceil(w * kotlin.math.abs(Math.cos(rad)) + h * kotlin.math.abs(Math.sin(rad))).toInt()
                val nh = ceil(w * kotlin.math.abs(Math.sin(rad)) + h * kotlin.math.abs(Math.cos(rad))).toInt()
                bridge.rgbaBytesToBitmap(out, nw, nh, hasAlpha = true)
            }
            is EditOp.Flip -> {
                val out = bridge.flipImage(base.toRgbaBytes(), w, h, op.horizontal)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.Resize -> {
                val tw = (w * op.factor).toInt().coerceIn(16, 6144)
                val th = (h * op.factor).toInt().coerceIn(16, 6144)
                val out = bridge.resizeImage(base.toRgbaBytes(), w, h, tw, th)
                bridge.rgbaBytesToBitmap(out, tw, th)
            }
            is EditOp.Perspective -> {
                val out = bridge.applyPerspective(base.toRgbaBytes(), w, h, op.toJson(w, h), outW(w, op.corners), outH(h, op.corners))
                bridge.rgbaBytesToBitmap(out, outW(w, op.corners), outH(h, op.corners), hasAlpha = true)
            }
            is EditOp.FreeCrop -> {
                val bbox = op.bbox(w, h)
                val cw = bbox[2] - bbox[0] + 1
                val ch = bbox[3] - bbox[1] + 1
                val out = bridge.freeCrop(base.toRgbaBytes(), w, h, op.toJson(w, h))
                val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(out))
                bmp.setHasAlpha(true)
                bmp
            }
            is EditOp.ShapeCrop -> {
                val out = bridge.shapeCrop(base.toRgbaBytes(), w, h, op.shape, op.toJson(w, h))
                bridge.rgbaBytesToBitmap(out, w, h, hasAlpha = true)
            }
            is EditOp.Adjust -> {
                if (bridge.isNativeAvailable) {
                    runCatching {
                        val out = bridge.applyAdjust(base.toRgbaBytes(), w, h, op.json)
                        bridge.rgbaBytesToBitmap(out, w, h)
                    }.getOrElse { PresetRenderer.applyAdjustJsonFallback(base, op.json) }
                } else {
                    PresetRenderer.applyAdjustJsonFallback(base, op.json)
                }
            }
            is EditOp.Effect -> {
                if (bridge.isNativeAvailable) {
                    runCatching {
                        val out = bridge.applyEffect(base.toRgbaBytes(), w, h, op.id, op.strength, op.fade, op.blend, op.angle)
                        bridge.rgbaBytesToBitmap(out, w, h)
                    }.getOrElse {
                        val p = BUILTIN_EFFECT_PRESETS.firstOrNull { it.baseEffect == op.id || it.id == op.id }
                            ?: EffectPreset(op.id, op.id, "FX", baseEffect = op.id)
                        PresetRenderer.applyPreset(base, p, op.strength, op.fade, op.blend)
                    }
                } else {
                    val p = BUILTIN_EFFECT_PRESETS.firstOrNull { it.baseEffect == op.id || it.id == op.id }
                        ?: EffectPreset(op.id, op.id, "FX", baseEffect = op.id)
                    PresetRenderer.applyPreset(base, p, op.strength, op.fade, op.blend)
                }
            }
            is EditOp.Preset -> {
                val preset = EffectPreset.fromJsonString(op.presetJson)
                    ?: return@withContext base.copy(Bitmap.Config.ARGB_8888, false)
                PresetRenderer.applyPreset(base, preset, op.strength, op.fade, op.blend)
            }
            is EditOp.Enhance -> {
                if (bridge.isNativeAvailable) {
                    runCatching {
                        val out = bridge.autoEnhance(base.toRgbaBytes(), w, h, op.strength)
                        bridge.rgbaBytesToBitmap(out, w, h)
                    }.getOrElse {
                        PresetRenderer.applyPreset(base, EffectPreset("tr_crisp_studio", "Enhance", "Trending", exposure = 6f, contrast = 22f, saturation = 12f), op.strength)
                    }
                } else {
                    PresetRenderer.applyPreset(base, EffectPreset("tr_crisp_studio", "Enhance", "Trending", exposure = 6f, contrast = 22f, saturation = 12f), op.strength)
                }
            }
            is EditOp.Curves -> {
                val out = bridge.applyCurves(base.toRgbaBytes(), w, h, op.master, op.r, op.g, op.b)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.TiltShift -> {
                val out = bridge.applyTiltShift(base.toRgbaBytes(), w, h, op.json)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.Warp -> {
                val out = bridge.applyWarp(base.toRgbaBytes(), w, h, op.scaledJson(w, h))
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.CloneStamp -> {
                val out = bridge.cloneStamp(base.toRgbaBytes(), w, h, op.scaledJson(w, h))
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.SpotHeal -> {
                val out = bridge.spotHeal(base.toRgbaBytes(), w, h, op.x * w, op.y * h, op.radius * min(w, h))
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.Smooth -> {
                val out = bridge.smoothSkin(base.toRgbaBytes(), w, h, op.strength)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.Dodge -> {
                val out = bridge.dodgeRegion(base.toRgbaBytes(), w, h, op.x * w, op.y * h, op.radius * min(w, h), op.strength)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.InpaintMask -> {
                val mask = scaledAsset(op.maskIndex, w, h)
                val mb = bridge.alphaMaskBytes(mask)
                val out = bridge.inpaintTelea(base.toRgbaBytes(), w, h, mb, op.radius)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.Dispersion -> {
                val mask = scaledAsset(op.maskIndex, w, h)
                val mb = bridge.alphaMaskBytes(mask)
                val out = bridge.applyDispersion(base.toRgbaBytes(), w, h, mb, op.json)
                bridge.rgbaBytesToBitmap(out, w, h, hasAlpha = true)
            }
            is EditOp.MotionTrail -> {
                val mask = scaledAsset(op.maskIndex, w, h)
                val mb = bridge.alphaMaskBytes(mask)
                val out = bridge.applyMotionTrail(base.toRgbaBytes(), w, h, mb, op.json)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.BlendLayer -> {
                val layer = scaledAsset(op.layerIndex, w, h)
                val out = bridge.blendLayers(base.toRgbaBytes(), layer.toRgbaBytes(), w, h, op.mode, op.opacity)
                bridge.rgbaBytesToBitmap(out, w, h)
            }
            is EditOp.AiUpscale -> {
                val up = upscaleEngine.upscaleX2(base, scale = 2, onProgress = { }, onStatus = onStatus)
                val down = Bitmap.createScaledBitmap(up, w, h, true)
                if (down !== up) up.recycle()
                down
            }
            is EditOp.AiRemoveBg -> {
                bgEngine.removeBackground(base, refine = true, onStatus = onStatus) { }
            }
            is EditOp.AiRemoveObject -> {
                val mask = scaledAsset(op.maskIndex, w, h)
                objEngine.remove(base, mask, useAi = op.useAi) { }
            }
            is EditOp.Expand -> expandCanvas(base, op.factor, op.useAi)
            is EditOp.SetBackground -> {
                val spec = BackgroundSpec.fromJson(op.json)
                    ?: return@withContext base.copy(Bitmap.Config.ARGB_8888, false)
                BackgroundComposer.compose(base, spec, source = original, photoBg = null)
            }
        }
    }

    private fun outW(w: Int, corners: List<List<Float>>): Int =
        max(hypot((corners[0][0] - corners[1][0]) * w, (corners[0][1] - corners[1][1]) * w),
            hypot((corners[3][0] - corners[2][0]) * w, (corners[3][1] - corners[2][1]) * w))
        .toInt().coerceAtLeast(8)

    private fun outH(h: Int, corners: List<List<Float>>): Int =
        max(hypot((corners[0][0] - corners[3][0]) * h, (corners[0][1] - corners[3][1]) * h),
            hypot((corners[1][0] - corners[2][0]) * h, (corners[1][1] - corners[2][1]) * h))
        .toInt().coerceAtLeast(8)

    private fun scaledAsset(index: Int, w: Int, h: Int): Bitmap {
        val bmp = assets.getOrNull(index) ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
    }

    private suspend fun expandCanvas(base: Bitmap, factor: Float, useAi: Boolean): Bitmap {
        val w = base.width
        val h = base.height
        val nw = (w * factor).toInt().coerceAtLeast(8)
        val nh = (h * factor).toInt().coerceAtLeast(8)
        val canvasBmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.TRANSPARENT)
        val dx = (nw - w) / 2f
        val dy = (nh - h) / 2f
        c.drawBitmap(base, dx, dy, null)
        // mirror-edge padding fallback: reflect the image outwards on all sides
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val m = Matrix()
        m.setScale(-1f, 1f)
        m.postTranslate(dx, dy)
        c.drawBitmap(base, m, paint)
        m.reset()
        m.setScale(-1f, 1f)
        m.postTranslate(dx + 2f * w, dy)
        c.drawBitmap(base, m, paint)
        m.reset()
        m.setScale(1f, -1f)
        m.postTranslate(dx, dy)
        c.drawBitmap(base, m, paint)
        m.reset()
        m.setScale(1f, -1f)
        m.postTranslate(dx, dy + 2f * h)
        c.drawBitmap(base, m, paint)
        if (useAi) {
            // LaMa outpainting hook: mask the border ring and inpaint it.
            val mask = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
            val mc = Canvas(mask)
            mc.drawColor(Color.TRANSPARENT)
            val mp = Paint().apply { color = Color.RED }
            mc.drawRect(0f, 0f, nw.toFloat(), dy, mp)
            mc.drawRect(0f, dy + h, nw.toFloat(), nh.toFloat(), mp)
            mc.drawRect(0f, dy, dx, dy + h, mp)
            mc.drawRect(dx + w, dy, nw.toFloat(), dy + h, mp)
            val out = objEngine.remove(canvasBmp, mask, useAi = true) { }
            mask.recycle()
            canvasBmp.recycle()
            return out
        }
        return canvasBmp
    }

    // ------------------------------------------------------- overlays

    /** Composite proxy (+ optional preview op) + overlays into the preview. */
    private var recomposeJob: kotlinx.coroutines.Job? = null

    fun recompose() {
        val p = proxy.value ?: return
        if (p.isRecycled) return
        recomposeJob?.cancel()
        recomposeJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                var out = p.copy(Bitmap.Config.ARGB_8888, true)
                val pop = previewOp.value
                if (pop != null) {
                    val adjusted = try {
                        val res = applyOp(out, pop)
                        if (statusText.value.startsWith("Preview unavailable")) statusText.value = ""
                        res
                    } catch (t: Throwable) {
                        Log.e(TAG, "live preview failed for ${pop.label()}", t)
                        statusText.value = "Preview unavailable — ${t.message ?: t.javaClass.simpleName}"
                        out // fall back to the un-edited copy, never crash
                    }
                    if (adjusted !== out) out.recycle()
                    out = adjusted
                }
                drawOverlays(Canvas(out), overlays, out.width, out.height)
                val old = preview.value
                preview.value = out
                recycleSoon(old)
            } catch (t: Throwable) {
                Log.e(TAG, "recompose failed", t)
            }
        }
    }

    /** Draw all overlay items onto any canvas at any resolution. */
    fun drawOverlays(canvas: Canvas, items: List<OverlayItem>, w: Int, h: Int) {
        val minDim = min(w, h).toFloat()
        for (item in items) {
            when (item.kind) {
                "text" -> TextStudioRenderer.drawTextLayer(
                    canvas, JSONObject(item.payload), item.cx * w, item.cy * h, item.scale, item.rotation, minDim,
                )
                "sticker" -> drawStickerItem(canvas, item, w, h, minDim)
                "brush" -> drawBrushItem(canvas, item, w, h, minDim)
            }
        }
    }

    private fun drawStickerItem(canvas: Canvas, item: OverlayItem, w: Int, h: Int, minDim: Float) {
        val payload = JSONObject(item.payload)
        val size = (payload.optDouble("size", 0.22) * minDim).toFloat()
        val side = (size * item.scale).toInt().coerceAtLeast(4)
        val path = payload.optString("path", "")
        val bmp: Bitmap
        if (path.isNotEmpty()) {
            // imported saved image (PNG logo / sticker from the Text Studio tray)
            val decoded = TextStudioRenderer.imageFor(path, side) ?: return
            bmp = decoded
        } else {
            val resName = payload.optString("res", "")
            val resId = AppContext.get().resources.getIdentifier(resName, "drawable", AppContext.get().packageName)
            if (resId == 0) return
            val d = androidx.core.content.ContextCompat.getDrawable(AppContext.get(), resId) ?: return
            bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, side, side)
            d.draw(c)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val cx = item.cx * w
        val cy = item.cy * h
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(item.rotation)
        canvas.drawBitmap(bmp, -side / 2f, -side / 2f, paint)
        canvas.restore()
        if (path.isEmpty()) bmp.recycle()
    }

    private fun drawBrushItem(canvas: Canvas, item: OverlayItem, w: Int, h: Int, minDim: Float) {
        val payload = JSONObject(item.payload)
        val color = parseColor(payload.optString("color", PicxelColors.AccentHex))
        val widthN = payload.optDouble("width", 0.02).toFloat()
        val mode = payload.optString("mode", "solid")
        val points = payload.optJSONArray("points") ?: return
        if (points.length() < 2) return

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = widthN * minDim
            when (mode) {
                "eraser" -> xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
                "neon" -> {
                    this.color = color
                    setShadowLayer(widthN * minDim * 1.6f, 0f, 0f, color)
                }
                "soft" -> this.color = withAlpha(color, 0.45f)
                else -> this.color = color
            }
        }
        val path = Path()
        var started = false
        for (i in 0 until points.length()) {
            val pt = points.optJSONArray(i) ?: continue
            val x = (pt.optDouble(0, 0.0) * w).toFloat()
            val y = (pt.optDouble(1, 0.0) * h).toFloat()
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        canvas.drawPath(path, paint)
    }

    private fun parseColor(hex: String): Int = try {
        Color.parseColor(hex)
    } catch (_: Exception) {
        Color.WHITE
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        ((alpha * 255).toInt() shl 24) or (color and 0x00FFFFFF)

    // ------------------------------------------------------- export

    /**
     * Replay every edit on the untouched original at export resolution
     * (optionally upscaled by [scale], memory-capped), then draw overlays.
     */
    private suspend fun renderFinal(scale: Float = 1f): Bitmap = withContext(Dispatchers.Default) {
        val src0 = original ?: error("no image loaded")
        // guard memory: cap the export at EXPORT_MAX_PIXELS
        val cap = EXPORT_MAX_PIXELS.toFloat()
        val src = if (src0.width.toLong() * src0.height > EXPORT_MAX_PIXELS) {
            val s = kotlin.math.sqrt(cap / (src0.width.toFloat() * src0.height))
            Bitmap.createScaledBitmap(src0, (src0.width * s).toInt(), (src0.height * s).toInt(), true)
        } else {
            src0
        }
        var bmp = src.copy(Bitmap.Config.ARGB_8888, false)
        for (op in ops) {
            val prev = bmp
            bmp = applyOp(prev, op)
            if (bmp !== prev) prev.recycle()
        }
        // Ultra HD upscale happens BEFORE overlays so text stays crisp
        val scaled = if (scale > 1.01f) {
            var tw = (bmp.width * scale).toInt().coerceAtLeast(16)
            var th = (bmp.height * scale).toInt().coerceAtLeast(16)
            if (tw.toLong() * th > EXPORT_MAX_PIXELS) {
                val s = kotlin.math.sqrt(EXPORT_MAX_PIXELS.toFloat() / (tw.toLong() * th))
                tw = (tw * s).toInt().coerceAtLeast(16)
                th = (th * s).toInt().coerceAtLeast(16)
            }
            val up = Bitmap.createScaledBitmap(bmp, tw, th, true)
            if (up !== bmp) bmp.recycle()
            up
        } else {
            bmp
        }
        val out = scaled.copy(Bitmap.Config.ARGB_8888, true)
        if (out !== scaled) scaled.recycle()
        drawOverlays(Canvas(out), overlays, out.width, out.height)
        out
    }

    /** Save the finished image to Pictures/Picxel ("png" keeps alpha). */
    suspend fun export(context: Context, format: String, scale: Float = 1f): Uri? = withContext(Dispatchers.Default) {
        if (original == null) return@withContext null
        busy.value = true
        try {
            val out = renderFinal(scale)
            val uri = saveBitmapToGallery(context, out, format)
            out.recycle()
            uri
        } finally {
            busy.value = false
        }
    }

    /** Render the finished image into the app cache and return a shareable content Uri. */
    suspend fun exportForShare(context: Context, format: String, scale: Float = 1f): Uri? = withContext(Dispatchers.Default) {
        if (original == null) return@withContext null
        busy.value = true
        try {
            val out = renderFinal(scale)
            val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = java.io.File(dir, "Picxel_$stamp.${format.lowercase(Locale.US)}")
            f.outputStream().use { os ->
                out.compress(
                    if (format == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    if (format == "png") 100 else 95,
                    os,
                )
            }
            out.recycle()
            androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", f,
            )
        } finally {
            busy.value = false
        }
    }
}

/**
 * Save a bitmap into MediaStore (API 29+) or the legacy public directory.
 * Top-level so any screen (editor, cutout, collage) can persist results.
 */
fun saveBitmapToGallery(context: Context, bmp: Bitmap, format: String): Uri? {
    val mime = if (format == "png") "image/png" else "image/jpeg"
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val display = "Picxel_$stamp.${format.lowercase(Locale.US)}"
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, display)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Picxel")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { os ->
            bmp.compress(
                if (format == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                if (format == "png") 100 else 95,
                os,
            )
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        uri
    } else {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES + "/Picxel")
        dir.mkdirs()
        val f = java.io.File(dir, display)
        f.outputStream().use { os ->
            bmp.compress(
                if (format == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                if (format == "png") 100 else 95,
                os,
            )
        }
        android.media.MediaScannerConnection.scanFile(
            context, arrayOf(f.absolutePath), arrayOf(mime), null,
        )
        Uri.fromFile(f)
    }
}
