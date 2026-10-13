package com.taldro.app.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The camera's decoder against frames shaped the way CameraX hands them over: a Y plane with padded rows, in sensor
 * orientation. Every code is ENCODED here with zxing's writers and rasterised by this test, so the decoder never
 * reads its own output back.
 */
class ZxingFrameDecoderTest {
    private val decoder = ZxingFrameDecoder()

    @Test
    fun every_format_the_spec_lists_reads_back() {
        val misses =
            SAMPLES.mapNotNull { (format, encoded, expected) ->
                val frame = Frame.of(encode(format, encoded))
                val read = decoder.decode(frame.buffer(), frame.width, frame.height, frame.width, 0)
                val want = DecodedCode(expected.first, expected.second)
                if (read == want) null else "$format: wanted $want, read $read"
            }
        assertTrue(misses.isEmpty(), "formats the camera no longer reads:\n" + misses.joinToString("\n"))
    }

    @Test
    fun a_upc_a_reads_as_the_thirteen_digits_ios_reports() {
        val frame = Frame.of(encode(BarcodeFormat.UPC_A, "036000291452"))
        assertEquals(
            DecodedCode("0036000291452", "EAN-13"),
            decoder.decode(frame.buffer(), frame.width, frame.height, frame.width, 0),
            "the same tin must be the same tag on Android and on iOS",
        )
    }

    @Test
    fun padded_rows_are_skipped() {
        // CameraX pads each row of the Y plane to an alignment; the padding is noise, not picture.
        val frame = Frame.of(encode(BarcodeFormat.QR_CODE, LINK))
        val stride = frame.width + 64
        val padded = Random(7).nextBytes(stride * frame.height)
        for (row in 0 until frame.height) {
            System.arraycopy(frame.luma, row * frame.width, padded, row * stride, frame.width)
        }
        val read = decoder.decode(ByteBuffer.wrap(padded), frame.width, frame.height, stride, 0)
        assertEquals(LINK, read?.value)
    }

    @Test
    fun a_barcode_level_with_the_screen_reads_from_a_sensor_turned_a_quarter() {
        // A portrait phone's sensor frame is the view turned a quarter counter-clockwise; CameraX says 90.
        val view = Frame.of(encode(BarcodeFormat.EAN_13, EAN))
        val sensor = view.turnedCounterClockwise()
        val read = decoder.decode(sensor.buffer(), sensor.width, sensor.height, sensor.width, 90)
        assertEquals(DecodedCode(EAN, "EAN-13"), read)
    }

    @Test
    fun a_barcode_held_upright_in_the_view_reads() {
        // 1D readers scan rows: a barcode whose bars run across the view needs the perpendicular attempt.
        val upright = Frame.of(encode(BarcodeFormat.EAN_13, EAN)).turnedCounterClockwise()
        val read = decoder.decode(upright.buffer(), upright.width, upright.height, upright.width, 0)
        assertEquals(DecodedCode(EAN, "EAN-13"), read, "a product barcode must read whichever way it is held")
    }

