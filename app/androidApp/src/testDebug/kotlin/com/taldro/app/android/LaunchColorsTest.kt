package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
 * Mutation (L3): put the teal `#0C6871` back as an arm stroke in ic_launcher_foreground.xml -> the launcher mark
 * is no longer one white ink.
 */
@RunWith(RobolectricTestRunner::class)
class LaunchColorsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "notnight")
    fun theLightSplashIsWhiteAndTheLauncherTileBlack() {
        assertEquals(hex(WHITE), hex(context.getColor(R.color.splash_background)))
        assertEquals(hex(BLACK), hex(context.getColor(R.color.ic_launcher_background)))
        assertEquals("launcher mark", setOf(hex(WHITE)), opaqueInks(R.drawable.ic_launcher_foreground))
        assertEquals("light splash mark", setOf(hex(BLACK)), opaqueInks(R.drawable.ic_splash))
    }

    @Test
    @Config(qualifiers = "night")
    fun theDarkSplashIsBlackAndTheLauncherTileBlack() {
        assertEquals(hex(BLACK), hex(context.getColor(R.color.splash_background)))
        assertEquals(hex(BLACK), hex(context.getColor(R.color.ic_launcher_background)))
    }

    @Test
    @Config(qualifiers = "night")
    fun theDarkSplashMarkIsWhite() {
        assertEquals("dark splash mark", setOf(hex(WHITE)), opaqueInks(R.drawable.ic_splash))
    }

    /** Every fully opaque pixel of the drawable, drawn at 2x its 108 dp viewport: the stroke inks, edges excluded. */
    private fun opaqueInks(id: Int): Set<String> {
        val drawable = requireNotNull(context.getDrawable(id))
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, SIZE, SIZE)
        drawable.draw(Canvas(bitmap))
        val pixels = IntArray(SIZE * SIZE).also { bitmap.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        return pixels.filter { it ushr ALPHA_SHIFT == OPAQUE }.map(::hex).toSet()
    }

    private fun hex(argb: Int) = "%08X".format(argb)

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
        const val SIZE = 216
        const val ALPHA_SHIFT = 24
        const val OPAQUE = 0xFF
    }
}
