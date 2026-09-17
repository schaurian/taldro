package com.taldro.app.ui.labels

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The twin of `ui/web/src/routes/labels/layout.test.ts`, case for case: the two clients print the same sheet or
 * one of them wastes a page of labels.
 */
class LabelLayoutTest {
    private fun labels(n: Int) = List(n) { Label(payload = "tt-$it", number = "000-00$it", name = "Item $it") }

    @Test
    fun the_first_label_of_a_default_sheet_sits_at_the_sheet_s_margins() {
        val placed = LabelLayout.place(labels(1), LabelLayout.DEFAULT_SHEET).single()
        assertEquals(0, placed.page)
        assertEquals(17.5, placed.xMm)
        assertEquals(23.5, placed.yMm)
    }

    @Test
    fun the_eighth_label_starts_the_second_row() {
        val placed = LabelLayout.place(labels(8), LabelLayout.DEFAULT_SHEET)
        assertEquals(17.5, placed[7].xMm, "seven columns, so the eighth is back at the left margin")
        assertEquals(48.5, placed[7].yMm, "23.5 + 25")
        assertEquals(17.5 + 6 * 25.0, placed[6].xMm, "the seventh is the last cell of the first row")
    }

    @Test
    fun seventy_labels_are_one_page_and_seventy_one_are_two() {
        assertEquals(1, LabelLayout.pageCount(70, LabelLayout.DEFAULT_SHEET))
        assertEquals(2, LabelLayout.pageCount(71, LabelLayout.DEFAULT_SHEET))
        assertEquals(0, LabelLayout.pageCount(0, LabelLayout.DEFAULT_SHEET))
        assertEquals(0, LabelLayout.place(labels(70), LabelLayout.DEFAULT_SHEET).last().page)
        assertEquals(1, LabelLayout.place(labels(71), LabelLayout.DEFAULT_SHEET).last().page)
    }

    @Test
    fun start_at_puts_the_first_label_in_that_cell_and_moves_the_page_boundary_with_it() {
        val spec = LabelLayout.DEFAULT_SHEET.copy(startAt = 5)
        val placed = LabelLayout.place(labels(1), spec).single()
        assertEquals(17.5 + 4 * 25.0, placed.xMm, "the fifth cell of the first row")
        assertEquals(23.5, placed.yMm)
        assertEquals(1, LabelLayout.pageCount(66, spec), "four cells are skipped, so 66 still fit")
        assertEquals(2, LabelLayout.pageCount(67, spec))
    }

    @Test
    fun a_spec_that_would_run_off_the_paper_is_corrected() {
        val wide = LabelLayout.clamp(LabelLayout.DEFAULT_SHEET.copy(columns = 40, rows = 40))
        assertEquals(7, wide.columns, "(210 - 17.5) / 25 = 7")
        assertEquals(10, wide.rows, "(297 - 23.5) / 25 = 10")
        assertEquals(1, LabelLayout.clamp(LabelLayout.DEFAULT_SHEET.copy(startAt = 0)).startAt)
        assertEquals(70, LabelLayout.clamp(LabelLayout.DEFAULT_SHEET.copy(startAt = 999)).startAt)
    }
}
