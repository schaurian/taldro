package com.taldro.app.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageCompressTest {
    /** A gradient, not a flat colour: a flat JPEG compresses to nothing and the size case would prove nothing. */
    private fun jpeg(
        width: Int,
        height: Int,
        quality: Int = 95,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (x in 0 until width step 4) {
            for (y in 0 until height step 4) {
                bitmap.setPixel(x, y, (0xFF shl 24) or ((x * 7) and 0xFF shl 16) or ((y * 13) and 0xFF shl 8) or 0x40)
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun withOrientation(
        bytes: ByteArray,
        orientation: Int,
    ): ByteArray {
        val file = File.createTempFile("taldro-exif", ".jpg")
        file.writeBytes(bytes)
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        val stamped = file.readBytes()
        file.delete()
        return stamped
    }

    private fun bounds(bytes: ByteArray): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth to options.outHeight
    }

    @Test
    fun scalesTheLongestEdgeTo2048() =
        runTest {
            val (width, height) = bounds(compressForUpload(jpeg(3000, 2000), 2048, 85))
            assertEquals(2048, max(width, height))
            assertEquals(1365, height)
            assertEquals(2048, width)
        }

    @Test
    fun leavesASmallImageAtItsOwnSize() =
        runTest {
            val (width, height) = bounds(compressForUpload(jpeg(800, 600), 2048, 85))
            assertEquals(800, width)
            assertEquals(600, height)
        }

    @Test
    fun appliesExifOrientationAndClearsTheTag() =
        runTest {
            val landscapeTaggedPortrait = withOrientation(jpeg(1200, 600), ExifInterface.ORIENTATION_ROTATE_90)
            val out = compressForUpload(landscapeTaggedPortrait, 2048, 85)

            val (width, height) = bounds(out)
            assertEquals(600, width)
            assertEquals(1200, height)
            // The rotation is in the pixels now, so nothing in the file may ask a viewer to rotate or flip again.
            // A JPEG with no orientation tag reads as ORIENTATION_UNDEFINED (0), not NORMAL: ExifInterface fills it in.
            val exif = ExifInterface(ByteArrayInputStream(out))
            assertEquals(0, exif.rotationDegrees)
            assertFalse(exif.isFlipped)
        }

    @Test
    fun staysUnderTwoMegabytes() =
        runTest {
            val out = compressForUpload(jpeg(4000, 3000, quality = 100), 2048, 85)
            assertTrue(out.size < 2 * 1024 * 1024, "compressed to ${out.size} bytes")
        }
}
