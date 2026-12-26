package com.taldro.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * App sweep 2, #3: with the keyboard up over a search, Home's header rows and thumb bar left the results zero
 * rows tall (iOS capture `l01-search-drill`). They fold away exactly while the search has focus AND the
 * keyboard is up; Back on Android hides the keyboard but keeps the focus, and must bring **New item** back.
 *
 * Mutation: `val all = !searchFocused` in `homeChrome` -> the focused-without-keyboard case folds and the
 * second assertion fails. Mutation: `val all = true` -> the first assertion fails.
 */
class HomeChromeTest {
    @Test
    fun typing_a_search_folds_everything_but_the_search() {
        assertEquals(
            HomeChrome(header = false, tape = false, bar = false),
            homeChrome(searchFocused = true, keyboardUp = true),
        )
        assertEquals(
            HomeChrome(header = true, tape = true, bar = true),
            homeChrome(searchFocused = true, keyboardUp = false),
        )
        assertEquals(
            HomeChrome(header = true, tape = true, bar = true),
            homeChrome(searchFocused = false, keyboardUp = true),
        )
        assertEquals(false, homeChrome(searchFocused = false, keyboardUp = false, hasTape = false).tape)
    }
}
