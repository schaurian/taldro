package com.taldro.app.print

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.Placed
import com.taldro.app.ui.labels.QR_SHARE
import com.taldro.app.ui.labels.QrMatrix
import com.taldro.app.ui.labels.SheetSpec
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * The sheet as an A4 `PdfDocument` (spec "Printing"). A PDF point is 1/72 inch and the document is laid out in
 * points, so every millimetre [LabelLayout] gives is multiplied by [MM_TO_PT] and nothing else is converted.
 *
 * The QR is drawn as one filled rectangle per dark module, from the matrix that already carries its 4-module
 * quiet zone — so the white margin a scanner needs is part of the symbol's own square and does not depend on
 * where the label happens to sit on the sheet. `LabelPdfTest` rasterises page 1 at 300 dpi and decodes it.
 */
object LabelPdf {
    const val MM_TO_PT: Float = 72f / 25.4f

    private const val NUMBER_PT = 7f
    private const val NAME_PT = 5f

    fun write(
        labels: List<Label>,
        spec: SheetSpec,
        out: OutputStream,
    ) {
        val doc = PdfDocument()
        val width = (LabelLayout.A4_MM.widthMm * MM_TO_PT).roundToInt()
        val height = (LabelLayout.A4_MM.heightMm * MM_TO_PT).roundToInt()
        val placed = LabelLayout.place(labels, spec)
        val pages = maxOf(1, LabelLayout.pageCount(labels.size, spec))
        val ink = paint(0f)
        val text = TextPaints(number = paint(NUMBER_PT), name = paint(NAME_PT))
        for (index in 0 until pages) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
            placed.filter { it.page == index }.forEach { draw(page.canvas, it, ink, text, spec.showLogo) }
            doc.finishPage(page)
        }
        doc.writeTo(out)
        doc.close()
    }

    /** Square modules want no antialiasing; text does, and a size of zero means "never drawn as text". */
    private fun paint(textPt: Float): Paint =
        Paint().apply {
            color = Color.BLACK
            isAntiAlias = textPt > 0f
            if (textPt > 0f) textSize = textPt
        }

    private fun draw(
        canvas: Canvas,
        placed: Placed,
        ink: Paint,
        text: TextPaints,
        showLogo: Boolean,
    ) {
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
                canvas.drawRect(
                    qrLeft + col * module,
                    top + row * module,
                    qrLeft + (col + 1) * module,
                    top + (row + 1) * module,
                    ink,
                )
            }
        }
        // The number when the inventory numbers, else the name on the line the number would have had: an
        // `off` inventory must not print a label with a blank first line and its name squeezed underneath.
        val first = placed.label.number.ifBlank { placed.label.name }
        val box = Line(left = left, side = side, baseline = top + qrSide + NUMBER_PT)
        if (showLogo) {
            val markWidth = 4f * MM_TO_PT
            drawMark(canvas, left, top + qrSide, markWidth / 320f)
            centred(canvas, first, box.copy(left = left + markWidth, side = side - markWidth), text.number)
        } else {
            centred(canvas, first, box, text.number)
        }
        if (placed.label.number.isNotBlank()) {
            centred(canvas, placed.label.name, box.copy(baseline = box.baseline + NAME_PT + 1f), text.name)
        }
    }

    private data class TextPaints(
        val number: Paint,
        val name: Paint,
    )

    /** Same 320 × 200 geometry as docs/brand/taldro-mark.svg, below the QR quiet zone. */
    private fun drawMark(
        canvas: Canvas,
        left: Float,
        top: Float,
        scale: Float,
    ) {
        val stroke =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 12f
                color = Color.rgb(184, 144, 90)
            }
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        canvas.drawRect(112f, 88f, 208f, 146f, stroke)
        stroke.color = Color.rgb(15, 111, 115)
        canvas.drawArc(38f, 90f, 94f, 146f, 180f, 180f, false, stroke)
        canvas.drawArc(226f, 90f, 282f, 146f, 180f, 180f, false, stroke)
        canvas.restore()
    }

    /** Where one text line goes: the label's left edge and width, and the baseline to sit on. */
    private data class Line(
        val left: Float,
        val side: Float,
        val baseline: Float,
    )

    /** One line, centred in the label and cut to its width — a long name must not run into its neighbour. */
    private fun centred(
        canvas: Canvas,
        text: String,
        line: Line,
        paint: Paint,
    ) {
        if (text.isEmpty()) return
        val fits = paint.breakText(text, true, line.side - 2f, null)
        val shown = if (fits >= text.length) text else text.take(maxOf(1, fits - 1)) + "…"
        canvas.drawText(shown, line.left + (line.side - paint.measureText(shown)) / 2f, line.baseline, paint)
    }
}
