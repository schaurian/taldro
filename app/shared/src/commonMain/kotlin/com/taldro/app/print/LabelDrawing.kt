package com.taldro.app.print

import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.Placed
import com.taldro.app.ui.labels.QR_SHARE
import com.taldro.app.ui.labels.QrMatrix
import com.taldro.app.ui.labels.SheetSpec

/**
 * The printed sheet as a list of drawing operations per page, in PDF points (spec "Printing"). This is the PDF
 * both platforms print: Android replays it onto a `PdfDocument` page (`LabelPdf`), iOS onto a
 * `UIGraphicsPDFRenderer` page (`LabelPdf.ios.kt`), and neither decides a coordinate, a size or a colour of its
 * own. What stays per platform is the font and therefore the width of a string, which [fitLine] asks for.
 *
 * A PDF point is 1/72 inch, so every millimetre [LabelLayout] gives is multiplied by [MM_TO_PT] and nothing else
 * is converted. The QR is one filled square per dark module, from the matrix that already carries its 4-module
 * quiet zone, so the white margin a scanner needs is part of the symbol's own square.
 */
object LabelDrawing {
    const val MM_TO_PT: Float = 72f / 25.4f
    const val NUMBER_PT: Float = 7f
    const val NAME_PT: Float = 5f

    /** The mark's 320 × 200 viewBox (docs/brand/taldro-mark.svg) is drawn this many millimetres wide. */
    private const val MARK_MM = 4f
    private const val MARK_VIEWBOX_WIDTH = 320f
    private const val MARK_STROKE = 12f

    /**
     * The mark's one ink on paper, as 0xRRGGBB: black, like the rest of the label (docs/design/theme.md section 8,
     * the mark is outline strokes in a single colour; `scripts/brand-assets.py`'s `LIGHT`).
     */
    const val MARK_INK: Int = 0x000000

    val pageWidthPt: Float get() = (LabelLayout.A4_MM.widthMm * MM_TO_PT).toFloat()
    val pageHeightPt: Float get() = (LabelLayout.A4_MM.heightMm * MM_TO_PT).toFloat()

    /** One drawing operation, in points from the page's top-left corner. */
    sealed interface Op {
        /** A black, non-antialiased square of the QR. */
        data class Module(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
        ) : Op

        /** One line of text, centred in [width] from [left] on [baseline] and cut to fit by [fitLine]. */
        data class TextLine(
            val text: String,
            val left: Float,
            val width: Float,
            val baseline: Float,
            val sizePt: Float,
        ) : Op

        /** A stroked rectangle of the mark (the box). */
        data class MarkBox(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
            val stroke: Float,
            val rgb: Int,
        ) : Op

        /** A stroked upper half-circle of the mark (an arm), centre and radius in points. */
        data class MarkArc(
            val centreX: Float,
            val centreY: Float,
            val radius: Float,
            val stroke: Float,
            val rgb: Int,
        ) : Op
    }

    /** Every page of the sheet, at least one: an empty sheet still prints as one blank page. */
    fun pages(
        labels: List<Label>,
        spec: SheetSpec,
    ): List<List<Op>> {
        val placed = LabelLayout.place(labels, spec)
        val count = maxOf(1, LabelLayout.pageCount(labels.size, spec))
        return List(count) { index ->
            placed.filter { it.page == index }.flatMap { label(it, spec.showLogo) }
        }
    }

    private fun label(
        placed: Placed,
        showLogo: Boolean,
    ): List<Op> {
        val ops = mutableListOf<Op>()
        val left = (placed.xMm * MM_TO_PT).toFloat()
        val top = (placed.yMm * MM_TO_PT).toFloat()
        val side = (LabelLayout.LABEL_MM * MM_TO_PT).toFloat()
        val qrSide = side * QR_SHARE
        val matrix = QrMatrix.of(placed.label.payload)
        val module = qrSide / matrix.size
        val qrLeft = left + (side - qrSide) / 2f
        for (row in 0 until matrix.size) {
            for (col in 0 until matrix.size) {
                if (!matrix.dark(row, col)) continue
                ops +=
                    Op.Module(
                        qrLeft + col * module,
                        top + row * module,
                        qrLeft + (col + 1) * module,
                        top + (row + 1) * module,
                    )
            }
        }
        // The number when the inventory numbers, else the name on the line the number would have had: an
        // `off` inventory must not print a label with a blank first line and its name squeezed underneath.
        val first = placed.label.number.ifBlank { placed.label.name }
        val baseline = top + qrSide + NUMBER_PT
        if (showLogo) {
            val markWidth = MARK_MM * MM_TO_PT
            ops += mark(left, top + qrSide, markWidth / MARK_VIEWBOX_WIDTH)
            ops += Op.TextLine(first, left + markWidth, side - markWidth, baseline, NUMBER_PT)
        } else {
            ops += Op.TextLine(first, left, side, baseline, NUMBER_PT)
        }
        if (placed.label.number.isNotBlank()) {
            ops += Op.TextLine(placed.label.name, left, side, baseline + NAME_PT + 1f, NAME_PT)
        }
        return ops.filterNot { it is Op.TextLine && it.text.isEmpty() }
    }

    /** Same 320 × 200 geometry as docs/brand/taldro-mark.svg, below the QR quiet zone. */
    @Suppress("MagicNumber") // The SVG's own coordinates, kept as written there.
    private fun mark(
        left: Float,
        top: Float,
        scale: Float,
    ): List<Op> {
        fun x(v: Float) = left + v * scale

        fun y(v: Float) = top + v * scale
        val stroke = MARK_STROKE * scale
        return listOf(
            Op.MarkBox(x(112f), y(88f), x(208f), y(146f), stroke, MARK_INK),
            Op.MarkArc(x(66f), y(118f), 28f * scale, stroke, MARK_INK),
            Op.MarkArc(x(254f), y(118f), 28f * scale, stroke, MARK_INK),
        )
    }

    /**
     * Where [line]'s text goes once the platform has measured it: the string actually drawn (cut with "…" when
     * it would run into the next label, keeping a 1 pt gap either side) and its left edge, centred in the label.
     */
    fun fitLine(
        line: Op.TextLine,
        measure: (String) -> Float,
    ): Pair<String, Float> {
        val room = line.width - 2f
        val text = line.text
        val shown =
            if (measure(text) <= room) {
                text
            } else {
                var fits = text.length
                while (fits > 0 && measure(text.take(fits)) > room) fits--
                takeWhole(text, maxOf(1, fits - 1)) + "…"
            }
        return shown to line.left + (line.width - measure(shown)) / 2f
    }

    /** The first [n] UTF-16 units of [s], one fewer when the cut would split a surrogate pair (an emoji). */
    internal fun takeWhole(
        s: String,
        n: Int,
    ): String = if (n in 1 until s.length && s[n - 1].isHighSurrogate()) s.take(n - 1) else s.take(n)
}
