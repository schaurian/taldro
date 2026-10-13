package com.taldro.app.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer

/** One decode: the payload as the code carries it and its format in the debug overlay's words. */
data class DecodedCode(
    val value: String,
    val format: String,
)

/**
 * The camera's decoder: zxing, entirely on the device (owner decision 2026-10-13 — no Google ML Kit, so nothing
 * about a scan reaches Google). Pure JVM, so `ZxingFrameDecoderTest` drives it with zxing-encoded frames.
 *
 * One instance per analysis use case, called from ONE thread: the readers and the two frame buffers are reused
 * across frames, so a low-end phone allocates nothing per frame once the first one is in.
 *
 * A frame is the luminance (Y) plane of CameraX's `YUV_420_888`, in sensor orientation. Two attempts:
 *  1. every format on the frame as the user sees it ([rotationDegrees] applied) — a QR code reads at any angle,
 *     and a product barcode is usually held level with the screen;
 *  2. the 1D formats only on the perpendicular frame — zxing's 1D readers scan rows, so a barcode the user holds
 *     upright is read here. 180 degrees needs no attempt of its own: the 1D readers also try each row reversed.
 */
class ZxingFrameDecoder {
    private val all = reader(FORMATS)
    private val oneD = reader(FORMATS.filter { it in ONE_D })
    private var upright = ByteArray(0)
    private var turned = ByteArray(0)

    /**
     * [luma] is read from its position, [rowStride] bytes per row (CameraX pads rows), [width] x [height]
     * pixels. Answers null when no code is in the frame.
     */
    fun decode(
        luma: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        rotationDegrees: Int,
    ): DecodedCode? {
        upright = sized(upright, width * height)
        val start = luma.position()
        for (row in 0 until height) {
            luma.position(start + row * rowStride)
            luma.get(upright, row * width, width)
        }
        luma.position(start)
        // The frame as the user sees it: the sensor frame for 0/180, the turned one for 90/270. The turn is
        // done only when an attempt needs it — a QR code read on the sensor frame costs no copy.
        return if (rotationDegrees % HALF_TURN == 0) {
            attempt(all, upright, width, height) ?: attempt(oneD, turn(width, height), height, width)
        } else {
            attempt(all, turn(width, height), height, width) ?: attempt(oneD, upright, width, height)
        }
    }

    private fun turn(
        width: Int,
        height: Int,
    ): ByteArray {
        turned = sized(turned, width * height)
        rotate(upright, width, height, turned)
        return turned
    }

    private fun attempt(
        reader: MultiFormatReader,
        data: ByteArray,
        width: Int,
        height: Int,
    ): DecodedCode? {
        val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        return try {
            val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
            DecodedCode(result.text, formatName(result.barcodeFormat))
        } catch (_: NotFoundException) {
            null
        } catch (_: ReaderException) {
            // A checksum or format error: a code half in view, or blurred. The next frame tries again.
            null
        } finally {
            reader.reset()
        }
    }

    companion object {
        private const val HALF_TURN = 180

        /**
         * Every format the spec lists — QR, Data Matrix, Aztec, PDF417, EAN-8/13, UPC-A/E, Code 39/93/128, ITF,
         * Codabar — the set ML Kit's `FORMAT_ALL_FORMATS` read before (#144), so no tag that scanned then is
         * refused now. `ZxingFrameDecoderTest` decodes one of each.
         *
         * UPC-A is not named and is still read: a UPC-A is an EAN-13 with a leading zero, and with `EAN_13` alone
         * zxing reports it that way, as 13 digits. Naming `UPC_A` would make zxing strip the zero, and the same
         * tin would then be a different tag on Android than on iOS, where AVFoundation has no UPC-A type and
         * reports the EAN-13 (`AvFoundationCodeScanner.CODE_FORMATS`).
         */
        val FORMATS: List<BarcodeFormat> =
            listOf(
                BarcodeFormat.QR_CODE,
                BarcodeFormat.DATA_MATRIX,
                BarcodeFormat.AZTEC,
                BarcodeFormat.PDF_417,
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_E,
                BarcodeFormat.CODE_39,
                BarcodeFormat.CODE_93,
                BarcodeFormat.CODE_128,
                BarcodeFormat.ITF,
                BarcodeFormat.CODABAR,
            )

        private val ONE_D =
            setOf(
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_E,
                BarcodeFormat.CODE_39,
                BarcodeFormat.CODE_93,
                BarcodeFormat.CODE_128,
                BarcodeFormat.ITF,
                BarcodeFormat.CODABAR,
            )

        /**
         * No `TRY_HARDER`: it scans every row and tries rotations, several times the cost per frame, and
         * attempt 2 covers the rotation that matters. CameraX drops frames while one decodes
         * (`STRATEGY_KEEP_ONLY_LATEST`), so a slow phone scans less often rather than falling behind.
         */
        private fun reader(formats: List<BarcodeFormat>): MultiFormatReader =
            MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to formats))
            }

        private fun sized(
            buffer: ByteArray,
            size: Int,
        ): ByteArray = if (buffer.size == size) buffer else ByteArray(size)

        /** [src] ([width] x [height]) turned 90 degrees clockwise into [dst] ([height] x [width]). */
        private fun rotate(
            src: ByteArray,
            width: Int,
            height: Int,
            dst: ByteArray,
        ) {
            for (y in 0 until width) {
                val out = y * height
                for (x in 0 until height) {
                    dst[out + x] = src[(height - 1 - x) * width + y]
                }
            }
        }

        /** The debug overlay's words, the same `AvFoundationCodeScanner.formatName` uses on iOS. */
        @Suppress("CyclomaticComplexMethod")
        fun formatName(format: BarcodeFormat): String =
            when (format) {
                BarcodeFormat.QR_CODE -> "QR"
                BarcodeFormat.DATA_MATRIX -> "Data Matrix"
                BarcodeFormat.AZTEC -> "Aztec"
                BarcodeFormat.PDF_417 -> "PDF417"
                BarcodeFormat.EAN_13 -> "EAN-13"
                BarcodeFormat.EAN_8 -> "EAN-8"
                BarcodeFormat.UPC_E -> "UPC-E"
                BarcodeFormat.CODE_39 -> "Code 39"
                BarcodeFormat.CODE_93 -> "Code 93"
                BarcodeFormat.CODE_128 -> "Code 128"
                BarcodeFormat.ITF -> "ITF"
                BarcodeFormat.CODABAR -> "Codabar"
                else -> "unknown"
            }
    }
}
