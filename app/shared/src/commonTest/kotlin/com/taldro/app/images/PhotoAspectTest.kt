package com.taldro.app.images

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How tall `Item` reserves its photo box. The old answer was 4:3 for everything, which wasted a third of the
 * viewport on an item with no photograph and pillarboxed every upright one.
 */
class PhotoAspectTest {
    /**
     * A phone photograph held upright is 3:4, and it used to be fitted inside a 4:3 box — the image shrank
     * until its full HEIGHT fitted, so it occupied 9/16 of the width and left more than 43 % of the box as bare
     * ground down both sides. At its own ratio it fills the width.
     *
     * MUTATION: return `LANDSCAPE` unconditionally from `photoAspect` and this case fails at 1.333 vs 0.75.
     */
    @Test
    fun anUprightPhotographKeepsItsOwnShape() {
        assertEquals(PORTRAIT, photoAspect(width = 3000, height = 4000), TOLERANCE)
        assertEquals(PORTRAIT, photoAspect(width = 1080, height = 1440), TOLERANCE)
    }

    /** A landscape photograph is unchanged: 4:3 was always right for it. */
    @Test
    fun aLandscapePhotographIsUnchanged() {
        assertEquals(LANDSCAPE, photoAspect(width = 4000, height = 3000), TOLERANCE)
    }

    /** A square one sits between the ends and is neither clamped nor stretched. */
    @Test
    fun aSquarePhotographIsLeftSquare() {
        assertEquals(1f, photoAspect(width = 2000, height = 2000), TOLERANCE)
    }

    /**
     * The clamp is what stops "its own shape" meaning "any shape": a panorama would reserve a letterbox slot a
     * few dp tall, and a scanned receipt would push the description, the children and the properties off the
     * bottom of the screen. Both ends give way to the nearest allowed ratio.
     *
     * MUTATION: drop the `coerceIn` and the receipt below reports 0.27, far outside the bound asserted here.
     */
    @Test
    fun aPanoramaAndAReceiptAreClampedToTheEnds() {
        assertEquals(LANDSCAPE, photoAspect(width = 8000, height = 1000), TOLERANCE)
        assertEquals(PORTRAIT, photoAspect(width = 1000, height = 3700), TOLERANCE)
        assertTrue(photoAspect(1000, 3700) >= PORTRAIT)
        assertTrue(photoAspect(8000, 1000) <= LANDSCAPE)
    }

    /** Dimensions that describe no shape cannot be divided; the box falls back to the wide end. */
    @Test
    fun aDimensionlessImageFallsBackToLandscape() {
        assertEquals(LANDSCAPE, photoAspect(width = 0, height = 0), TOLERANCE)
        assertEquals(LANDSCAPE, photoAspect(width = 1200, height = 0), TOLERANCE)
        assertEquals(LANDSCAPE, photoAspect(width = -4, height = 3), TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 0.0001f
    }
}
