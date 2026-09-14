package com.taldro.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The owner's answer to 9.2, asserted as a shape rather than watched as an animation: the ~800 ms full-bleed
 * wash that settles into the 28 dp strip, so the colour of the screen can still be read from across a garage
 * now that the inventory fills it.
 *
 * A 412 × 915 dp window at 2.625× — the emulator these screenshots come from — with the strip 84 px tall
 * sitting 232 px down the window (a 66 px status bar plus a 158 px place bar).
 */
class ScanStateBloomTest {
    private val viewport = 2402
    private val stripTop = 232
    private val stripHeight = 84

    private fun at(p: Float) = bloomGeometry(p, viewport, stripTop, stripHeight)

    @Test
    fun at_the_instant_of_the_state_change_it_is_the_whole_screen_at_full_opacity() {
        val g = at(0f)
        assertEquals(0, g.topPx)
        assertEquals(viewport, g.heightPx)
        assertEquals(1f, g.alpha)
    }

    /**
     * The half of "settles into the strip" that a fade alone would not give: at the end the rectangle IS the
     * strip's rectangle. The strip underneath is already painted the same colour, so the wash does not vanish
     * from somewhere else — it lands on the band that keeps the colour.
     */
    @Test
    fun at_the_end_it_is_exactly_the_strip_and_invisible() {
        val g = at(1f)
        assertEquals(stripTop, g.topPx)
        assertEquals(stripHeight, g.heightPx)
        assertEquals(0f, g.alpha)
    }

    /** A wash that begins fading immediately reads as a flicker. It is held, then it falls. */
    @Test
    fun the_colour_is_held_at_full_before_it_fades() {
        assertEquals(1f, at(BLOOM_HOLD).alpha)
        assertTrue(at(BLOOM_HOLD + 0.01f).alpha < 1f, "the fade must start once the hold is over")
        assertEquals(0.5f, at(BLOOM_HOLD + (1f - BLOOM_HOLD) / 2f).alpha, absoluteTolerance = 0.001f)
    }

    /** It only ever shrinks and only ever moves down towards the strip; it never bounces. */
    @Test
    fun it_shrinks_and_descends_monotonically() {
        var previousHeight = Int.MAX_VALUE
        var previousTop = -1
        for (step in 0..20) {
            val g = at(step / 20f)
            assertTrue(g.heightPx <= previousHeight, "height grew at step $step")
            assertTrue(g.topPx >= previousTop, "top moved back up at step $step")
            previousHeight = g.heightPx
            previousTop = g.topPx
        }
    }

    /** Progress is clamped: a spring overshooting past 1 must not paint a negative-height rectangle. */
    @Test
    fun progress_outside_zero_to_one_is_clamped_to_the_two_ends() {
        assertEquals(at(0f), at(-0.5f))
        assertEquals(at(1f), at(1.5f))
    }

    /** "~800 ms", verbatim from the owner's answer, and the number the screenshots were caught against. */
    @Test
    fun the_bloom_lasts_about_eight_hundred_milliseconds() {
        assertEquals(800, BLOOM_MS)
    }
}
