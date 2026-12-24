package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Online AI inference client (free public Hugging Face Gradio Spaces) with a
 * small, fully editable settings store.
 *
 * Verified endpoints (anonymous, no token required):
 *  - Remove BG  : https://not-lain-background-removal.hf.space  fn "png"
 *                 (BRIA RMBG-2.0 matting, Image in -> transparent PNG out)
 *  - AI Enhance : https://nick088-real-esrgan-pytorch.hf.space  fn "predict"
 *                 (Real-ESRGAN, Image + scale "2"/"4"/"8" -> upscaled image)
 *
 * Protocol (Gradio HTTP API, both new "/gradio_api/..." and legacy "/..."
 * route prefixes are attempted):
 *  1. POST {base}{prefix}/upload           (multipart)  -> [server_path]
 *  2. POST {base}{prefix}/call/{fn}        {"data":[...]} -> {event_id}
 *  3. GET  {base}{prefix}/call/{fn}/{id}   SSE stream -> event: complete / error
 *  4. Download the returned file (url field, or {base}{prefix}/file={path})
 *
 * Every failure surfaces a real, readable error — the UI never spins forever:
 * calls run under a hard withTimeout and coroutines cancel the blocking IO.
 */
object OnlineAi {

    private const val TAG = "PicxelOnlineAi"

    /** Verified default endpoints + function names. */
    const val DEFAULT_RMBG_URL = "https://not-lain-background-removal.hf.space"
    const val DEFAULT_RMBG_FN = "png"
    const val DEFAULT_ENHANCE_URL = "https://nick088-real-esrgan-pytorch.hf.space"
    const val DEFAULT_ENHANCE_FN = "predict"

    private const val PREFS = "picxel_ai_settings"

    // ------------------------------------------------------------------ settings

    fun prefs() = AppContext.get().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

    fun rmbgUrl(): String = prefs().getString("rmbgUrl", DEFAULT_RMBG_URL)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_RMBG_URL
    fun rmbgFn(): String = prefs().getString("rmbgFn", DEFAULT_RMBG_FN)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_RMBG_FN
    fun enhanceUrl(): String = prefs().getString("enhanceUrl", DEFAULT_ENHANCE_URL)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_ENHANCE_URL
    fun enhanceFn(): String = prefs().getString("enhanceFn", DEFAULT_ENHANCE_FN)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_ENHANCE_FN

    /** Optional Bearer token for gated Spaces / HF Inference endpoints. */
    fun token(): String = prefs().getString("hfToken", "")?.trim().orEmpty()

    fun save(url: String? = null, fn: String? = null, enhanceUrl: String? = null, enhanceFn: String? = null, token: String? = null) {
        val e = prefs().edit()
        if (url != null) e.putString("rmbgUrl", url.trim())
        if (fn != null) e.putString("rmbgFn", fn.trim())
        if (enhanceUrl != null) e.putString("enhanceUrl", enhanceUrl.trim())
        if (enhanceFn != null) e.putString("enhanceFn", enhanceFn.trim())
        if (token != null) e.putString("hfToken", token.trim())
        e.apply()
    }

    // ------------------------------------------------------------------ public API

    /**
     * High-accuracy online background removal (BRIA RMBG-2.0 class matting).
     * Returns an RGBA bitmap with straight alpha. Hard timeout [timeoutMs].
     */
    suspend fun removeBackground(
        src: Bitmap,
        timeoutMs: Long = 60_000L,
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.IO) {
        val prepared = prepareUpload(src, 1536, png = true)
        onStatus("Uploading to the AI matting service…")
        val bytes = callImageEndpoint(rmbgUrl(), rmbgFn(), prepared, extraArgs = emptyList(), timeoutMs = timeoutMs, onStatus = onStatus)
        onStatus("Decoding result…")
        decodeResult(bytes, "background removal")
    }

    /**
     * Online AI Enhance (Real-ESRGAN x2/x4). Hard 45s timeout — on any
     * failure (network, quota, timeout) the caller falls back to the
     * instant offline engine, so the tool never spins forever.
     */
    suspend fun enhance(
        src: Bitmap,
        scale: Int = 2,
        timeoutMs: Long = 45_000L,
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.IO) {
        val prepared = prepareUpload(src, 1024, png = false)
        onStatus("Uploading to the AI enhance service…")
        val bytes = callImageEndpoint(
            enhanceUrl(), enhanceFn(), prepared,
            extraArgs = listOf(scale.toString()),
            timeoutMs = timeoutMs,
            onStatus = onStatus,
        )
        onStatus("Decoding result…")
        decodeResult(bytes, "AI enhance")
    }

