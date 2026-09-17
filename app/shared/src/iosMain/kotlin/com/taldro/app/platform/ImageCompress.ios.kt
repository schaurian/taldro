package com.taldro.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Spec 6.5's three rules over UIKit. Orientation needs no branch of its own: `UIImage` carries the EXIF
 * orientation as `imageOrientation` and `drawInRect` applies it, so drawing into a fresh context is what
 * bakes it into the pixels — the same end state the Android actual reaches with an explicit `Matrix`.
 * The re-encoded JPEG therefore carries no EXIF at all, as on Android.
 *
 * `scale = 1.0` in the context, not the screen's: a 3x device would otherwise produce a 300 px image for
 * a 100 px request and the API would see three times the bytes the caller asked for.
 */
@OptIn(ExperimentalForeignApi::class)
actual suspend fun compressForUpload(
    bytes: ByteArray,
    maxEdge: Int,
    quality: Int,
): ByteArray =
    withContext(Dispatchers.Default) {
        val decoded =
            UIImage.imageWithData(bytes.toNSData())
                ?: error("compressForUpload: those ${bytes.size} bytes are not a decodable image")
        val width = decoded.size.useContents { width }
        val height = decoded.size.useContents { height }
        val longest = max(width, height)
        // Never up (6.5): a photo already under the cap is re-encoded at its own size, not enlarged.
        val ratio = if (longest <= maxEdge) 1.0 else maxEdge.toDouble() / longest
        val targetWidth = (width * ratio).roundToInt().coerceAtLeast(1).toDouble()
        val targetHeight = (height * ratio).roundToInt().coerceAtLeast(1).toDouble()
        UIGraphicsBeginImageContextWithOptions(CGSizeMake(targetWidth, targetHeight), true, 1.0)
        decoded.drawInRect(CGRectMake(0.0, 0.0, targetWidth, targetHeight))
        val scaled = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()
        val jpeg =
            UIImageJPEGRepresentation(
                scaled ?: error("compressForUpload: the image context produced nothing"),
                quality.coerceIn(1, 100) / 100.0,
            ) ?: error("compressForUpload: the scaled image could not be JPEG-encoded")
        jpeg.toByteArray()
    }
