package com.arwalabs.picxel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Precision object remover.
 *
 * Workflow: the user paints a semi-transparent red mask; we compute the mask
 * bounding box, pad it, and either
 *  - run LaMa (ONNX) on the cropped patch and feather-blend the inpainted
 *    result back at original resolution (untouched pixels lose ZERO
 *    sharpness), or
 *  - fall back to pure-Rust Telea inpainting for instant zero-download
 *    removal of blemishes, dust, wires and small defects.
 */
class ObjectRemoverEngine(context: Context) {

    private val manager = AiModelManager(context)

    /**
     * @param src  full/proxy working bitmap (opaque).
     * @param mask same-dims bitmap where painted pixels have alpha > 0.
     * @param useAi when true and LaMa is downloaded, run the network; else Telea.
     */
    suspend fun remove(
        src: Bitmap,
        mask: Bitmap,
        useAi: Boolean,
        onProgress: (Int) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        val w = src.width
        val h = src.height
        require(mask.width == w && mask.height == h) { "mask must match source dims" }

        // -------- 1. mask bytes + bounding box
        val maskBytes = PicxelRustBridge.alphaMaskBytes(mask)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (maskBytes[row + x].toInt() and 0xFF > 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return@withContext src.copy(Bitmap.Config.ARGB_8888, false)

        // -------- 2. padded crop
        val pad = (0.30f * maxOf(maxX - minX, maxY - minY)).toInt().coerceAtLeast(48)
        val x0 = (minX - pad).coerceAtLeast(0)
        val y0 = (minY - pad).coerceAtLeast(0)
        val x1 = (maxX + pad).coerceAtMost(w - 1)
        val y1 = (maxY + pad).coerceAtMost(h - 1)
        val cw = x1 - x0 + 1
        val ch = y1 - y0 + 1

        val cropBytes = PicxelRustBridge.rgbaBytesToBitmap(
            src.toRgbaBytes(), w, h
        ).let { full -> Bitmap.createBitmap(full, x0, y0, cw, ch) }
        // note: toRgbaBytes of src repeated per call is heavy on export path;
        // acceptable for a one-shot removal operation.

        // -------- 3. inpaint the crop: LaMa when downloaded, Telea otherwise.
        //        A LaMa runtime failure (NNAPI / session / corrupt output)
        //        also falls back to Telea instead of erroring out.
        val fixedCrop: Bitmap
        val lama = AiModels.OBJ_LAMA
        if (useAi && manager.isDownloaded(lama)) {
            onProgress(5)
            fixedCrop = try {
                runLama(cropBytes, mask, x0, y0, cw, ch, onProgress)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                onProgress(30)
                teleaInpaintCrop(cropBytes, maskBytes, x0, y0, cw, ch, w)
            }
        } else {
            onProgress(30)
            fixedCrop = teleaInpaintCrop(cropBytes, maskBytes, x0, y0, cw, ch, w)
        }
        cropBytes.recycle()
        onProgress(85)

        // -------- 4. feathered paste back at original resolution
        val feather = featherMask(maskBytes, w, h, x0, y0, cw, ch)
        val baseCrop = Bitmap.createBitmap(
            PicxelRustBridge.rgbaBytesToBitmap(src.toRgbaBytes(), w, h),
            x0, y0, cw, ch,
        )
        val layerBytes = ByteArray(cw * ch * 4)
        val fixedRaw = fixedCrop.toRgbaBytes()
        for (i in 0 until cw * ch) {
            val a = feather[i].toInt() and 0xFF
            layerBytes[i * 4] = fixedRaw[i * 4]
            layerBytes[i * 4 + 1] = fixedRaw[i * 4 + 1]
            layerBytes[i * 4 + 2] = fixedRaw[i * 4 + 2]
            layerBytes[i * 4 + 3] = a.toByte()
        }
        val layerBmp = PicxelRustBridge.rgbaBytesToBitmap(layerBytes, cw, ch, hasAlpha = true)
        val blendedCrop = PicxelRustBridge.rgbaBytesToBitmap(
            PicxelRustBridge.blendLayers(baseCrop.toRgbaBytes(), layerBmp.toRgbaBytes(), cw, ch, "normal", 1.0f),
            cw, ch,
        )
        baseCrop.recycle()
        layerBmp.recycle()
        fixedCrop.recycle()
        onProgress(95)

        val result = src.copy(Bitmap.Config.ARGB_8888, false)
        val canvas = android.graphics.Canvas(result)
        canvas.drawBitmap(blendedCrop, x0.toFloat(), y0.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        blendedCrop.recycle()
        onProgress(100)
        result
    }

    /** Instant Rust Telea inpainting over the padded crop (offline path). */
    private fun teleaInpaintCrop(
        crop: Bitmap,
        maskBytes: ByteArray,
        x0: Int, y0: Int, cw: Int, ch: Int,
        w: Int,
    ): Bitmap {
        val cropMask = ByteArray(cw * ch)
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                cropMask[y * cw + x] = maskBytes[(y0 + y) * w + (x0 + x)]
            }
        }
        val out = PicxelRustBridge.inpaintTelea(crop.toRgbaBytes(), cw, ch, cropMask, 8)
        return PicxelRustBridge.rgbaBytesToBitmap(out, cw, ch)
    }

