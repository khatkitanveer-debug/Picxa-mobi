package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.nio.ByteBuffer

/**
 * JNI bridge to the Rust native core (libpicxel_core.so).
 *
 * Contract:
 *  - Pixel buffers are straight (non-premultiplied) RGBA8, row-major, 4 bytes/pixel.
 *  - Masks are single-channel u8 buffers of width*height.
 *  - All coordinates/parameters are normalized 0..1 unless documented otherwise.
 */
object PicxelRustBridge {

    init {
        System.loadLibrary("picxel_core")
    }

    // ---------------------------------------------------------- core surface

    external fun version(): String

    // Tone / color
    external fun applyAdjust(pixels: ByteArray, width: Int, height: Int, json: String): ByteArray
    external fun applyEffect(
        pixels: ByteArray, width: Int, height: Int,
        effectId: String, strength: Int, fade: Int, blend: Int, angle: Float
    ): ByteArray
    external fun autoEnhance(pixels: ByteArray, width: Int, height: Int, strength: Int): ByteArray
    external fun superEnhance(pixels: ByteArray, width: Int, height: Int, strength: Int): ByteArray
    external fun applyCurves(
        pixels: ByteArray, width: Int, height: Int,
        master: String, r: String, g: String, b: String
    ): ByteArray
    external fun applyTiltShift(pixels: ByteArray, width: Int, height: Int, json: String): ByteArray

    // Geometry
    external fun rotateFine(pixels: ByteArray, width: Int, height: Int, angle: Float): ByteArray
    external fun flipImage(pixels: ByteArray, width: Int, height: Int, horizontal: Boolean): ByteArray
    external fun resizeImage(pixels: ByteArray, width: Int, height: Int, tw: Int, th: Int): ByteArray
    external fun applyPerspective(
        pixels: ByteArray, width: Int, height: Int,
        corners: String, outW: Int, outH: Int
    ): ByteArray
    external fun freeCrop(pixels: ByteArray, width: Int, height: Int, polygon: String): ByteArray
    external fun shapeCrop(pixels: ByteArray, width: Int, height: Int, shape: String, json: String): ByteArray

    // Mask-driven tools
    external fun applyDispersion(pixels: ByteArray, width: Int, height: Int, mask: ByteArray, json: String): ByteArray
    external fun applyMotionTrail(pixels: ByteArray, width: Int, height: Int, mask: ByteArray, json: String): ByteArray
    external fun applyWarp(pixels: ByteArray, width: Int, height: Int, json: String): ByteArray
    external fun cloneStamp(pixels: ByteArray, width: Int, height: Int, json: String): ByteArray
    external fun inpaintTelea(pixels: ByteArray, width: Int, height: Int, mask: ByteArray, radius: Int): ByteArray

    // Matting / blending / retouch
    external fun refineMatte(rgb: ByteArray, alpha: ByteArray, width: Int, height: Int, radius: Int, eps: Float): ByteArray
    external fun blendLayers(base: ByteArray, over: ByteArray, width: Int, height: Int, mode: String, opacity: Float): ByteArray
    external fun spotHeal(pixels: ByteArray, width: Int, height: Int, x: Float, y: Float, radius: Float): ByteArray
    external fun smoothSkin(pixels: ByteArray, width: Int, height: Int, strength: Float): ByteArray
    external fun dodgeRegion(pixels: ByteArray, width: Int, height: Int, x: Float, y: Float, radius: Float, strength: Float): ByteArray

    // Gallery / collage
    external fun collageLayout(
        mode: String, count: Int, canvasW: Float, canvasH: Float,
        seed: Long, border: Float, radius: Float, gap: Float
    ): String
    external fun computeFileHash(path: String, full: Boolean): String

    // ---------------------------------------------------------- conversions

