package com.taldro.app.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

actual suspend fun compressForUpload(
    bytes: ByteArray,
    maxEdge: Int,
    quality: Int,
): ByteArray =
    withContext(Dispatchers.Default) {
        val decoded =
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: error("compressForUpload: those ${bytes.size} bytes are not a decodable image")
        val oriented = applyOrientation(decoded, orientationOf(bytes))
        val scaled = scaleToEdge(oriented, maxEdge)
        val out = ByteArrayOutputStream(bytes.size)
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        // The orientation is baked into the pixels now, so the re-encoded JPEG carries no EXIF at all.
        if (scaled !== oriented) scaled.recycle()
        if (oriented !== decoded) oriented.recycle()
        decoded.recycle()
        out.toByteArray()
    }

private fun orientationOf(bytes: ByteArray): Int =
    ExifInterface(ByteArrayInputStream(bytes))
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

private fun applyOrientation(
    source: Bitmap,
    orientation: Int,
): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return source
    }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun scaleToEdge(
    source: Bitmap,
    maxEdge: Int,
): Bitmap {
    val longest = max(source.width, source.height)
    if (longest <= maxEdge) return source
    val ratio = maxEdge.toFloat() / longest
    val width = (source.width * ratio).roundToInt().coerceAtLeast(1)
    val height = (source.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(source, width, height, true)
}
