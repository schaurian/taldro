package com.taldro.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals

/** Spec 3.4: ADDED rises with the session count, 0.4 at the first row and 0.9 from the eleventh. */
class HapticScaleTest {
    @Test
    fun firstRowIsFourTenths() = assertEquals(0.4f, addedScale(0f))

    @Test
    fun eleventhRowIsNineTenths() = assertEquals(0.9f, addedScale(1f))

    @Test
    fun halfwayIsSixAndAHalfTenths() = assertEquals(0.65f, addedScale(0.5f))

    @Test
    fun outOfRangeIsClamped() {
        assertEquals(0.4f, addedScale(-3f))
        assertEquals(0.9f, addedScale(7f))
    }
}
