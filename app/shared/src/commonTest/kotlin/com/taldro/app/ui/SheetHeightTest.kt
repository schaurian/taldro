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
    /**
     * 45 % is the DESIGN's share and it governs once the window is big enough for the sheet's content to fit
     * inside it — about 1100 dp of offered height, which is a tablet or a phone in a large window. No phone is.
     */
    @Test
    fun aTallWindowStillGetsTheDesignsFortyFivePerCent() {
        assertEquals(0.45f, collapsedSheetFraction(1100f), 0.001f)
        assertEquals(0.45f, collapsedSheetFraction(1200f), 0.001f)
    }

    /**
     * On every PHONE the floor wins, and the floor is content, not a nicety: the band at its tallest, the
     * handle, the state row, the place block, and a thing row that is a two-line name with the item's number
     * on a line of its own. The heights here are what the sheet slot is actually OFFERED — the window less its
     * status bar — on the e2e AVD (914 − 49) and on the shortest phone the design is drawn for (640 − 49).
     *
     * Mutation: put [SHEET_MIN_DP] back to 380f and the 865 dp case reads 389, which is the sheet flow 15
     * failed on: the name's second line cut through the middle and the number below the fold.
     */
    @Test
    fun everyPhoneGetsTheRoomItsContentNeedsInstead() {
        listOf(865f, 800f, 700f, 616f, 591f).forEach { height ->
            val fraction = collapsedSheetFraction(height)
            assertTrue(fraction > 0.45f, "45 % of ${height}dp is under the floor, so the floor has to win")
            assertEquals(SHEET_MIN_DP, height * fraction, 0.5f, "the floor is in dp, because the content is")
        }
    }

    /**
     * And the cap may not quietly overrule the floor on the screens the app actually runs on. Mutation: put
     * [SHEET_MAX_COLLAPSED_FRACTION] back to 0.75f — the 591 dp case (a 640 dp phone) clamps to 443 dp, 49 dp
     * short of its own content, and clips the number again with nothing anywhere reporting that it did.
     */
    @Test
    fun theCapDoesNotClampAPhoneBelowItsContent() {
        listOf(865f, 616f, 591f).forEach { height ->
            assertEquals(
                SHEET_MIN_DP,
                height * collapsedSheetFraction(height),
                0.5f,
                "at ${height}dp the cap took the sheet below what it has to show",
            )
        }
    }

    /** Below about 579 dp of offered height the cap is the guard it was written as, and it still bites. */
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
