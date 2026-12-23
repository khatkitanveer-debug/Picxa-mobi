package com.arwalabs.picxel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Robust image importer for every way a photo can enter Picxel:
 * gallery (MediaStore), Android Photo Picker, SEND/VIEW intents, file paths.
 *
 * Guarantees (fixes the "Could not open image" failure class):
 *  - `content://` URIs are NEVER treated as filesystem paths: the stream is
 *    copied via [Context.getContentResolver].openInputStream into an
 *    app-private cache file, and only that local file is handed to
 *    BitmapFactory/ExifInterface/Rust.
 *  - EXIF orientation is applied, so portrait photos load upright instead of
 *    sideways.
 *  - The decoded bitmap is mutable ARGB_8888 (software config), so Canvas
 *    drawing and Rust pixel reads always succeed.
 *  - Long side is capped at [maxDim] via inSampleSize (power-of-two decode)
 *    plus the Rust Lanczos refine pass.
 *  - Every failure returns a human-readable reason (SecurityException,
 *    missing stream, corrupt data, cloud-only photo, OOM...) instead of a
 *    generic message.
 */
object ImageImport {

    private const val TAG = "PicxelImport"
    private const val BUFFER_SIZE = 1 shl 16

    /** @param error human-readable failure reason; null when bitmap is ready */
    data class Result(val bitmap: Bitmap?, val error: String?)

    fun import(context: Context, uri: Uri, maxDim: Int): Result {
        // 0. Best-effort persistable read permission: Photo Picker / SEND
        //    grants can outlive the current process only if persisted.
        //    MediaStore grants are one-shot — the try/catch keeps this safe.
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Not a persistable grant — the one-shot grant covers this read.
        } catch (_: Exception) {
            // Never fatal.
        }

        // 1. Copy the content stream into an app-private temp file.
        val tmp = File(context.cacheDir, "import_${System.nanoTime()}.img")
        try {
            val stream: InputStream = try {
                context.contentResolver.openInputStream(uri)
            } catch (e: SecurityException) {
                Log.e(TAG, "openInputStream denied for $uri", e)
                return Result(null, "Permission denied for this photo — re-select it from the gallery")
            } catch (e: FileNotFoundException) {
                Log.e(TAG, "photo missing for $uri", e)
                return Result(null, "Photo is no longer available on this device (cloud or removed)")
            } catch (e: IOException) {
                Log.e(TAG, "openInputStream I/O failed for $uri", e)
                return Result(null, "Could not read the photo stream: ${e.message ?: "I/O error"}")
            } ?: run {
                Log.e(TAG, "openInputStream returned null for $uri")
                return Result(null, "The photo provider returned no data (null stream)")
            }

            try {
                stream.use { input ->
                    tmp.outputStream().buffered(BUFFER_SIZE).use { output ->
                        input.copyTo(output, BUFFER_SIZE)
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "stream copy failed for $uri", e)
                return Result(null, "Could not copy the photo: ${e.message ?: "I/O error"}")
            }
            if (tmp.length() == 0L) {
                return Result(null, "The selected photo is empty (0 bytes)")
            }

            // 2. EXIF orientation (read from the temp file before decoding).
            //    androidx.exifinterface has no static fromFile(); the String
            //    constructor reads EXIF from the filesystem path. IOException
            //    (missing/unreadable file) is caught below — EXIF is optional.
            val orientation: Int = try {
                ExifInterface(tmp.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL // EXIF is optional metadata
            }

            // 3. Bounds pass, then a power-of-two inSampleSize decode.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Log.e(TAG, "decoder rejected ${tmp.length()} bytes from $uri (mime=${bounds.outMimeType})")
                return Result(null, "Unsupported or corrupt image format")
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDim)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = try {
                BitmapFactory.decodeFile(tmp.absolutePath, opts)
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "OOM decoding $uri", e)
                return Result(null, "Not enough memory to open this photo")
            } ?: run {
                Log.e(TAG, "decodeFile returned null for $uri (sample=${opts.inSampleSize})")
                return Result(null, "The decoder could not read this photo")
            }

            // 4. EXIF rotation / flips.
            val oriented = applyExif(decoded, orientation)

            // 5. Guarantee mutable ARGB_8888 so Canvas(...) and pixel reads work.
            val mutable = if (oriented.config == Bitmap.Config.ARGB_8888 && oriented.isMutable) {
                oriented
            } else {
                val copy = oriented.copy(Bitmap.Config.ARGB_8888, true)
                if (copy !== oriented) oriented.recycle()
                copy
            }

            // 6. Refine to exactly maxDim with the Rust Lanczos resampler
            //    (best effort — on native failure keep the sample decode).
            return Result(refine(mutable, maxDim), null)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM importing $uri", e)
            return Result(null, "Not enough memory to open this photo")
        } catch (e: Exception) {
            Log.e(TAG, "import failed for $uri", e)
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            return Result(null, "Could not open image — $detail")
        } finally {
            tmp.delete()
        }
    }

    /** Power-of-two sample size keeping both sides below 2 x [maxDim]. */
    private fun sampleSizeFor(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        var sw = w
        var sh = h
        while (sw / 2 >= maxDim || sh / 2 >= maxDim) {
            sw /= 2
            sh /= 2
            sample *= 2
        }
        return sample
    }

    /** Rotate/flip per EXIF orientation so the photo is stored upright. */
    private fun applyExif(bmp: Bitmap, orientation: Int): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return bmp
        }
        var degrees = 0f
        var flipH = false
        var flipV = false
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> degrees = 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> degrees = 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> degrees = 270f
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flipH = true
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> flipV = true
            ExifInterface.ORIENTATION_TRANSPOSE -> { degrees = 90f; flipH = true }
            ExifInterface.ORIENTATION_TRANSVERSE -> { degrees = 270f; flipH = true }
        }
        val m = Matrix()
        m.postRotate(degrees)
        if (flipH) m.postScale(-1f, 1f)
        if (flipV) m.postScale(1f, -1f)
        return try {
            val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (out !== bmp) bmp.recycle()
            out
        } catch (_: Throwable) {
            bmp
        }
    }

    /** Lanczos downscale to exactly [maxDim] through the Rust core. */
    private fun refine(bmp: Bitmap, maxDim: Int): Bitmap {
        val longer = maxOf(bmp.width, bmp.height)
        if (longer <= maxDim) return bmp
        return try {
            val scale = maxDim.toFloat() / longer
            val tw = (bmp.width * scale).toInt().coerceAtLeast(1)
            val th = (bmp.height * scale).toInt().coerceAtLeast(1)
            val out = PicxelRustBridge.rgbaBytesToBitmap(
                PicxelRustBridge.resizeImage(bmp.toRgbaBytes(), bmp.width, bmp.height, tw, th),
                tw, th,
            )
            bmp.recycle()
            out
        } catch (t: Throwable) {
            Log.w(TAG, "Lanczos refine failed; keeping sample-decoded bitmap", t)
            bmp
        }
    }
}
