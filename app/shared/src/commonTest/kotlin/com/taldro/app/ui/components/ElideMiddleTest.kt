package com.taldro.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Review r1, P2 #13: a long locate line lost its START ("…ent › Shelf 1 › Christmas decorations"). It now loses
 * its middle, a whole name at a time, keeping the root and as many of the nearest names as fit. "Fits" here is a
 * character budget standing in for the measured width the screen passes.
 */
class ElideMiddleTest {
    private val chain = listOf("Basement", "Shelf 1", "Christmas decorations", "Glass baubles")

    private fun within(n: Int): (String) -> Boolean = { it.length <= n }

    @Test
    fun aChainThatFitsIsLeftWhole() {
        assertEquals(
            "Basement › Shelf 1 › Christmas decorations › Glass baubles",
            elideMiddle(chain, within(100)),
        )
    }

    /**
     * MUTATION: drop the middle loop (go straight to "… › last") -> "… › Glass baubles" comes back instead of the
     * root plus the two nearest names.
     * MUTATION: keep the FIRST names instead of the nearest (`segments.take(…)`) -> "Shelf 1" survives instead.
     */
    @Test
    fun theMiddleGoesFirstAndTheRootAndTheNearestNamesStay() {
        assertEquals(
            "Basement › … › Christmas decorations › Glass baubles",
            elideMiddle(chain, within(52)),
        )
        assertEquals("Basement › … › Glass baubles", elideMiddle(chain, within(30)))
    }

    /** Past that, the nearest name alone, after an ellipsis; the row's start ellipsis handles what is left. */
    @Test
    fun theNearestNameIsTheLastThingLeft() {
        assertEquals("… › Glass baubles", elideMiddle(chain, within(20)))
    }

    /** Two names have no middle to lose: the start ellipsis is the only cut left, as before. */
    @Test
    fun twoNamesAreNeverRewritten() {
        assertEquals("Basement › Shelf 1", elideMiddle(listOf("Basement", "Shelf 1"), within(3)))
    }
}
