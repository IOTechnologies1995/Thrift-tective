package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

object ImageUtils {

    private const val MAX_ANALYSIS_DIMENSION = 1280
    private const val MAX_THUMBNAIL_DIMENSION = 640

    fun createTempCaptureUri(context: Context): Uri {
        val capturesDir = File(context.cacheDir, "captures").apply { mkdirs() }
        val imageFile = File(capturesDir, "scan_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            imageFile
        )
    }

    fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int = MAX_ANALYSIS_DIMENSION): Bitmap? {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            }
            val origW = boundsOptions.outWidth
            val origH = boundsOptions.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while (origW / sampleSize > maxDim * 2 || origH / sampleSize > maxDim * 2) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return null

            val rotated = rotateIfNeeded(context, uri, rawBitmap)
            scaleDownIfNeeded(rotated, maxDim, recycleSource = true)
        } catch (_: Exception) {
            null
        }
    }

    private fun rotateIfNeeded(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        return try {
            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) return bitmap

            val matrix = Matrix().apply { postRotate(degrees) }
            val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (result != bitmap) bitmap.recycle()
            result
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun scaleDownIfNeeded(
        bitmap: Bitmap,
        maxDim: Int,
        recycleSource: Boolean
    ): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDim && height <= maxDim) return bitmap

        val ratio = maxDim.toFloat() / maxOf(width, height).toFloat()
        val newW = (width * ratio).toInt().coerceAtLeast(1)
        val newH = (height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        if (recycleSource && scaled != bitmap) bitmap.recycle()
        return scaled
    }

    fun saveFindThumbnail(context: Context, findId: String, bitmap: Bitmap) {
        try {
            val scansDir = File(context.filesDir, "scans").apply { mkdirs() }
            val outFile = File(scansDir, "$findId.jpg")
            val thumb = scaleDownIfNeeded(bitmap, MAX_THUMBNAIL_DIMENSION, recycleSource = false)
            FileOutputStream(outFile).use { out ->
                thumb.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (thumb != bitmap) thumb.recycle()
        } catch (_: Exception) {
            // Non-fatal thumbnail caching error
        }
    }

    fun getFindThumbnailFile(context: Context, findId: String): File? {
        if (findId.isBlank()) return null
        val file = File(File(context.filesDir, "scans"), "$findId.jpg")
        return if (file.exists()) file else null
    }

    fun deleteFindThumbnail(context: Context, findId: String) {
        try {
            if (findId.isBlank()) return
            val file = File(File(context.filesDir, "scans"), "$findId.jpg")
            if (file.exists()) file.delete()
        } catch (_: Exception) {
            // Ignore cleanup failure
        }
    }
}
