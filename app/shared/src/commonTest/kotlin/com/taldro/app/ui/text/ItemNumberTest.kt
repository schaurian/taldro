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
}
