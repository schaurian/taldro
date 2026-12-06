package com.taldro.app.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The frames before Compose runs (docs/design/monochrome.md sections 8 and 9): the splash ground is #FFFFFF in light
 * and #000000 in dark, so the first frame matches the first screen, and the launcher tile is #000000 in both, under a
 * white mark. `scripts/brand-assets.py` writes these resources.
 *
 * Mutation (L1): set `splash_background` in values-night/colors.xml back to #13110E -> the night case fails.
 * Mutation (L2): set `ic_launcher_background` back to #F6F3EE -> both launcher assertions fail.
 */
@RunWith(RobolectricTestRunner::class)
class LaunchColorsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "notnight")
    fun theLightSplashIsWhiteAndTheLauncherTileBlack() {
        assertEquals(hex(WHITE), hex(context.getColor(R.color.splash_background)))
        assertEquals(hex(BLACK), hex(context.getColor(R.color.ic_launcher_background)))
    }

    @Test
    @Config(qualifiers = "night")
    fun theDarkSplashIsBlackAndTheLauncherTileBlack() {
        assertEquals(hex(BLACK), hex(context.getColor(R.color.splash_background)))
        assertEquals(hex(BLACK), hex(context.getColor(R.color.ic_launcher_background)))
    }

    private fun hex(argb: Int) = "%08X".format(argb)

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
    }
}