    /**
     * Straight-alpha RGBA bytes -> Bitmap. When the content has transparency
     * the bytes are premultiplied first because Android bitmaps store
     * premultiplied ARGB_8888; PNG export then un-premultiplies correctly.
     */
    fun rgbaBytesToBitmap(bytes: ByteArray, width: Int, height: Int, hasAlpha: Boolean = false): Bitmap {
        val data = if (hasAlpha) premultiply(bytes) else bytes
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(data))
        if (hasAlpha) bmp.setHasAlpha(true)
        return bmp
    }

    private fun premultiply(bytes: ByteArray): ByteArray {
        val out = bytes.copyOf()
        var i = 0
        while (i < out.size) {
            val a = out[i + 3].toInt() and 0xFF
            if (a == 0) {
                out[i] = 0; out[i + 1] = 0; out[i + 2] = 0
            } else if (a < 255) {
                out[i] = ((out[i].toInt() and 0xFF) * a / 255).toByte()
                out[i + 1] = ((out[i + 1].toInt() and 0xFF) * a / 255).toByte()
                out[i + 2] = ((out[i + 2].toInt() and 0xFF) * a / 255).toByte()
            }
            i += 4
        }
        return out
    }

    /** Extract the alpha channel of a bitmap into a single-channel byte mask. */
    fun alphaMaskBytes(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h)
        for (i in out.indices) {
            out[i] = (pixels[i] ushr 24 and 0xFF).toByte()
        }
        return out
    }

    /** Build an RGBA byte buffer where RGB = color and A = mask (feathered layer). */
    fun maskToLayerBytes(mask: ByteArray, color: Int, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val r = (color shr 16 and 0xFF).toByte()
        val g = (color shr 8 and 0xFF).toByte()
        val b = (color and 0xFF).toByte()
        for (i in 0 until width * height) {
            out[i * 4] = r
            out[i * 4 + 1] = g
            out[i * 4 + 2] = b
            out[i * 4 + 3] = mask[i]
        }
        return out
    }

    // ---------------------------------------------------------- decode helpers

    /** Decode a content Uri with bounds checking and a max dimension cap. */
    fun decodeUri(uri: Uri, maxDim: Int = 1440): Bitmap? {
        val resolver = AppContext.get().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w / 2 >= maxDim || h / 2 >= maxDim) {
            w /= 2; h /= 2; sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        // refine to exactly maxDim with Lanczos3 in Rust when still bigger
        val longer = maxOf(decoded.width, decoded.height)
        return if (longer > maxDim) {
            val scale = maxDim.toFloat() / longer
            val tw = (decoded.width * scale).toInt().coerceAtLeast(1)
            val th = (decoded.height * scale).toInt().coerceAtLeast(1)
            val refined = resizeImage(decoded.toRgbaBytes(), decoded.width, decoded.height, tw, th)
            decoded.recycle()
            rgbaBytesToBitmap(refined, tw, th)
        } else {
            decoded
        }
    }
}

/**
 * Bitmap -> straight-alpha RGBA bytes. Handles the premultiplied internal
 * storage of ARGB_8888 so cutout math stays correct on semi-transparent
 * pixels; opaque photos pass through with zero extra work.
 *
 * NOTE: deliberately a TOP-LEVEL extension (not a member of the bridge
 * object) so every file in the package can call `bitmap.toRgbaBytes()`
 * without needing the bridge receiver in scope.
 */
fun Bitmap.toRgbaBytes(): ByteArray {
    val size = width * height * 4
    val buffer = ByteBuffer.allocate(size)
    copyPixelsToBuffer(buffer)
    val bytes = buffer.array()
    // Bitmap.hasAlpha() is a method, not a synthetic property: Kotlin only
    // synthesizes property accessors for get*/is* prefixes, so a bare
    // `hasAlpha` is a compile error ("Function invocation 'hasAlpha()' expected").
    if (!hasAlpha() || !isPremultiplied) return bytes
    var i = 0
    while (i < size) {
        val a = bytes[i + 3].toInt() and 0xFF
        if (a == 0) {
            bytes[i] = 0; bytes[i + 1] = 0; bytes[i + 2] = 0
        } else if (a < 255) {
            bytes[i] = (((bytes[i].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
            bytes[i + 1] = (((bytes[i + 1].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
            bytes[i + 2] = (((bytes[i + 2].toInt() and 0xFF) * 255) / a).coerceAtMost(255).toByte()
        }
        i += 4
    }
    return bytes
}