    /** Run LaMa on the padded crop, resized to the network input, then back. */
    private fun runLama(
        crop: Bitmap,
        fullMask: Bitmap,
        x0: Int, y0: Int, cw: Int, ch: Int,
        onProgress: (Int) -> Unit,
    ): Bitmap {
        val model = AiModels.OBJ_LAMA
        val session = OrtRuntime.sessionFor(model)
        val S = model.inputSize
        val inputNames = session.inputNames.toList()
        val imageName = inputNames.firstOrNull { it.contains("image", true) } ?: inputNames[0]
        val maskName = inputNames.firstOrNull { it.contains("mask", true) } ?: inputNames.getOrNull(1) ?: inputNames[0]

        // crop-local mask
        val maskCrop = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val mc = android.graphics.Canvas(maskCrop)
        mc.drawBitmap(fullMask, -x0.toFloat(), -y0.toFloat(), null)

        val imgScaled = Bitmap.createScaledBitmap(crop, S, S, true)
        val mskScaled = Bitmap.createScaledBitmap(maskCrop, S, S, true)

        val imgPx = IntArray(S * S)
        imgScaled.getPixels(imgPx, 0, S, 0, 0, S, S)
        val mskPx = IntArray(S * S)
        mskScaled.getPixels(mskPx, 0, S, 0, 0, S, S)

        val img = FloatArray(3 * S * S)
        val msk = FloatArray(S * S)
        for (i in 0 until S * S) {
            val p = imgPx[i]
            img[i] = (p shr 16 and 0xFF) / 255f
            img[S * S + i] = (p shr 8 and 0xFF) / 255f
            img[2 * S * S + i] = (p and 0xFF) / 255f
            msk[i] = if ((mskPx[i] ushr 24 and 0xFF) > 40) 1f else 0f
        }
        imgScaled.recycle()
        mskScaled.recycle()
        maskCrop.recycle()

        onProgress(20)
        val shape = longArrayOf(1, 3, S.toLong(), S.toLong())
        val mshape = longArrayOf(1, 1, S.toLong(), S.toLong())
        val out = OrtRuntime.runWithFallback(
            model,
            mapOf(imageName to img, maskName to msk),
            mapOf(imageName to shape, maskName to mshape),
        )
        onProgress(70)

        // output -> bitmap (RGB 0..1) then scale back to crop dims
        val plane = out.size / (S * S)
        val px = IntArray(S * S)
        for (i in 0 until S * S) {
            val r = (out[i].coerceIn(0f, 1f) * 255f).toInt()
            val g = (out[plane * S * S + i].coerceIn(0f, 1f) * 255f).toInt()
            val b = (out[2 * plane * S * S + i].coerceIn(0f, 1f) * 255f).toInt()
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bmpS = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        bmpS.setPixels(px, 0, S, 0, 0, S, S)
        val back = Bitmap.createScaledBitmap(bmpS, cw, ch, true)
        bmpS.recycle()
        return back
    }

    /** Box-blur the mask crop for a feathered transition band. */
    private fun featherMask(full: ByteArray, w: Int, h: Int, x0: Int, y0: Int, cw: Int, ch: Int): ByteArray {
        val crop = ByteArray(cw * ch)
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                crop[y * cw + x] = full[(y0 + y) * w + (x0 + x)]
            }
        }
        val r = 6
        val out = ByteArray(cw * ch)
        // horizontal pass then vertical pass on Int alpha
        var tmp = IntArray(cw * ch)
        for (i in crop.indices) tmp[i] = crop[i].toInt() and 0xFF
        val acc = IntArray(cw * ch)
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                var sum = 0
                var cnt = 0
                for (dx in -r..r) {
                    val xx = (x + dx).coerceIn(0, cw - 1)
                    sum += tmp[y * cw + xx]; cnt++
                }
                acc[y * cw + x] = sum / cnt
            }
        }
        for (y in 0 until ch) {
            for (x in 0 until cw) {
                var sum = 0
                var cnt = 0
                for (dy in -r..r) {
                    val yy = (y + dy).coerceIn(0, ch - 1)
                    sum += acc[yy * cw + x]; cnt++
                }
                // boost to saturate the core while keeping soft edges
                val v = ((sum / cnt) * 1.9f).toInt().coerceIn(0, 255)
                out[y * cw + x] = v.toByte()
            }
        }
        tmp = IntArray(0)
        return out
    }

    companion object {
        /** Build a paintable mask bitmap of the given size. */
        fun newMask(w: Int, h: Int): Bitmap =
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.TRANSPARENT) }

        /** Standard brush for painting/erasing the red mask. */
        fun maskPaint(color: Int, size: Float, erase: Boolean): Paint = Paint().apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = size
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
            if (erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
    }
}
