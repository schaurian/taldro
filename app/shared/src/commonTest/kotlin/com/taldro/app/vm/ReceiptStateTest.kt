package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.WarrantySource
import com.taldro.app.fake.ReceiptBodies
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The receipt review as data (#377, Task 19): the web's `receiptState.test.ts`, case for case. Pure, so the two
 * rules that cost money or data are proved without a screen: Keep off uploads nothing (MAA1) and a retry never
 * writes a row twice (MAA2).
 */
class ReceiptStateTest {
    private val pdf = ReceiptSource(kind = ReceiptSource.Kind.PDF, base64 = "JVBERi0=")

    private fun review(
        keep: Boolean = true,
        item: ReceiptMatch? = null,
    ): ReceiptReview =
        initialReview(ReceiptBodies.answer(), pdf, item = item, parentId = "box", defaultWarrantyMonths = 24)
            .copy(keep = keep)

    @Test
    fun defaults_follow_the_answer() {
        val r = review()
        assertEquals(listOf(true, true, false, false, false), r.rows.map { it.ticked })
        assertEquals(2, r.rows[2].quantity)
        assertEquals(8_999L, r.rows[0].unitPriceMinor)
        assertEquals("Baumarkt Nord", r.header.shop)
        assertEquals("box", r.parentId)
        assertTrue(r.keep)
        assertNull(r.receiptId)
    }

    @Test
    fun attach_uses_the_duplicate_when_the_default_says_so() {
        val r = review()
        assertEquals("dup-1", r.rows[1].attachTo)
        assertEquals(ReceiptMatch("dup-1", "Bohrmaschine", ReceiptBodies.DUP.path), r.rows[1].match)
        assertNull(r.rows[0].attachTo)
        assertEquals(listOf(ReceiptStep.Upload, ReceiptStep.Create(0), ReceiptStep.Attach(1, "dup-1")), planSave(r))
    }

    @Test
    fun the_target_attaches_to_the_item_the_screen_was_opened_from() {
        val lines = listOf(ReceiptBodies.line("Akku-Bohrschrauber", target = true, attachDefault = true))
        val item = ReceiptMatch("it-9", "Akkuschrauber", listOf(PathEntry("g", "Garage")))
        val r =
            initialReview(ReceiptBodies.answer(lines), pdf, item = item, parentId = null, defaultWarrantyMonths = 24)
        assertEquals("it-9", r.rows[0].attachTo)
        assertEquals(item, r.rows[0].match)
    }

    /**
     * MAA1: with Keep off there is no upload step. Decisive: nothing else in [planSave] emits one, so the
     * mutation "planSave always uploads" turns this red and nothing else does.
     */
    @Test
    fun keep_off_uploads_nothing() {
        val steps = planSave(review(keep = false))
        assertEquals(listOf(ReceiptStep.Create(0), ReceiptStep.Attach(1, "dup-1")), steps)
        assertTrue(steps.none { it is ReceiptStep.Upload })
    }

    @Test
    fun upload_happens_once() {
        val r = applyResult(review(), ReceiptStep.Upload, StepResult.Ok("rcpt-1"))
        assertEquals("rcpt-1", r.receiptId)
        assertTrue(planSave(r).none { it is ReceiptStep.Upload })
    }

    @Test
    fun uploads_nothing_when_nothing_is_ticked() {
        val r = review().let { it.copy(rows = it.rows.map { row -> row.copy(ticked = false) }) }
        assertEquals(emptyList(), planSave(r))
    }

    /**
     * MAA2: rows 0 and 1 saved and row 2 failed -> the plan is row 2 alone. Decisive: the filter on `saved` is
     * the only thing dropping rows 0 and 1, so "planSave ignores saved" turns this red.
     */
    @Test
    fun retry_skips_written_rows() {
        var r = review(keep = false)
        r = r.copy(rows = r.rows.mapIndexed { i, row -> if (i == 2) row.copy(ticked = true) else row })
        r = applyResult(r, ReceiptStep.Create(0), StepResult.Ok("new-0"))
        r = applyResult(r, ReceiptStep.Attach(1, "dup-1"), StepResult.Ok())
        r = applyResult(r, ReceiptStep.Create(2), StepResult.Failed("Network", stop = false))
        assertEquals(listOf(ReceiptStep.Create(2)), planSave(r))
        assertEquals(1, unsavedCount(r))
    }

    @Test
    fun a_stop_marks_every_row_still_pending_with_the_limit() {
        var r = review(keep = false)
        r = r.copy(rows = r.rows.mapIndexed { i, row -> if (i == 2) row.copy(ticked = true) else row })
        r = applyResult(r, ReceiptStep.Create(0), StepResult.Failed("The item limit", stop = true))
        assertEquals(Saved.Failed("The item limit"), r.rows[0].saved)
        assertEquals(Saved.Failed(RECEIPT_LIMIT_ERROR), r.rows[1].saved)
        assertEquals(Saved.Failed(RECEIPT_LIMIT_ERROR), r.rows[2].saved)
        assertEquals(Saved.No, r.rows[3].saved)
    }

    @Test
    fun a_kept_receipt_id_reaches_every_purchase_and_none_without_keep() {
        val r = applyResult(review(), ReceiptStep.Upload, StepResult.Ok("rcpt-1"))
        assertEquals("rcpt-1", purchaseFor(r, r.rows[0], r.receiptId).receiptId)
        val off = r.copy(keep = false)
        assertNull(purchaseFor(off, off.rows[0], "rcpt-1").receiptId)
    }

    @Test
    fun carries_the_header_and_the_stated_warranty() {
        val r = review()
        val p = purchaseFor(r, r.rows[0], null)
        assertEquals(8_999L, p.priceMinor)
        assertEquals("EUR", p.currency)
        assertEquals(LocalDate(2026, 10, 3), p.purchasedOn)
        assertEquals("Baumarkt Nord", p.shop)
        assertEquals(LocalDate(2029, 10, 3), p.warrantyUntil)
        assertEquals(WarrantySource.DOCUMENT, p.warrantySource)
    }

    @Test
    fun a_header_date_change_recomputes_default_warranties() {
        val r = review()
        val moved = r.copy(header = r.header.copy(purchasedOn = LocalDate(2025, 1, 31)))
        val p = purchaseFor(moved, moved.rows[1], null)
        assertEquals(LocalDate(2027, 1, 31), p.warrantyUntil)
        assertEquals(WarrantySource.DEFAULT, p.warrantySource)
        // The stated one stays where the document put it.
        assertEquals(LocalDate(2029, 10, 3), purchaseFor(moved, moved.rows[0], null).warrantyUntil)
    }
}
