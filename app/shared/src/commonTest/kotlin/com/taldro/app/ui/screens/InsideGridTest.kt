package com.taldro.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `Item`'s "Inside" grid caps at six cards and then offers **See all N** into the level. The offer was composed
 * whatever N was, so an item with two children showed "See all 2" directly under both of them.
 */
class InsideGridTest {
    /**
     * MUTATION: make `showsSeeAll` return `true` unconditionally and every case below the cap fails.
     */
    @Test
    fun seeAllIsOfferedOnlyWhenTheGridIsHoldingSomethingBack() {
        assertFalse(showsSeeAll(0L), "a childless item gets Open inside, not See all 0")
        assertFalse(showsSeeAll(1L))
        assertFalse(showsSeeAll(2L), "both cards are on screen")
        assertFalse(showsSeeAll(6L), "the cap itself: all six are on screen")
        assertTrue(showsSeeAll(7L), "the seventh is the first one the grid cannot show")
        assertTrue(showsSeeAll(40L))
    }
}