    /** Readable one-line reason for timeouts, used by callers' catch blocks. */
    fun describeTimeout(e: Throwable): String =
        if (e is TimeoutCancellationException || e is java.util.concurrent.TimeoutException) {
            "The AI service took too long to respond. Check your connection or the endpoint in Settings > AI Settings."
        } else e.message ?: e.javaClass.simpleName

    // ------------------------------------------------------------------ transport

    private data class Prepared(val bytes: ByteArray, val mime: String, val name: String)

    /** Scale + compress the working bitmap for upload (RGBA-safe ARGB_8888). */
    private fun prepareUpload(src: Bitmap, maxSide: Int, png: Boolean): Prepared {
        val safe = if (src.config != Bitmap.Config.ARGB_8888) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else src
        val longSide = maxOf(safe.width, safe.height)
        val bmp = if (longSide > maxSide) {
            val s = maxSide.toFloat() / longSide
            Bitmap.createScaledBitmap(safe, (safe.width * s).toInt().coerceAtLeast(16), (safe.height * s).toInt().coerceAtLeast(16), true).also {
                if (it !== safe) safe.recycle()
            }
        } else safe
        val bos = ByteArrayOutputStream()
        val fmt = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        bmp.compress(fmt, if (png) 100 else 92, bos)
        return Prepared(bos.toByteArray(), if (png) "image/png" else "image/jpeg", if (png) "input.png" else "input.jpg")
    }

