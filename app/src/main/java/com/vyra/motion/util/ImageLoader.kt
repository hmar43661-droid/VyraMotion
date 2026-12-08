package com.vyra.motion.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import kotlin.math.max

/**
 * Turns a picture from the gallery into an upright ARGB_8888 bitmap that is small enough for the GPU.
 * Call [decode] from a background thread: reading a large photo takes noticeable time.
 */
object ImageLoader {

    class Decoded(
        /** Upright (EXIF rotation already applied), longest side at most the requested maximum. */
        val bitmap: Bitmap,
        val name: String
    )

    /** Longest side the engine accepts for one picture. 2048 is the smallest texture size every OpenGL ES 3 GPU supports. */
    const val MAX_SIDE = 2048

    /** Returns null if the file cannot be read or decoded (unsupported format, corrupt file, out of memory). */
    fun decode(context: Context, uri: Uri, maxSide: Int = MAX_SIDE): Decoded? {
        return try {
            decodeOrThrow(context, uri, maxSide)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun decodeOrThrow(context: Context, uri: Uri, maxSide: Int): Decoded? {
        val resolver = context.contentResolver

        // 1) Read only the size.
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 2) Camera photos are often stored sideways with an EXIF "rotate me" tag.
        var orientation = ExifInterface.ORIENTATION_NORMAL
        try {
            resolver.openInputStream(uri)?.use {
                orientation = ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            }
        } catch (e: Exception) {
            // no EXIF data (PNG, screenshots...): treat as upright
        }

        // 3) Decode at a power-of-two reduction, then finish the exact resize below.
        val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSide)
        val options = BitmapFactory.Options()
        options.inSampleSize = sample
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null

        // 4) Rotate/flip upright and shrink to the limit in one pass.
        val matrix = Matrix()
        applyOrientation(matrix, orientation)
        val longest = max(decoded.width, decoded.height)
        if (longest > maxSide) {
            val s = maxSide.toFloat() / longest
            matrix.postScale(s, s)
        }
        var result = decoded
        if (!matrix.isIdentity) {
            result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (result !== decoded) decoded.recycle()
        }
        if (result.config != Bitmap.Config.ARGB_8888) {
            val converted = result.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            result.recycle()
            result = converted
        }
        return Decoded(result, displayName(context, uri))
    }

    /** Smallest power of two that brings the longest side down to under twice [maxSide]. */
    fun sampleSizeFor(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        val longest = max(width, height)
        while (longest / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** The EXIF orientation values as matrix operations (the standard mapping). */
    private fun applyOrientation(matrix: Matrix, orientation: Int) {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> { /* upright */ }
        }
    }

    /** The file name the gallery shows, or a generic name. */
    fun displayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (e: Exception) {
            // fall through
        }
        return "Image"
    }

    /** A small copy for the timeline strip (kept in memory next to the clip). */
    fun thumbnail(source: Bitmap, height: Int): Bitmap {
        val scale = height.toFloat() / source.height
        val width = max(1, Math.round(source.width * scale))
        val scaled = Bitmap.createScaledBitmap(source, width, height, true)
        // createScaledBitmap may hand back the very same bitmap; callers recycle the source afterwards.
        return if (scaled === source) source.copy(Bitmap.Config.ARGB_8888, false) ?: source else scaled
    }
}
