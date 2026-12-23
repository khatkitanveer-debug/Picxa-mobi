package com.arwalabs.picxel

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.security.MessageDigest

/**
 * Catalog of the on-demand heavy models. URLs and expected SHA-256 hashes are
 * BuildConfig fields so a fork can point them at its own GitHub Releases
 * without touching engine code; they can also be overridden at runtime via
 * SharedPreferences keys url_<id> / sha_<id>.
 */
data class AiModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val defaultUrl: String,
    val expectedSha256: String,
    val sizeBytes: Long,
    val inputSize: Int,
    val normalizeMean: FloatArray,
    val normalizeStd: FloatArray,
    val applySigmoid: Boolean,
    val description: String,
    val fallbackUrls: List<String> = emptyList(),
)

object AiModels {
    /** U2-Netp — 4.7 MB general salient-object matting, input 320x320. */
    val BG_FAST = AiModel(
        id = "bg_fast",
        displayName = "Fast (U2-Netp)",
        fileName = "u2netp.onnx",
        defaultUrl = BuildConfig.MODEL_U2NETP_URL,
        expectedSha256 = BuildConfig.SHA_U2NETP,
        sizeBytes = 4_700_000L,
        inputSize = 320,
        normalizeMean = floatArrayOf(0.485f, 0.456f, 0.406f),
        normalizeStd = floatArrayOf(0.229f, 0.224f, 0.225f),
        applySigmoid = false,
        description = "4.7 MB · Instant offline subject cutout",
        fallbackUrls = listOf(
            "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx",
            "https://github.com/onnx/models/raw/main/validated/vision/body_analysis/u2net/u2netp.onnx",
        ),
    )

    /** BiRefNet-class high-resolution matting — hair/fur/glass-accurate, input 1024x1024. */
    val BG_ULTRA = AiModel(
        id = "bg_ultra",
        displayName = "Ultra (Hair-Accurate)",
        fileName = "birefnet_general.onnx",
        defaultUrl = BuildConfig.MODEL_BIREFNET_URL,
        expectedSha256 = BuildConfig.SHA_BIREFNET,
        sizeBytes = 900_000_000L,
        inputSize = 1024,
        normalizeMean = floatArrayOf(0.5f, 0.5f, 0.5f),
        normalizeStd = floatArrayOf(1.0f, 1.0f, 1.0f),
        applySigmoid = false,
        description = "Studio edges: hair strands, fur, glass gaps, jewellery",
        fallbackUrls = listOf(
            "https://huggingface.co/ZhengPeng7/BiRefNet/resolve/main/model.onnx",
        ),
    )

    /** LaMa large-mask inpainting — heavy object removal, 512x512 tiles. */
    val OBJ_LAMA = AiModel(
        id = "obj_lama",
        displayName = "LaMa Object Removal",
        fileName = "lama_fp32.onnx",
        defaultUrl = BuildConfig.MODEL_LAMA_URL,
        expectedSha256 = BuildConfig.SHA_LAMA,
        sizeBytes = 205_000_000L,
        inputSize = 512,
        normalizeMean = floatArrayOf(0.0f, 0.0f, 0.0f),
        normalizeStd = floatArrayOf(1.0f, 1.0f, 1.0f),
        applySigmoid = false,
        description = "Seamless offline removal of people, text and large objects",
        fallbackUrls = listOf(
            "https://huggingface.co/Carve/LaMa-ONNX/resolve/main/lama_fp32.onnx",
        ),
    )

    /** Real-ESRGAN compact upscaler x2, 256x256 tiles. */
    val UPSCALE = AiModel(
        id = "upscale",
        displayName = "Real-ESRGAN x2",
        fileName = "realesrgan_x2.onnx",
        defaultUrl = BuildConfig.MODEL_REALESRGAN_URL,
        expectedSha256 = BuildConfig.SHA_REALESRGAN,
        sizeBytes = 65_000_000L,
        inputSize = 256,
        normalizeMean = floatArrayOf(0.0f, 0.0f, 0.0f),
        normalizeStd = floatArrayOf(1.0f, 1.0f, 1.0f),
        applySigmoid = false,
        description = "AI Enhance · Offline denoise + crisp x2 upscale",
        fallbackUrls = listOf(
            "https://huggingface.co/notaneimu/onnx-image-models/resolve/main/2x-realesrgan-x2plus.onnx",
            "https://huggingface.co/SceneWorks/real-esrgan-onnx/resolve/main/real_esrgan_x2.onnx",
        ),
    )