    /** One image-in -> file-out Gradio call with prefix fallback + hard timeout. */
    private suspend fun callImageEndpoint(
        baseUrl: String,
        fn: String,
        input: Prepared,
        extraArgs: List<String>,
        timeoutMs: Long,
        onStatus: (String) -> Unit,
    ): ByteArray = withTimeout(timeoutMs) {
        val ctx = currentCoroutineContext()
        val base = baseUrl.trimEnd('/')
        val prefixes = listOf("/gradio_api", "")
        var lastError: Exception? = null
        for (prefix in prefixes) {
            try {
                ctx.ensureActive()
                onStatus("Contacting the AI service…")
                val serverPath = uploadFile(base, prefix, input)
                ctx.ensureActive()
                onStatus("Processing — this can take a few seconds…")
                val eventId = submitCall(base, prefix, fn, serverPath, input.name, extraArgs)
                ctx.ensureActive()
                val dataUrl = pollResult(base, prefix, fn, eventId) { ctx.ensureActive() }
                ctx.ensureActive()
                onStatus("Fetching the result…")
                val bytes = downloadBytes(dataUrl) { ctx.ensureActive() }
                return@withTimeout bytes
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "endpoint attempt failed base=$base prefix=$prefix fn=$fn: ${e.message}")
                lastError = e
            }
        }
        throw IOException(
            "AI service request failed: ${lastError?.message ?: "unknown error"}. " +
                "Check the endpoint in Settings > AI Settings and try again.",
        )
    }

    private fun authHeader(): String? = token().takeIf { it.isNotEmpty() }?.let { "Bearer $it" }

    private fun open(url: String, method: String = "GET", timeoutMs: Int = 30_000): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Picxel-Android/1.0")
            authHeader()?.let { setRequestProperty("Authorization", it) }
        }
        return conn
    }

    /** Step 1: multipart upload; returns the server-side file path. */
    private fun uploadFile(base: String, prefix: String, input: Prepared): String {
        val boundary = "----picxel" + System.currentTimeMillis().toString(16)
        val conn = open("$base$prefix/upload", "POST", 60_000)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        conn.outputStream.use { os ->
            os.write(
                ("--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"files\"; filename=\"${input.name}\"\r\n" +
                    "Content-Type: ${input.mime}\r\n\r\n").toByteArray(),
            )
            os.write(input.bytes)
            os.write("\r\n--$boundary--\r\n".toByteArray())
            os.flush()
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            throw IOException("upload failed: HTTP $code ${conn.responseMessage.orEmpty().trim()} — ${body.take(160)}")
        }
        val arr = JSONArray(body)
        val path = arr.optString(0, "")
        if (path.isEmpty()) throw IOException("upload failed: service returned no file path")
        return path
    }

    /** Step 2: submit the queued call; returns the event id. */
    private fun submitCall(base: String, prefix: String, fn: String, serverPath: String, name: String, extraArgs: List<String>): String {
        val payload = JSONObject()
        val fileData = JSONObject()
            .put("path", serverPath)
            .put("orig_name", name)
            .put("meta", JSONObject().put("_type", "gradio.FileData"))
        val data = JSONArray().put(fileData)
        extraArgs.forEach { data.put(it) }
        payload.put("data", data)
        val conn = open("$base$prefix/call/$fn", "POST", 30_000)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            throw IOException("request rejected: HTTP $code ${conn.responseMessage.orEmpty().trim()} — ${body.take(160)}")
        }
        val eventId = JSONObject(body).optString("event_id", "")
        if (eventId.isEmpty()) throw IOException("service did not accept the job (no event id)")
        return eventId
    }

    /**
     * Step 3: stream the SSE result. Resolves to a file URL. Throws with the
     * space's own error text when the queue reports "error". The stream can
     * be re-opened safely (the job keeps running server-side), so a stalled
     * read is retried until the overall deadline passes; [checkCancel] runs
     * between lines so the Cancel button aborts promptly.
     */
    private fun pollResult(base: String, prefix: String, fn: String, eventId: String, checkCancel: () -> Unit): String {
        val deadline = System.currentTimeMillis() + 150_000L
        var lastError: Exception? = null
        while (System.currentTimeMillis() < deadline) {
            checkCancel()
            val conn = open("$base$prefix/call/$fn/$eventId", "GET", 35_000)
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                throw IOException("result stream failed: HTTP $code ${conn.responseMessage.orEmpty().trim()}")
            }
            try {
                conn.inputStream.bufferedReader().use { reader ->
                    var completed = false
                    while (true) {
                        val line = reader.readLine() ?: break
                        checkCancel()
                        val t = line.trim()
                        if (t.startsWith("event:")) {
                            completed = t.substringAfter("event:").trim() == "complete"
                            continue
                        }
                        if (t.startsWith("data:") && completed) {
                            val payload = t.substringAfter("data:").trim()
                            if (payload.isEmpty() || payload == "null") continue
                            return extractFileUrl(base, prefix, payload)
                        }
                    }
                }
                lastError = IOException("the AI service returned no result — it may be busy or out of free quota; try again shortly")
            } catch (e: SocketTimeoutException) {
                // stalled read — the SSE stream is re-openable, so retry
                lastError = e
            } finally {
                conn.disconnect()
            }
        }
        throw lastError ?: IOException("the AI service did not return a result in time")
    }

    /** Pull the first file entry out of the SSE "data" JSON payload. */
    private fun extractFileUrl(base: String, prefix: String, payload: String): String {
        var node: Any? = try { JSONArray(payload) } catch (_: Exception) { try { JSONObject(payload) } catch (_: Exception) { null } }
        // walk arrays / single-key objects down to the first FileData dict
        var depth = 0
        while (node != null && depth < 6) {
            when (node) {
                is JSONArray -> node = if (node.length() > 0) node.get(0) else null
                is JSONObject -> {
                    val url = node.optString("url", "")
                    if (url.isNotEmpty()) return url
                    val path = node.optString("path", "")
                    if (path.isNotEmpty()) return "$base$prefix/file=$path"
                    node = null
                }
                is String -> return if (node.startsWith("http")) node else "$base$prefix/file=$node"
                else -> node = null
            }
            depth++
        }
        throw IOException("unexpected AI service response: ${payload.take(160)}")
    }

    /** Step 4: download the produced file. */
    private fun downloadBytes(url: String, checkCancel: () -> Unit): ByteArray {
        val conn = open(url, "GET", 120_000)
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("result download failed: HTTP $code ${conn.responseMessage.orEmpty().trim()} ($url)")
        }
        val out = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                checkCancel()
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        conn.disconnect()
        val bytes = out.toByteArray()
        if (bytes.size < 64) throw IOException("AI service returned an empty result")
        return bytes
    }

    private fun decodeResult(bytes: ByteArray, what: String): Bitmap {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IOException("could not decode the $what result (unsupported image data)")
        val out = if (bmp.config != Bitmap.Config.ARGB_8888) {
            bmp.copy(Bitmap.Config.ARGB_8888, false).also { if (it !== bmp) bmp.recycle() }
        } else bmp
        return out
    }
}
