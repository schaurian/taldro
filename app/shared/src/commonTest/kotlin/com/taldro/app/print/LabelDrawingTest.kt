package com.taldro.app.print

import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.QR_SHARE
import com.taldro.app.ui.labels.QrMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The drawing both platforms print (Android's `LabelPdf`, iOS's `labelSheetPdf`). Android's `LabelPdfTest`
 * decodes the rendered QR; this pins the geometry they share, so a change here is a change on both.
 */
class LabelDrawingTest {
    private val sheet = LabelLayout.DEFAULT_SHEET

    private fun labels(n: Int) =
        List(n) { Label(payload = "https://x/t/tt-$it", number = "000-0$it", name = "Item $it") }

    /** Mutation: `maxOf(1, …)` -> the bare page count in `pages` -> an empty sheet has no page to print. */
    @Test
    fun a_sheet_has_one_page_per_seventy_labels_and_an_empty_sheet_still_one() {
        assertEquals(1, LabelDrawing.pages(emptyList(), sheet).size)
        assertEquals(1, LabelDrawing.pages(labels(70), sheet).size)
        assertEquals(2, LabelDrawing.pages(labels(71), sheet).size)
    }

    @Test
    fun the_page_is_a4_in_points() {
        assertEquals(595, kotlin.math.round(LabelDrawing.pageWidthPt).toInt())
        assertEquals(842, kotlin.math.round(LabelDrawing.pageHeightPt).toInt())
    }

    /**
     * One filled square per dark module, the first at the label's top-left plus the QR's centring offset.
     * Mutation: `if (!matrix.dark(row, col)) continue` removed -> every module is filled and the count is the
     * matrix's area.
     */
    @Test
    fun the_qr_is_one_square_per_dark_module_from_the_label_s_corner() {
        val label = labels(1).single()
        val ops = LabelDrawing.pages(listOf(label), sheet).single()
        val modules = ops.filterIsInstance<LabelDrawing.Op.Module>()
        val matrix = QrMatrix.of(label.payload)
        val dark = (0 until matrix.size).sumOf { r -> (0 until matrix.size).count { c -> matrix.dark(r, c) } }
        assertEquals(dark, modules.size)
        val side = (LabelLayout.LABEL_MM * LabelDrawing.MM_TO_PT).toFloat()
        val module = side * QR_SHARE / matrix.size
        val qrLeft = (sheet.marginLeftMm * LabelDrawing.MM_TO_PT).toFloat() + (side - side * QR_SHARE) / 2f
        val top = (sheet.marginTopMm * LabelDrawing.MM_TO_PT).toFloat()
        // The quiet zone is 4 modules, so the first dark module (the finder's corner) is at (4, 4).
        val first = modules.minWith(compareBy({ it.top }, { it.left }))
        assertEquals(qrLeft + 4 * module, first.left, 0.001f)
        assertEquals(top + 4 * module, first.top, 0.001f)
    }

    /** Mutation: `ifBlank { placed.label.name }` removed -> an unnumbered label prints a blank first line. */
    @Test
    fun the_number_then_the_name_and_the_name_alone_when_there_is_no_number() {
        val numbered = LabelDrawing.pages(labels(1), sheet).single().filterIsInstance<LabelDrawing.Op.TextLine>()
        assertEquals(
            listOf("000-00" to LabelDrawing.NUMBER_PT, "Item 0" to LabelDrawing.NAME_PT),
            numbered.map {
                it.text to
                    it.sizePt
            },
        )
        assertTrue(numbered[1].baseline > numbered[0].baseline)
        val bare = listOf(Label(payload = "p", number = "", name = "Drill"))
        val unnumbered = LabelDrawing.pages(bare, sheet).single().filterIsInstance<LabelDrawing.Op.TextLine>()
        assertEquals(listOf("Drill"), unnumbered.map { it.text })
    }

    /** Mutation: `if (showLogo)` -> `if (false)` -> no mark, and the first line keeps the label's full width. */
    @Test
    fun the_logo_is_a_box_and_two_arms_and_moves_the_first_line_right() {
        val ops = LabelDrawing.pages(labels(1), sheet.copy(showLogo = true)).single()
        assertEquals(1, ops.filterIsInstance<LabelDrawing.Op.MarkBox>().size)
        assertEquals(2, ops.filterIsInstance<LabelDrawing.Op.MarkArc>().size)
        val plain = LabelDrawing.pages(labels(1), sheet).single().filterIsInstance<LabelDrawing.Op.TextLine>()[0]
        val withLogo = ops.filterIsInstance<LabelDrawing.Op.TextLine>()[0]
        assertEquals(plain.left + 4f * LabelDrawing.MM_TO_PT, withLogo.left, 0.001f)
        assertTrue(LabelDrawing.pages(labels(1), sheet).single().none { it is LabelDrawing.Op.MarkArc })
    }

    /** One point per character: a 10-wide line has 8 points of room. Mutation: `- 1` dropped -> no room for "…". */
    @Test
    fun a_line_that_does_not_fit_is_cut_with_an_ellipsis_and_centred() {
        val line = LabelDrawing.Op.TextLine("abcdefghijkl", left = 100f, width = 10f, baseline = 0f, sizePt = 5f)
        val (shown, x) = LabelDrawing.fitLine(line) { it.length.toFloat() }
        assertEquals("abcdefg…", shown)
        assertEquals(101f, x)
        val (short, shortX) = LabelDrawing.fitLine(line.copy(text = "abc")) { it.length.toFloat() }
        assertEquals("abc", short)
        assertEquals(103.5f, shortX)
    }

    /**
     * A cut never splits an emoji: "🔧" is two UTF-16 units, and half of one is a glyph no font has.
     * MUTATION: `text.take(maxOf(1, fits - 1))` again in `fitLine` -> a lone high surrogate before the "…".
     */
    @Test
    fun a_cut_never_splits_an_emoji() {
        val line = LabelDrawing.Op.TextLine("🔧🔧🔧🔧🔧", left = 0f, width = 62f, baseline = 0f, sizePt = 5f)
        val (shown, _) = LabelDrawing.fitLine(line) { it.length * 10f }
        assertEquals("🔧🔧…", shown)
    }
}
