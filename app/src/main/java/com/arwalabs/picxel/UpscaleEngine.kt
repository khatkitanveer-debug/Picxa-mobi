package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * AI Enhance engine.
 *
 *  - Primary: online Real-ESRGAN x2/x4 via a free public Hugging Face Space
 *    with a strict 45s timeout, live status text ("Uploading…",
 *    "Enhancing…", "Done") and a working Cancel button.
 *  - Instant zero-network fallback: pure-Rust Super-Enhance (adaptive
 *    bilateral denoise + gray-world white balance + auto tone +
 *    micro-contrast clarity + detail recovery) plus Lanczos x2, applied the
 *    moment the online call fails, times out or is cancelled — the tool
 *    never spins forever and always delivers a crisp result.
 */
class UpscaleEngine {

    /** @param scale 2 or 4 (Real-ESRGAN model scale). */
    suspend fun upscaleX2(
        src: Bitmap,
        scale: Int = 2,
        onProgress: (Int) -> Unit = {},
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        val bounded = bounded(src, 8_000_000L)
        onProgress(3)
        val online = try {
            ensureActive()
            onStatus("Uploading…")
            val out = OnlineAi.enhance(bounded, scale = scale, timeoutMs = 45_000L, onStatus = onStatus)
            ensureActive()
            onStatus("Done")
            onProgress(100)
            out
        } catch (ce: CancellationException) {
            if (ce is TimeoutCancellationException) {
                // strict 45s timeout hit — fall back to the instant engine
                onStatus("Online timed out — applying instant enhance")
                proFallback(bounded, src, onProgress)
            } else {
                // user pressed Cancel — stop immediately, apply nothing
                onProgress(0)
                throw ce
            }
        } catch (t: Throwable) {
            onStatus("Online failed — applying instant enhance")
            proFallback(bounded, src, onProgress)
        }
        online
    }

    /** Guard memory: never feed more than 8 MP into the engine. */
    private fun bounded(src: Bitmap, maxPixels: Long): Bitmap {
        val px = src.width.toLong() * src.height.toLong()
        return if (px <= maxPixels) src else {
            val s = kotlin.math.sqrt(maxPixels.toFloat() / px)
            Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(16), (src.height * s).toInt().coerceAtLeast(16), true)
        }
    }

    /** Instant pro enhancement + Lanczos x2, no network required. */
    private suspend fun proFallback(bounded: Bitmap, src: Bitmap, onProgress: (Int) -> Unit): Bitmap {
        onProgress(5)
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
            if (bounded !== src) bounded.recycle()
            if (rustResult.isSuccess) {
                onProgress(100)
                return rustResult.getOrThrow()
            }
        }

        // Pure-Kotlin fallback (when the Rust library is absent or fails):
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
