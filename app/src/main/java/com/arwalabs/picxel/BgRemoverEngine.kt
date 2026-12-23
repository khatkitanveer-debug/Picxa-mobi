package com.arwalabs.picxel

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.exp

/**
 * Studio-grade background remover.
 *
 * Pipeline:
 *  1. ONNX segmentation network (U2-Netp fast / BiRefNet-class ultra) at its
 *     native input resolution with NNAPI acceleration.
 *  2. Bilinear alpha upscale back to the working resolution.
 *  3. Rust guided-filter edge refinement + color decontamination
 *     (PicxelRustBridge.refineMatte) - kills halo/fringe spill around hair,
 *     fur and metallic edges.
 */
class BgRemoverEngine(context: Context) {

    private val manager = AiModelManager(context)

    /**
     * @param src working bitmap (opaque).
     * @return RGBA bitmap with straight alpha; fully transparent background.
     * @throws IllegalStateException when the model is not downloaded — the UI
     *         checks first and offers the download sheet instead of silently
     *         streaming hundreds of MB in the background.
     */
    suspend fun removeBackground(
        src: Bitmap,
        model: AiModel,
        refine: Boolean = true,
        onProgress: (Int) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        manager.extractBundledIfPresent(model)
        if (!manager.isDownloaded(model)) {
            throw IllegalStateException(
                "The ${model.displayName} model is not ready yet — connect briefly to fetch it once, then it runs offline",
            )
        }
        onProgress(5)
        val session = OrtRuntime.sessionFor(model)
        val S = model.inputSize
        val w = src.width
        val h = src.height

        // -------- 1. network inference
        val scaled = Bitmap.createScaledBitmap(src, S, S, true)
        val px = IntArray(S * S)
        scaled.getPixels(px, 0, S, 0, 0, S, S)
        if (scaled !== src) scaled.recycle()

        val inputName = session.inputNames.first()
        val inp = FloatArray(3 * S * S)
        val mean = model.normalizeMean
        val std = model.normalizeStd
        for (i in 0 until S * S) {
            val p = px[i]
            inp[i] = ((p shr 16 and 0xFF) / 255f - mean[0]) / std[0]
            inp[S * S + i] = ((p shr 8 and 0xFF) / 255f - mean[1]) / std[1]
            inp[2 * S * S + i] = ((p and 0xFF) / 255f - mean[2]) / std[2]
        }
        val map = OrtRuntime.runWithFallback(
            model,
            mapOf(inputName to inp),
            mapOf(inputName to longArrayOf(1, 3, S.toLong(), S.toLong())),
        )
        onProgress(80)

        // -------- 2. alpha map -> bytes (sigmoid optional, clamp, upscale)
        val plane = (map.size / (S * S)).coerceAtLeast(1)
        val alphaSmall = ByteArray(S * S)
        for (i in 0 until S * S) {
            var v = map[(plane - 1) * S * S + i]
            if (model.applySigmoid) v = 1f / (1f + exp(-v))
            alphaSmall[i] = (v.coerceIn(0f, 1f) * 255f).toInt().toByte()
        }
        // pack alpha into an ARGB bitmap (R channel) so we can bilinear-scale it
        val alphaInts = IntArray(S * S)
        for (i in alphaSmall.indices) {
            val a = alphaSmall[i].toInt() and 0xFF
            alphaInts[i] = (0xFF shl 24) or (a shl 16)
        }
        val smallBmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        smallBmp.setPixels(alphaInts, 0, S, 0, 0, S, S)
        val bigBmp = Bitmap.createScaledBitmap(smallBmp, w, h, true)
        smallBmp.recycle()
        val bigPx = IntArray(w * h)
        bigBmp.getPixels(bigPx, 0, w, 0, 0, w, h)
        bigBmp.recycle()
        val alphaBytes = ByteArray(w * h)
        for (i in alphaBytes.indices) {
            alphaBytes[i] = (bigPx[i] shr 16 and 0xFF).toByte()
        }
        onProgress(88)

        // -------- 3. guided-filter refinement + decontamination (Rust, with Kotlin fallback)
        if (refine && PicxelRustBridge.isNativeAvailable) {
            val refined = runCatching {
                val outBytes = PicxelRustBridge.refineMatte(src.toRgbaBytes(), alphaBytes, w, h, radius = 6, eps = 0.0001f)
                PicxelRustBridge.rgbaBytesToBitmap(outBytes, w, h, hasAlpha = true)
            }
            if (refined.isSuccess) {
                onProgress(100)
                return@withContext refined.getOrThrow()
            }
        }
        val srcPx = IntArray(w * h)
        src.getPixels(srcPx, 0, w, 0, 0, w, h)
        for (i in alphaBytes.indices) {
            val a = alphaBytes[i].toInt() and 0xFF
            srcPx[i] = (a shl 24) or (srcPx[i] and 0x00FFFFFF)
        }
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        outBmp.setHasAlpha(true)
        outBmp.setPixels(srcPx, 0, w, 0, 0, w, h)
        onProgress(100)
        outBmp
    }
}
