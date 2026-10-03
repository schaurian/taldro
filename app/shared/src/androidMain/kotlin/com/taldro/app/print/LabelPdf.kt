package com.taldro.app.print

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.SheetSpec
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * The sheet as an A4 `PdfDocument` (spec "Printing"): [LabelDrawing]'s pages replayed onto a `Canvas`, so the
 * geometry is the one the iOS print path draws too. Only the font, and so the width of a string, is Android's.
 * `LabelPdfTest` rasterises page 1 at 300 dpi and decodes it.
 */
object LabelPdf {
    fun write(
        labels: List<Label>,
        spec: SheetSpec,
        out: OutputStream,
    ) {
        val doc = PdfDocument()
        val width = LabelDrawing.pageWidthPt.roundToInt()
        val height = LabelDrawing.pageHeightPt.roundToInt()
        // Square modules want no antialiasing; text does.
        val ink = Paint().apply { color = Color.BLACK }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        LabelDrawing.pages(labels, spec).forEachIndexed { index, ops ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
            ops.forEach { draw(page.canvas, it, ink, text) }
            doc.finishPage(page)
        }
        doc.writeTo(out)
        doc.close()
    }

    private fun draw(
        canvas: Canvas,
        op: LabelDrawing.Op,
        ink: Paint,
        text: Paint,
    ) {
        when (op) {
            is LabelDrawing.Op.Module -> canvas.drawRect(op.left, op.top, op.right, op.bottom, ink)
            is LabelDrawing.Op.TextLine -> {
                text.textSize = op.sizePt
                val (shown, x) = LabelDrawing.fitLine(op) { text.measureText(it) }
                canvas.drawText(shown, x, op.baseline, text)
            }
            is LabelDrawing.Op.MarkBox ->
                canvas.drawRect(op.left, op.top, op.right, op.bottom, stroke(op.stroke, op.rgb))
            is LabelDrawing.Op.MarkArc -> {
                val oval =
                    RectF(
                        op.centreX - op.radius,
                        op.centreY - op.radius,
                        op.centreX + op.radius,
                        op.centreY + op.radius,
                    )
                canvas.drawArc(oval, HALF_TURN, HALF_TURN, false, stroke(op.stroke, op.rgb))
            }
        }
    }

    private fun stroke(
        width: Float,
        rgb: Int,
    ): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            color = Color.rgb(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)
        }

    private const val HALF_TURN = 180f
}
