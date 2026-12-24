package com.arwalabs.picxel

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

/**
 * Studio-grade background remover, powered by high-accuracy online matting
 * (BRIA RMBG-2.0 class model via a free public Hugging Face Space — hair,
 * fur, glass and clothing edges are preserved far better than the old
 * bundled U2-Netp).
 *
 * Pipeline:
 *  1. Online matting call (60s hard timeout, real status text, cancellable).
 *  2. Rust guided-filter edge refinement + color decontamination
 *     (PicxelRustBridge.refineMatte) to kill halo/fringe spill around edges.
 */
class BgRemoverEngine {

    /**
     * @param src working bitmap (opaque).
     * @return RGBA bitmap with straight alpha; fully transparent background.
     * @throws IOException / IllegalStateException with a clean, readable
     *         message when the online service is unreachable — the UI shows
     *         it verbatim (never a blank screen or silent no-op).
     */
    suspend fun removeBackground(
        src: Bitmap,
        refine: Boolean = true,
        onStatus: (String) -> Unit = {},
        onProgress: (Int) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        onProgress(5)
        val cut = try {
            OnlineAi.removeBackground(src, timeoutMs = 60_000L, onStatus = onStatus)
        } catch (ce: CancellationException) {
            if (ce is TimeoutCancellationException) {
                // hard timeout — a real error, not a user cancel
                onProgress(0)
                throw IllegalStateException(OnlineAi.describeTimeout(ce), ce)
            }
            throw ce
        } catch (t: Throwable) {
            onProgress(0)
            throw IllegalStateException(OnlineAi.describeTimeout(t), t)
        }
        onProgress(80)

        // match the working resolution (the service returns the uploaded size)
        val w = src.width
        val h = src.height
        val sized = if (cut.width != w || cut.height != h) {
            Bitmap.createScaledBitmap(cut, w, h, true).also { if (it !== cut) cut.recycle() }
        } else cut
        onProgress(88)

        // guided-filter refinement + decontamination (Rust, with Kotlin fallback)
        if (refine && PicxelRustBridge.isNativeAvailable) {
            val alphaBytes = ByteArray(w * h)
            val px = IntArray(w * h)
            sized.getPixels(px, 0, w, 0, 0, w, h)
            for (i in alphaBytes.indices) alphaBytes[i] = (px[i] ushr 24 and 0xFF).toByte()
            val refined = runCatching {
                val outBytes = PicxelRustBridge.refineMatte(src.toRgbaBytes(), alphaBytes, w, h, radius = 6, eps = 0.0001f)
                PicxelRustBridge.rgbaBytesToBitmap(outBytes, w, h, hasAlpha = true)
            }
            if (refined.isSuccess) {
                sized.recycle()
                onProgress(100)
                return@withContext refined.getOrThrow()
            }
        }
        onProgress(100)
        sized
    }
}