    val ALL = listOf(BG_FAST, BG_ULTRA, OBJ_LAMA, UPSCALE)

    fun byId(id: String): AiModel = ALL.first { it.id == id }
}

/** Shared ONNX session plumbing (NNAPI with clean CPU/XNNPACK fallback, session cache). */
object OrtRuntime {

    @Volatile
    private var env: OrtEnvironment? = null

    private data class Cached(val key: String, val session: OrtSession)

    private val cache = HashMap<String, Cached>()

    /** Models whose NNAPI session already failed at run time — rebuild CPU-only. */
    private val nnapiFailed = HashSet<String>()

    fun environment(): OrtEnvironment = env ?: OrtEnvironment.getEnvironment().also { env = it }

    /** Open (or reuse) a session for a downloaded model file. */
    fun sessionFor(model: AiModel): OrtSession {
        val f = modelFile(model)
        val key = "${model.id}:${f.lastModified()}:${f.length()}"
        synchronized(cache) {
            cache[model.id]?.let { cached ->
                if (cached.key == key) return cached.session
                runCatching { cached.session.close() }
                cache.remove(model.id)
            }
            val allowNnapi = synchronized(nnapiFailed) { !nnapiFailed.contains(model.id) }
            val session = create(f, allowNnapi)
            cache[model.id] = Cached(key, session)
            return session
        }
    }

    /** Drop the cached session for a model (forces a fresh build next time). */
    fun invalidate(model: AiModel) {
        synchronized(cache) {
            cache.remove(model.id)?.let { runCatching { it.session.close() } }
        }
    }

    fun closeAll() {
        synchronized(cache) {
            cache.values.forEach { runCatching { it.session.close() } }
            cache.clear()
        }
    }

    /**
     * Build a session with a clean provider fallback chain:
     *  1. NNAPI (hardware acceleration) — skipped when the model previously
     *     failed at run time on this device;
     *  2. plain CPU with ORT's default full optimization level (ORT_ENABLE_ALL)
     *     and a bounded thread pool — always available, never crashes.
     */
    private fun create(f: File, allowNnapi: Boolean): OrtSession {
        if (allowNnapi) {
            var so: OrtSession.SessionOptions? = null
            try {
                so = OrtSession.SessionOptions()
                try {
                    so.addNnapi()
                } catch (_: Throwable) {
                }
                try {
                    so.setIntraOpNumThreads(4)
                } catch (_: Throwable) {
                }
                return environment().createSession(f.absolutePath, so)
            } catch (_: Throwable) {
                runCatching { so?.close() }
                // fall through to the CPU provider
            }
        }
        var cpu: OrtSession.SessionOptions? = null
        try {
            cpu = OrtSession.SessionOptions()
            try {
                cpu.setIntraOpNumThreads(4)
            } catch (_: Throwable) {
            }
            return environment().createSession(f.absolutePath, cpu)
        } finally {
            runCatching { cpu?.close() }
        }
    }

    /**
     * Run inference with automatic NNAPI -> CPU recovery: if the accelerated
     * session throws at RUN time (common on some devices), remember the
     * failure, rebuild a CPU-only session and retry once before giving up.
     */
    fun runWithFallback(
        model: AiModel,
        inputs: Map<String, FloatArray>,
        inShapes: Map<String, LongArray>,
    ): FloatArray {
        val first = runCatching { runFirstOutput(sessionFor(model), inputs, inShapes) }
        if (first.isSuccess) return first.getOrThrow()
        synchronized(nnapiFailed) { nnapiFailed.add(model.id) }
        invalidate(model)
        val retry = runCatching { runFirstOutput(sessionFor(model), inputs, inShapes) }
        return retry.getOrElse { throw first.exceptionOrNull() ?: it }
    }

    private fun modelFile(model: AiModel): File {
        val ctx = AppContext.get()
        val mgr = AiModelManager(ctx)
        val f = mgr.file(model)
        if (!f.exists() || f.length() <= 1024L) {
            mgr.extractBundledIfPresent(model)
        }
        require(f.exists() && f.length() > 1024L) { "model ${model.fileName} not available yet" }
        return f
    }

    /** Run an NCHW float tensor and read back the first output as floats. */
    fun runFirstOutput(session: OrtSession, inputs: Map<String, FloatArray>, inShapes: Map<String, LongArray>): FloatArray {
        val tensors = HashMap<String, OnnxTensor>()
        try {
            for ((name, data) in inputs) {
                tensors[name] = OnnxTensor.createTensor(environment(), FloatBuffer.wrap(data), inShapes.getValue(name))
            }
            val results = session.run(tensors)
            try {
                val out = results.get(0) as OnnxTensor
                val fb = out.floatBuffer
                val arr = FloatArray(fb.remaining())
                fb.get(arr)
                return arr
            } finally {
                results.close()
            }
        } finally {
            tensors.values.forEach { runCatching { it.close() } }
        }
    }
}

