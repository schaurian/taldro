package com.taldro.app.ui.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemNumberTest {
    @Test
    fun counterNumber_renders_the_api_s_own_three_and_three() {
        assertEquals("000-000", counterNumber(0))
        assertEquals("000-042", counterNumber(42))
        assertEquals("001-000", counterNumber(1_000))
        assertEquals("999-999", counterNumber(999_999))
    }

    @Test
    fun counterNumber_is_null_at_the_counter_s_end_and_below_its_start() {
        // 1 000 000 is not a number: it is "every number is used", and `1000-000` would name one no
        // inventory can hold. The settings block says that in words instead.
        assertNull(counterNumber(COUNTER_EXHAUSTED))
        assertNull(counterNumber(COUNTER_EXHAUSTED + 1))
        assertNull(counterNumber(-1))
    }

    @Test
    fun numberShaped_matches_the_counter_s_rendering_and_nothing_else() {
        assertTrue(numberShaped("000-042"))
        assertTrue(numberShaped("999-999"))
        // Anything a person could also have meant as a name or a tag is NOT number-shaped: this predicate
        // only ever decides what to OFFER, and offering the wrong door is worse than offering none.
        assertFalse(numberShaped("00-042"))
        assertFalse(numberShaped("0000-042"))
        assertFalse(numberShaped("000-0421"))
        assertFalse(numberShaped("000042"))
        assertFalse(numberShaped("abc-def"))
        assertFalse(numberShaped(" 000-042"))
        assertFalse(numberShaped("000-042 "))
        assertFalse(numberShaped(""))
    }

    @Test
    fun numberLabel_carries_the_numeral_sign() {
        assertEquals("№ 000-042", numberLabel("000-042"))
    }

    // --- compareNumbers (#167, parity row H8a) -----------------------------------------------------------

    /**
     * The counter's own numbers are zero-padded, so text order and number order agree for them. This is the
     * case that made the sort worth writing rather than reusing the web's `localeCompare`.
     */
    @Test
    fun compareNumbers_reads_the_digits_as_digits() {
        assertTrue(compareNumbers("9", "10") < 0, "nine before ten, as a person counting would")
        assertTrue(compareNumbers("10", "9") > 0)
        assertTrue(compareNumbers("000-009", "000-010") < 0)
        assertTrue(compareNumbers("000-004", "000-042") < 0)
        assertTrue(compareNumbers("001-000", "000-999") > 0, "the first group decides before the second")
    }

    /** A custom number is text, and text between the digit runs is compared as text. */
    @Test
    fun compareNumbers_walks_the_text_between_the_digit_runs() {
        assertTrue(compareNumbers("shelf-2", "shelf-10") < 0)
        assertTrue(compareNumbers("sheet-2", "shelf-2") < 0, "sheet before shelf: e before l")
        assertTrue(compareNumbers("Shelf-2", "shelf-3") < 0, "case is not a difference in a number")
        assertTrue(compareNumbers("000-004", "shelf-1") < 0, "digits before letters, as their codepoints are")
    }

    /** Two spellings of the same number are the same number. */
    @Test
    fun compareNumbers_ignores_the_padding_itself() {
        assertEquals(0, compareNumbers("000-004", "000-0004"))
        assertEquals(0, compareNumbers("7", "007"))
        assertEquals(0, compareNumbers("", ""))
    }

    /** A prefix is the smaller of the two: `000-04` is not `000-040`. */
    @Test
    fun compareNumbers_puts_the_shorter_one_first_when_one_runs_out() {
        assertTrue(compareNumbers("shelf", "shelf-1") < 0)
        assertTrue(compareNumbers("", "000-000") < 0)
    }
}
