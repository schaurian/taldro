package com.taldro.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * App sweep 2, #10: the strip read "1 changes this session".
 * Mutation: `"$count changes this session"` back in `tapeCountLine` -> the first assertion fails.
 */
class TapeCountLineTest {
    @Test
    fun one_change_is_singular_and_more_are_plural() {
        assertEquals("1 change this session", tapeCountLine(1))
        assertEquals("2 changes this session", tapeCountLine(2))
        assertEquals("12 changes this session", tapeCountLine(12))
    }
}