/**
 * Downloads, verifies (SHA-256) and caches ONNX models in app-private
 * storage. 100% offline once a model is downloaded.
 */
class AiModelManager(private val context: Context) {

    private val prefs = context.getSharedPreferences("picxel_models", Context.MODE_PRIVATE)
    private val dir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    fun resolvedUrl(model: AiModel): String =
        prefs.getString("url_${model.id}", model.defaultUrl) ?: model.defaultUrl

    fun expectedSha(model: AiModel): String =
        prefs.getString("sha_${model.id}", model.expectedSha256) ?: ""

    fun setOverrideUrl(model: AiModel, url: String) {
        prefs.edit().putString("url_${model.id}", url).apply()
    }

    fun setOverrideSha(model: AiModel, sha: String) {
        prefs.edit().putString("sha_${model.id}", sha).apply()
    }

    fun file(model: AiModel): File = File(dir, model.fileName)

    /** Returns true if the APK bundles this model inside assets/models/. */
    fun hasBundledAsset(model: AiModel): Boolean = try {
        val list = context.assets.list("models") ?: emptyArray()
        list.contains(model.fileName)
    } catch (_: IOException) {
        false
    }

    /** Copy a bundled assets/models/<file> into filesDir/models/ atomically. */
    fun extractBundledIfPresent(model: AiModel): Boolean {
        val dest = file(model)
        if (dest.exists() && dest.length() > 1024L) return true
        if (!hasBundledAsset(model)) return false
        dir.mkdirs()
        val tmp = File(dir, model.fileName + ".asset.part")
        return try {
            context.assets.open("models/${model.fileName}").use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            if (tmp.length() <= 1024L) {
                tmp.delete()
                false
            } else if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
                dest.exists() && dest.length() > 1024L
            } else {
                true
            }
        } catch (_: Throwable) {
            tmp.delete()
            false
        }
    }

    /** Extract all bundled offline models on first launch (safe to call on IO). */
    fun extractAllBundled() {
        for (model in AiModels.ALL) {
            runCatching { extractBundledIfPresent(model) }
        }
    }

    fun isDownloaded(model: AiModel): Boolean =
        file(model).let { it.exists() && it.length() > 1024L } || hasBundledAsset(model)

    fun deleteModel(model: AiModel) {
        file(model).delete()
    }

    private fun candidateUrls(model: AiModel): List<String> = buildList {
        val primary = resolvedUrl(model).trim()
        if (primary.isNotEmpty() && !primary.contains("/releases/download/models-v1/")) {
            add(primary)
        }
        for (u in model.fallbackUrls) {
            if (u.isNotBlank() && !contains(u)) add(u)
        }
    }

    suspend fun ensureDownloaded(
        model: AiModel,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
        isActive: () -> Boolean = { true },
    ): File = withContext(Dispatchers.IO) {
        val dest = file(model)
        if (dest.exists() && dest.length() > 1024L) return@withContext dest
        if (extractBundledIfPresent(model)) {
            val len = dest.length()
            onProgress(len, len)
            return@withContext dest
        }
        dir.mkdirs()
        val urls = candidateUrls(model)
        if (urls.isEmpty()) {
            throw IOException("No valid download URL configured for ${model.fileName}")
        }
        var lastError: Exception? = null
        for (urlStr in urls) {
            val tmp = File(dir, model.fileName + ".part")
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Picxel-Android/1.0")
                }
                conn.connect()
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IOException("HTTP $code ${conn.responseMessage.orEmpty().trim()} ($urlStr)")
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: model.sizeBytes
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        var read = 0L
                        var lastReport = 0L
                        while (true) {
                            if (!isActive()) throw CancellationException("Download cancelled")
                            ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (read - lastReport > 256 * 1024) {
                                lastReport = read
                                onProgress(read, total)
                            }
                        }
                        onProgress(read, total)
                    }
                }
                conn.disconnect()
                if (tmp.length() < 1024) throw IOException("downloaded file too small: ${tmp.length()} bytes")
                val expected = expectedSha(model)
                if (expected.isNotBlank()) {
                    val actual = sha256(tmp)
                    if (!actual.equals(expected, ignoreCase = true)) {
                        throw IOException("SHA-256 mismatch: expected $expected, got $actual")
                    }
                }
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                return@withContext dest
            } catch (ce: CancellationException) {
                tmp.delete()
                throw ce
            } catch (e: Exception) {
                tmp.delete()
                lastError = e
            }
        }
        throw lastError ?: IOException("Could not download ${model.fileName} from any mirror")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { fis ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * AI Enhance engine.
 *
 *  - Primary: Real-ESRGAN x2 tiled ONNX inference (256px tiles, feathered
 *    alpha-blended seams so large photos never OOM and seams stay invisible),
 *    followed by a gentle detail sharpening pass.
 *  - Instant zero-download fallback: pure-Rust Super-Enhance (adaptive
 *    bilateral denoise + gray-world white balance + auto tone + micro-contrast
 *    clarity + detail recovery) plus Lanczos x2, so the tool always delivers
 *    crisp results immediately offline.
 */
class UpscaleEngine(context: Context) {

    private val manager = AiModelManager(context)

    suspend fun upscaleX2(src: Bitmap, onProgress: (Int) -> Unit = {}): Bitmap =
        withContext(Dispatchers.Default) {
            val model = AiModels.UPSCALE
            if (manager.isDownloaded(model)) {
                try {
                    aiTiled(src, model, onProgress)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    // network / NNAPI / session failure: fall back instantly
                    // to the offline Rust Super-Enhance engine
                    proFallback(src, onProgress)
                }
            } else {
                proFallback(src, onProgress)
            }
        }

    /** Guard memory: never feed more than 8 MP into the tile loop / Rust pass. */
    private fun bounded(src: Bitmap, maxPixels: Long): Bitmap {
        val px = src.width.toLong() * src.height.toLong()
        return if (px <= maxPixels) src else {
            val s = kotlin.math.sqrt(maxPixels.toFloat() / px)
            Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(16), (src.height * s).toInt().coerceAtLeast(16), true)
        }
    }

    // ------------------------------------------------------------- AI path

    private suspend fun aiTiled(src: Bitmap, model: AiModel, onProgress: (Int) -> Unit): Bitmap {
        manager.ensureDownloaded(model, onProgress = { d, t ->
            onProgress(if (t > 0) ((d * 100) / t).toInt().coerceIn(0, 40) else 0)
        })
        val session = OrtRuntime.sessionFor(model)
        val S = model.inputSize
        val inShape = longArrayOf(1, 3, S.toLong(), S.toLong())
        val bounded = bounded(src, 8_000_000L)
        val w = bounded.width
        val h = bounded.height
        val outW = w * 2
        val outH = h * 2
        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        val step = S - 32        // core advance: 224 source px, 16 px overlap
        val positionsX = buildList {
            var x = 0
            while (x < w) {
                add(x); x += step
            }
        }
        val positionsY = buildList {
            var y = 0
            while (y < h) {
                add(y); y += step
            }
        }
        val total = positionsX.size * positionsY.size
        var done = 0

        val tileBmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val tileCanvas = Canvas(tileBmp)
        val inp = FloatArray(3 * S * S)
        val outBmp = Bitmap.createBitmap(S * 2, S * 2, Bitmap.Config.ARGB_8888).apply { setHasAlpha(true) }
        val outPx = IntArray(S * 2 * S * 2)
        val inputName = session.inputNames.first()
        // feather ramp width in OUTPUT pixels (overlap = 32 source px = 64 out px)
        val ramp = 64

        for (y in positionsY) {
            for (x in positionsX) {
                done++
                val x1 = (x + step).coerceAtMost(w)
                val y1 = (y + step).coerceAtMost(h)
                val tw = x1 - x
                val th = y1 - y
                if (tw <= 0 || th <= 0) continue
                tileCanvas.drawColor(android.graphics.Color.BLACK)
                val crop = Bitmap.createBitmap(bounded, x, y, tw, th)
                tileCanvas.drawBitmap(crop, 0f, 0f, paint)
                crop.recycle()
                val px = IntArray(S * S)
                tileBmp.getPixels(px, 0, S, 0, 0, S, S)
                for (i in 0 until S * S) {
                    val p = px[i]
                    inp[i] = (p shr 16 and 0xFF) / 255f
                    inp[S * S + i] = (p shr 8 and 0xFF) / 255f
                    inp[2 * S * S + i] = (p and 0xFF) / 255f
                }
                val map = OrtRuntime.runWithFallback(model, mapOf(inputName to inp), mapOf(inputName to inShape))
                val outSide = S * 2
                val outPlane = outSide * outSide
                if (map.size < outPlane * 3) {
                    throw IllegalStateException("Unexpected upscaler output size: ${map.size} (expected >= ${outPlane * 3})")
                }
                for (i in 0 until outPlane) {
                    val r = (map[i] * 255f).coerceIn(0f, 255f).toInt()
                    val g = (map[outPlane + i] * 255f).coerceIn(0f, 255f).toInt()
                    val b = (map[2 * outPlane + i] * 255f).coerceIn(0f, 255f).toInt()
                    outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                // feather the overlap bands: alpha ramps 0 -> 255 across the
                // left and top 64 output px so neighbouring tiles blend smoothly
                for (i in 0 until outPlane) {
                    val ty = i / outSide
                    val tx = i % outSide
                    val p = outPx[i]
                    var a = (p ushr 24 and 0xFF)
                    if (x > 0 && tx < ramp) a = (a * tx) / ramp
                    if (y > 0 && ty < ramp) a = (a * ty) / ramp
                    outPx[i] = (a shl 24) or (p and 0x00FFFFFF)
                }
                outBmp.setPixels(outPx, 0, outSide, 0, 0, outSide, outSide)
                val srcW = (tw * 2).coerceAtMost(outSide)
                val srcH = (th * 2).coerceAtMost(outSide)
                if (srcW > 0 && srcH > 0) {
                    canvas.drawBitmap(
                        outBmp,
                        android.graphics.Rect(0, 0, srcW, srcH),
                        android.graphics.Rect(x * 2, y * 2, x * 2 + srcW, y * 2 + srcH),
                        paint,
                    )
                }
                onProgress(40 + ((done * 55L) / total.coerceAtLeast(1)).toInt().coerceIn(0, 55))
            }
        }
        tileBmp.recycle()
        outBmp.recycle()
        if (bounded !== src) bounded.recycle()
        onProgress(96)
        val sharpened = if (PicxelRustBridge.isNativeAvailable) {
            runCatching {
                val out = PicxelRustBridge.rgbaBytesToBitmap(
                    PicxelRustBridge.applyEffect(result.toRgbaBytes(), outW, outH, "sharpen", 18, 0, 0, 0f),
                    outW, outH,
                )
                result.recycle()
                out
            }.getOrElse { result }
        } else {
            result
        }
        onProgress(100)
        return sharpened
    }

    // ------------------------------------------------------- offline path

    /** Instant pro enhancement + Lanczos x2, no model download required. */
    private suspend fun proFallback(src: Bitmap, onProgress: (Int) -> Unit): Bitmap {
        onProgress(5)
        val bounded = bounded(src, 8_000_000L)
        val w = bounded.width
        val h = bounded.height
        val outW = (w * 2).coerceAtMost(8192)
        val outH = (h * 2).coerceAtMost(8192)

        if (PicxelRustBridge.isNativeAvailable) {
            val rustResult = runCatching {
                val enhanced = PicxelRustBridge.rgbaBytesToBitmap(
                    PicxelRustBridge.superEnhance(bounded.toRgbaBytes(), w, h, 65),
                    w, h,
                )
                if (bounded !== src) bounded.recycle()
                onProgress(55)
                val up = PicxelRustBridge.rgbaBytesToBitmap(
                    PicxelRustBridge.resizeImage(enhanced.toRgbaBytes(), w, h, outW, outH),
                    outW, outH,
                )
                enhanced.recycle()
                onProgress(85)
                val sharp = PicxelRustBridge.rgbaBytesToBitmap(
                    PicxelRustBridge.applyEffect(up.toRgbaBytes(), outW, outH, "sharpen", 20, 0, 0, 0f),
                    outW, outH,
                )
                up.recycle()
                sharp
            }
            if (rustResult.isSuccess) {
                onProgress(100)
                return rustResult.getOrThrow()
            }
        }

        // Pure-Kotlin fallback (when Rust library is absent or fails):
        // smooth 2x upscale + subtle contrast/saturation clarity boost.
        onProgress(50)
        val scaled = Bitmap.createScaledBitmap(bounded, outW, outH, true)
        if (bounded !== src) bounded.recycle()
        val enhanced = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(enhanced)
        val cm = android.graphics.ColorMatrix().apply { setSaturation(1.12f) }
        val contrast = 1.08f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 4f
        val tone = android.graphics.ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        cm.postConcat(tone)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(cm)
        }
        c.drawBitmap(scaled, 0f, 0f, p)
        if (scaled !== enhanced) scaled.recycle()
        onProgress(100)
        return enhanced
    }
}
