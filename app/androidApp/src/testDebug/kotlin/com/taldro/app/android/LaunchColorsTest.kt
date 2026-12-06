package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import com.taldro.app.ui.theme.DarkBase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The frames before Compose runs (docs/design/theme.md sections 9 and 10): the splash ground is #FFFFFF in light
 * and the dark base ([DarkBase]) in dark, on Android and iOS alike, so the first frame matches the first screen. The
 * mark on it is taldro's own: teal arms and a kraft box, the dark scheme's lighter pair at night. The launcher tile
 * is white under the light pair. `scripts/brand-assets.py` writes these resources.
 *
 * Mutation (L1): set `splash_background` in values-night/colors.xml back to #000000 -> the night case fails.
 * Mutation (L4): change [DarkBase] and leave the iOS LaunchBackground alone -> the iOS case fails.
 * Mutation (L2): set `ic_launcher_background` back to #000000 -> the launcher assertion fails.
 * Mutation (L3): make the arms of ic_splash.xml black -> the light splash mark loses its teal.
 */
@RunWith(RobolectricTestRunner::class)
class LaunchColorsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "notnight")
    fun theLightSplashIsWhiteWithTheColouredMark() {
        assertEquals(hex(WHITE), hex(context.getColor(R.color.splash_background)))
        assertEquals(hex(WHITE), hex(context.getColor(R.color.ic_launcher_background)))
        assertEquals("launcher mark", setOf(TEAL, KRAFT), opaqueInks(R.drawable.ic_launcher_foreground))
        assertEquals("light splash mark", setOf(TEAL, KRAFT), opaqueInks(R.drawable.ic_splash))
    }

    @Test
    @Config(qualifiers = "night")
    fun theDarkSplashIsTheDarkBaseWithTheLighterMark() {
        assertEquals(hex(DarkBase.toArgb()), hex(context.getColor(R.color.splash_background)))
        assertEquals("dark splash mark", setOf(DARK_TEAL, DARK_KRAFT), opaqueInks(R.drawable.ic_splash))
    }

    /** The iOS launch screen's dark colour is the same base (its asset catalogue cannot read Kotlin). */
    @Test
    fun theIosDarkLaunchColourIsTheDarkBase() {
        val json = File("../iosApp/taldro/Assets.xcassets/LaunchBackground.colorset/Contents.json").readText()
        val dark = json.substringAfter("\"value\" : \"dark\"")
        val channel = { name: String ->
            Regex("\"$name\" : \"0x([0-9A-Fa-f]{2})\"").find(dark)!!.groupValues[1].toInt(HEX)
        }
        val argb = DarkBase.toArgb()
        assertEquals(
            listOf(argb shr RED_SHIFT and CHANNEL, argb shr GREEN_SHIFT and CHANNEL, argb and CHANNEL),
            listOf(channel("red"), channel("green"), channel("blue")),
        )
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
        const val TEAL = "FF0C6871"
        const val KRAFT = "FFBB9864"
        const val DARK_TEAL = "FF4FC1CC"
        const val DARK_KRAFT = "FFDDB97F"
        const val SIZE = 216
        const val ALPHA_SHIFT = 24
        const val OPAQUE = 0xFF
        const val HEX = 16
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
        const val CHANNEL = 0xFF
    }
}