    @Test
    fun a_qr_code_without_a_character_set_is_utf_8() {
        // A hand-made code whose bytes are UTF-8 but which names no ECI, as most generators write it: zxing's
        // character-set guess has to land on UTF-8, the way ML Kit read it.
        val text = "Küche"
        val bytesAsLatin1 = String(text.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        val frame = Frame.of(encode(BarcodeFormat.QR_CODE, bytesAsLatin1))
        assertEquals(text, decoder.decode(frame.buffer(), frame.width, frame.height, frame.width, 0)?.value)
    }

    @Test
    fun one_decoder_reads_frame_after_frame_of_any_size() {
        val small = Frame.of(encode(BarcodeFormat.QR_CODE, LINK), canvasW = 320, canvasH = 240)
        val large = Frame.of(encode(BarcodeFormat.EAN_13, EAN), canvasW = 1280, canvasH = 720)
        assertEquals(LINK, decoder.decode(small.buffer(), small.width, small.height, small.width, 0)?.value)
        assertEquals(EAN, decoder.decode(large.buffer(), large.width, large.height, large.width, 0)?.value)
        assertEquals(LINK, decoder.decode(small.buffer(), small.width, small.height, small.width, 0)?.value)
    }

    @Test
    fun a_frame_without_a_code_is_null() {
        val blank = Frame(ByteArray(WIDTH * HEIGHT) { WHITE }, WIDTH, HEIGHT)
        assertNull(decoder.decode(blank.buffer(), blank.width, blank.height, blank.width, 90))
    }

    /** A tight Y plane, [width] x [height], one byte per pixel. */
    private class Frame(
        val luma: ByteArray,
        val width: Int,
        val height: Int,
    ) {
        fun buffer(): ByteBuffer = ByteBuffer.wrap(luma)

        fun turnedCounterClockwise(): Frame {
            val out = ByteArray(luma.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = luma[y * width + x]
                }
            }
            return Frame(out, height, width)
        }

        companion object {
            /** [matrix] centred on a white canvas, a quiet zone all round. */
            fun of(
                matrix: BitMatrix,
                canvasW: Int = WIDTH,
                canvasH: Int = HEIGHT,
            ): Frame {
                val luma = ByteArray(canvasW * canvasH) { WHITE }
                val left = (canvasW - matrix.width) / 2
                val top = (canvasH - matrix.height) / 2
                for (y in 0 until matrix.height) {
                    for (x in 0 until matrix.width) {
                        if (matrix.get(x, y)) luma[(top + y) * canvasW + left + x] = BLACK
                    }
                }
                return Frame(luma, canvasW, canvasH)
            }
        }
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val WHITE: Byte = -1
        const val BLACK: Byte = 0
        const val LINK = "https://ui.taldro.com/t/tt-abcdefghijklmn23"
        const val EAN = "4006381333931"

        fun encode(
            format: BarcodeFormat,
            contents: String,
        ): BitMatrix {
            val twoD =
                format in setOf(BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC)
            val (w, h) =
                when {
                    twoD -> 200 to 200
                    format == BarcodeFormat.PDF_417 -> 400 to 160
                    else -> 420 to 120
                }
            return MultiFormatWriter().encode(contents, format, w, h, mapOf(EncodeHintType.MARGIN to 4))
        }

        /** Format, what is encoded, and what the decoder must answer: the payload and its overlay name. */
        val SAMPLES: List<Triple<BarcodeFormat, String, Pair<String, String>>> =
            listOf(
                Triple(BarcodeFormat.QR_CODE, LINK, LINK to "QR"),
                Triple(BarcodeFormat.DATA_MATRIX, "tt-abcdefghijklmn23", "tt-abcdefghijklmn23" to "Data Matrix"),
                Triple(BarcodeFormat.AZTEC, "tt-abcdefghijklmn23", "tt-abcdefghijklmn23" to "Aztec"),
                Triple(BarcodeFormat.PDF_417, "tt-abcdefghijklmn23", "tt-abcdefghijklmn23" to "PDF417"),
                Triple(BarcodeFormat.EAN_13, EAN, EAN to "EAN-13"),
                Triple(BarcodeFormat.EAN_8, "96385074", "96385074" to "EAN-8"),
                Triple(BarcodeFormat.UPC_E, "01234565", "01234565" to "UPC-E"),
                Triple(BarcodeFormat.CODE_39, "TALDRO-42", "TALDRO-42" to "Code 39"),
                Triple(BarcodeFormat.CODE_93, "TALDRO93", "TALDRO93" to "Code 93"),
                Triple(BarcodeFormat.CODE_128, "tt-abc123", "tt-abc123" to "Code 128"),
                Triple(BarcodeFormat.ITF, "12345678901231", "12345678901231" to "ITF"),
                Triple(BarcodeFormat.CODABAR, "A40156B", "40156" to "Codabar"),
            )
    }
}
