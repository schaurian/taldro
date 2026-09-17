package com.taldro.app.platform

import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.test.runTest
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosSeamsTest {
    /** The engine is the seam TaldroClient runs on (spec 7.4). A stub that throws fails here. */
    @Test
    fun httpEngineIsDarwin() {
        val engine = httpEngine()
        assertTrue(engine.config is DarwinClientEngineConfig, "expected Darwin, got ${engine.config}")
        engine.close()
    }

    /** Spec 4.1: the token name is "<device model> (taldro)". A throwing stub fails sign-in. */
    @Test
    fun deviceModelIsNotEmpty() = assertTrue(deviceModel().isNotBlank())

    /** Spec 4.8: `settings.version` renders this verbatim. The test bundle has no version, so "unknown". */
    @Test
    fun appVersionIsReadable() = assertTrue(appVersion().isNotBlank())

    /** The real UIKit generators, on the simulator; the table itself is asserted in IosHapticsTest. */
    @Test
    fun theRealHapticsNeverThrows() {
        val h = haptics()
        h.enabled = true
        Feedback.entries.forEach { h.play(it, 1f) }
    }

    /**
     * Spec 6.5: the longest edge is scaled DOWN to maxEdge and never up, and the result is a JPEG.
     * The source is drawn here rather than loaded from a resource: the test bundle carries no assets.
     */
    @Test
    fun compressScalesDownAndReEncodesAsJpeg() =
        runTest {
            val source = solidJpeg(width = 400, height = 200)
            val out = compressForUpload(source, maxEdge = 100, quality = 80)
            assertTrue(out.size > 2, "empty output")
            // SOI marker: every JPEG starts FF D8. A PNG re-encode is 413/415 at the API.
            assertEquals(0xFF.toByte(), out[0])
            assertEquals(0xD8.toByte(), out[1])
            val image = UIImage.imageWithData(out.toNSData())!!
            assertEquals(100.0, image.size.useContents { width })
            assertEquals(50.0, image.size.useContents { height })
        }

    @Test
    fun compressNeverScalesUp() =
        runTest {
            val source = solidJpeg(width = 40, height = 20)
            val image = UIImage.imageWithData(compressForUpload(source, maxEdge = 4000, quality = 80).toNSData())!!
            assertEquals(40.0, image.size.useContents { width })
            assertEquals(20.0, image.size.useContents { height })
        }

    /**
     * An opaque image context is zero-filled, i.e. solid black; that is a perfectly good JPEG and the
     * tests above assert geometry and the SOI marker rather than pixels, so no colour is drawn into it.
     */
    private fun solidJpeg(
        width: Int,
        height: Int,
    ): ByteArray {
        UIGraphicsBeginImageContextWithOptions(CGSizeMake(width.toDouble(), height.toDouble()), true, 1.0)
        val image = UIGraphicsGetImageFromCurrentImageContext()!!
        UIGraphicsEndImageContext()
        return UIImageJPEGRepresentation(image, 1.0)!!.toByteArray()
    }
}
