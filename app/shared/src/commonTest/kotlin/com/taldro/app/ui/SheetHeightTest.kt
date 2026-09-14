package com.taldro.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Redesign 3.3's 45 % is a fraction of the WINDOW; the sheet's action band is a fixed number of dp. The two
 * diverge as the screen gets shorter, and on a 360x640 dp phone they crossed: 45 % is 288 dp, a `Here` band is
 * about 168 of them once its three secondaries wrap to two rows, and the content column's `weight(1f)`
 * resolved to zero — the place headline and the item row rendered at zero height. Which is the bug 2595073
 * fixed at 411 dp, one screen size down, so the fix here is the arithmetic rather than another nudge.
 */
class SheetHeightTest {
    @Test
    fun aTallPhoneStillGetsTheDesignsFortyFivePerCent() {
        assertEquals(0.45f, collapsedSheetFraction(900f), 0.001f)
        assertEquals(0.45f, collapsedSheetFraction(800f), 0.001f)
    }

    @Test
    fun aShortPhoneGetsTheRoomTheBandNeedsInstead() {
        val fraction = collapsedSheetFraction(640f)
        assertTrue(fraction > 0.45f, "45 % of 640 dp is 288 dp, which the band alone very nearly fills")
        assertEquals(SHEET_MIN_DP, 640f * fraction, 0.5f, "the floor is in dp, because the band is")
    }

    @Test
    fun theCollapsedSheetIsNeverTheWholeScreen() {
        listOf(100f, 320f, 400f, 480f).forEach { height ->
            val fraction = collapsedSheetFraction(height)
            assertTrue(
                fraction <= SHEET_MAX_COLLAPSED_FRACTION,
                "at ${height}dp the collapsed sheet took $fraction of the window, which is not collapsed",
            )
        }
    }

    /** Degenerate constraints happen during the first measure pass; they must not produce a zero-height sheet. */
    @Test
    fun anUnmeasuredWindowFallsBackToTheDesignFraction() {
        assertEquals(0.45f, collapsedSheetFraction(0f), 0.001f)
        assertEquals(0.45f, collapsedSheetFraction(-1f), 0.001f)
    }
}
