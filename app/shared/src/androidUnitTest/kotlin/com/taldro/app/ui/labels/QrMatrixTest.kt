package com.taldro.app.ui.labels

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The encoder's output decodes back to the link (spec "Testing"). zxing, never the encoder itself, so neither
 * side is checked against its own output.
 */
class QrMatrixTest {
    @Test
    fun a_label_s_matrix_decodes_back_to_the_link() {
        val link = "https://ui.taldro.com/t/tt-abcdefghijklmn23"
        val matrix = QrMatrix.of(link)
        val side = matrix.size * SCALE
        val pixels = raster(matrix, side)
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        assertEquals(link, QRCodeReader().decode(bitmap).text)
    }

    /** One `SCALE`-by-`SCALE` block of pixels per module, black on white. */
    private fun raster(
        matrix: QrMatrix,
        side: Int,
    ): IntArray {
        val pixels = IntArray(side * side) { WHITE }
        for (row in 0 until matrix.size) {
            for (col in 0 until matrix.size) {
                if (matrix.dark(row, col)) block(pixels, side, row, col)
            }
        }
        return pixels
    }

    private fun block(
        pixels: IntArray,
        side: Int,
        row: Int,
        col: Int,
    ) {
        for (dy in 0 until SCALE) {
            for (dx in 0 until SCALE) {
                pixels[(row * SCALE + dy) * side + col * SCALE + dx] = BLACK
            }
        }
    }

    private companion object {
        const val SCALE = 4
        val WHITE = 0xFFFFFFFF.toInt()
        val BLACK = 0xFF000000.toInt()
    }
}
