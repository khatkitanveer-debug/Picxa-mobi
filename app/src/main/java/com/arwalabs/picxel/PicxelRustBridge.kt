package com.arwalabs.picxel

import android.graphics.Bitmap
import android.graphics.Canvas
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

    val isNativeAvailable: Boolean = try {
        System.loadLibrary("picxel_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    // ---------------------------------------------------------- core surface

    external fun version(): String

    // Tone / color
    external fun applyAdjust(pixels: ByteArray, width: Int, height: Int, json: String): ByteArray
    external fun autoAdjustParams(pixels: ByteArray, width: Int, height: Int): String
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
     * Guarantee a plain software ARGB_8888 bitmap before any Rust JNI call or
     * Canvas composition:
     *  - null / recycled inputs fail fast with a clear message (never a
     *    cryptic native crash);
     *  - HARDWARE / non-ARGB_8888 configs are copied through a software
     *    canvas so `copyPixelsToBuffer` and Rust pixel reads always succeed.
     */
    fun ensureSoftwareArgb8888(src: Bitmap?, ensureMutable: Boolean = false): Bitmap {
        requireNotNull(src) { "bitmap is null" }
        check(!src.isRecycled) { "bitmap was already recycled" }
        val cfg = src.config
        val needsCopy = cfg == null || cfg == Bitmap.Config.HARDWARE ||
            cfg != Bitmap.Config.ARGB_8888 || (ensureMutable && !src.isMutable)
        if (!needsCopy) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, null)
        return out
    }

    /**
     * Straight-alpha RGBA bytes -> Bitmap. When the content has transparency
     * the bytes are premultiplied first because Android bitmaps store
     * premultiplied ARGB_8888; PNG export then un-premultiplies correctly.
     *
     * Buffer sizes are validated eagerly: a native error (empty result)
     * surfaces as a clear IllegalArgumentException instead of an opaque
     * BufferUnderflowException deep inside the framework.
     */
    fun rgbaBytesToBitmap(bytes: ByteArray?, width: Int, height: Int, hasAlpha: Boolean = false): Bitmap {
        requireNotNull(bytes) {
            if (!isNativeAvailable) {
                "Native imaging core (libpicxel_core.so) is not loaded on this device"
            } else {
                "Native imaging core returned null for ${width}x${height} image"
            }
        }
        require(width > 0 && height > 0) { "invalid bitmap dimensions ${width}x${height}" }
        val need = width.toLong() * height.toLong() * 4L
        require(bytes.size.toLong() >= need) {
            "pixel buffer too small: ${bytes.size} bytes for ${width}x${height} (need $need) — " +
                "the native core returned an error"
        }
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

    /**
     * Decode any image Uri (MediaStore / Photo Picker / SEND intent / file)
     * safely and cap it at [maxDim]:
     *  - content:// streams are copied into an app-private temp file first —
     *    they are NEVER passed as raw paths to BitmapFactory or Rust;
     *  - EXIF orientation is applied;
     *  - the result is mutable ARGB_8888.
     * Returns null on failure; call [ImageImport.import] to get the reason.
     */
    fun decodeUri(uri: Uri, maxDim: Int = 1440): Bitmap? =
        ImageImport.import(AppContext.get(), uri, maxDim).bitmap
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
    val safe = PicxelRustBridge.ensureSoftwareArgb8888(this)
    val size = safe.width * safe.height * 4
    require(size > 0) { "bitmap has zero pixels (${safe.width}x${safe.height})" }
    val buffer = ByteBuffer.allocate(size)
    safe.copyPixelsToBuffer(buffer)
    val bytes = buffer.array()
    // Bitmap.hasAlpha() is a method, not a synthetic property: Kotlin only
    // synthesizes property accessors for get*/is* prefixes, so a bare
    // `hasAlpha` is a compile error ("Function invocation 'hasAlpha()' expected").
    if (!safe.hasAlpha() || !safe.isPremultiplied) return bytes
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
