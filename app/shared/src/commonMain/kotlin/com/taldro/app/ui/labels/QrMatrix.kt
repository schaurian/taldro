package com.taldro.app.ui.labels

import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.QRCodeProcessor

/**
 * A square of dark and light modules, and the only thing in this app that knows a QR encoder exists: every
 * renderer — the Compose preview, the print PDF — draws [dark] and nothing else, so swapping the library is a
 * change to this file alone.
 *
 * [of] adds the 4-module quiet zone the QR specification requires. Without it a decoder cannot locate the
 * symbol at all on a printed sheet where the neighbouring label starts 25 mm away, which is what
 * `QrMatrixTest` holds it to.
 */
class QrMatrix(
    val size: Int,
    private val darkAt: (row: Int, col: Int) -> Boolean,
) {
    fun dark(
        row: Int,
        col: Int,
    ): Boolean = row in 0 until size && col in 0 until size && darkAt(row, col)

    companion object {
        /** The quiet zone, in modules, that the QR specification requires on every side. */
        const val QUIET: Int = 4

        fun of(
            payload: String,
            quiet: Int = QUIET,
        ): QrMatrix {
            // MEDIUM: the spec's own choice. A 25 mm label printed at 300 dpi gives a version-4 symbol about
            // nine pixels per module, so the correction level is about ink and fingerprints, not resolution.
            val squares = QRCodeProcessor(payload, ErrorCorrectionLevel.MEDIUM).encode()
            val inner = squares.size
            return QrMatrix(inner + quiet * 2) { row, col ->
                val r = row - quiet
                val c = col - quiet
                r in 0 until inner && c in 0 until inner && squares[r][c].dark
            }
        }
    }
}
