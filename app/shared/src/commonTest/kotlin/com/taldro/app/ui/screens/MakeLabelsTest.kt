package com.taldro.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The labels sheet's first press counts LABELS, like the screen's title, and prints nothing yet (design review r2:
 * it said "Create the tag" under "1 label"). The web's `makeLabels` is the same table.
 */
class MakeLabelsTest {
    /** MUTATION: return the old `"Create the tag"` / `"Create $count tags"` -> this fails. */
    @Test
    fun the_first_press_counts_labels() {
        assertEquals("Make 1 label", makeLabels(1))
        assertEquals("Make 3 labels", makeLabels(3))
    }
}
