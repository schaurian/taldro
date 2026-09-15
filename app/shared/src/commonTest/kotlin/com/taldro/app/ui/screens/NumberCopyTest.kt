package com.taldro.app.ui.screens

import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.offersCreate
import com.taldro.app.ui.text.COUNTER_EXHAUSTED
import com.taldro.app.ui.text.NUMBERS_EXHAUSTED_MESSAGE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The number's words, as pure functions, so the owner's copy is pinned by a test and not by a screenshot. */
class NumberCopyTest {
    private val tag = ScannedTag("000-042", ScanSource.MANUAL, Instant.fromEpochMilliseconds(0))

    private fun resolved(r: Resolution) = ScanState.Resolved(tag, r)

    /**
     * Item 7. Mutation: delete the `numberShaped` arm from `lookupOfferFor` — a number falls through to the
     * generic arm and the reader is offered «Look up "000-042" as a code», which names the one thing it is
     * not, on the screen where the distinction decides which door they take.
     */
    @Test
    fun a_number_shaped_query_is_offered_as_a_number_and_everything_else_as_a_code() {
        assertEquals("Look the number up", lookupOfferFor("000-042"))
        assertEquals("Look the number up", lookupOfferFor("999-999"))
        assertEquals("Look up “04a7f2b1” as a code", lookupOfferFor("04a7f2b1"))
        // `000042` is not the counter's rendering, so it stays the generic offer rather than claiming to be
        // a number: the predicate matches exactly what the API prints, and nothing that merely resembles it.
        assertEquals("Look up “000042” as a code", lookupOfferFor("000042"))
        // A phrase, or something too short to be a tag: nothing is offered at all.
        assertNull(lookupOfferFor("blue mug"))
        assertNull(lookupOfferFor("cu"))
        assertNull(lookupOfferFor(""))
    }

    /**
     * The whole question an empty **Number** box raises, answered per inventory. Mutation: return the `auto`
     * line unconditionally — an inventory with numbering OFF promises a number it will never hand out.
     */
    @Test
    fun the_create_field_s_hint_names_the_number_an_empty_box_will_get() {
        // ONE short line, and the number itself. Mutation: go back to "Gets the next number automatically" and
        // the line wraps to three under the narrow box, pushing **Add** past the ThumbBar's cap at 200 % text.
        assertEquals("Next: 000-000", numberHint("", Numbering.AUTO, nextNumber = 0))
        assertEquals("Next: 000-042", numberHint("", Numbering.AUTO, nextNumber = 42))
        assertEquals("No number unless you give one", numberHint("", Numbering.OFF, nextNumber = 42))
        assertEquals("Next: 000-042", numberHint("   ", Numbering.AUTO, nextNumber = 42))
        // The counter's end is not a number, so the line says so rather than naming one.
        assertEquals("Every number is used", numberHint("", Numbering.AUTO, nextNumber = COUNTER_EXHAUSTED))
        // Nothing is said once something has been typed: neither line is true of a box with a number in it.
        assertNull(numberHint("SN-1", Numbering.AUTO, nextNumber = 42))
        assertNull(numberHint("SN-1", Numbering.OFF, nextNumber = 42))
    }

    /**
     * Every number is gone and the app said nothing at all: the 409 fell to a generic banner. Mutation: drop
     * the `NumbersExhausted` arm from `ItemViewModel.applyError` or the `RefusalReason` arm from
     * `sheetBannerError` and the reader is told "Something went wrong" about a state with two clear ways out.
     */
    @Test
    fun the_exhausted_counter_names_both_ways_out() {
        assertTrue(NUMBERS_EXHAUSTED_MESSAGE.contains("999-999"))
        assertTrue(NUMBERS_EXHAUSTED_MESSAGE.contains("give this item a number"))
        assertTrue(NUMBERS_EXHAUSTED_MESSAGE.contains("inventory's settings"), "where the other way out lives")
    }

    /**
     * Item 6. Mutation: drop the `retired` arm from `resolutionLabel` and from `sheetStateRole` — a number
     * whose item was DELETED reads exactly like a tag nobody has ever used, in the unknown colour, above a
     * **Create item** button that cannot succeed.
     */
    @Test
    fun a_retired_number_is_its_own_sheet_state_and_offers_no_create() {
        val retired = Resolution.Unknown("000-042", retired = true)
        val fresh = Resolution.Unknown("000-042")

        assertEquals(RETIRED_LABEL, sheetStateLabel(resolved(retired)))
        assertEquals("This tag is not used yet", sheetStateLabel(resolved(fresh)))
        assertEquals(SheetRole.TRASHED, sheetStateRole(resolved(retired)), "it is the trace of a deleted item")
        assertEquals(SheetRole.UNKNOWN, sheetStateRole(resolved(fresh)))
        assertFalse(retired.offersCreate)
        assertTrue(fresh.offersCreate)
    }
}
