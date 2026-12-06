package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.ui.components.ItemNumberBadge
import com.taldro.app.ui.components.TagBadge
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The tag chips and the number badge are painted in the TERTIARY roles: a `--muted` chip with `--foreground` text and
 * a foreground-outlined number (docs/design/monochrome.md section 5). The class keeps its old kraft name.
 */
@RunWith(RobolectricTestRunner::class)
class KraftBadgesTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Mutation (K1): put `primaryContainer` back as `TagBadge`'s colour -> the dark case fails (#333333, not the
     * #292929 `--muted`); in light the two roles are the same grey.
     */
    @Test
    fun aTagIsFilledWithTheTertiaryContainerInBothSchemes() {
        var dark by mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark) { Box(wrapped) { TagBadge("wrench") } }
        }
        assertEquals("light", LightColors.tertiaryContainer, dominant())
        dark = true
        compose.waitForIdle()
        assertEquals("dark", DarkColors.tertiaryContainer, dominant())
    }

    /** Mutation (K2): put `outlineVariant` back as the badge's border -> its edge is not the tertiary. */
    @Test
    fun theNumberBadgeIsOutlinedInTheTertiary() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { Box(wrapped) { ItemNumberBadge("000-042") } }
        }
        val pixels = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()
        // Halfway down the left edge: the 1 dp border (about 2.6 px at the test's 420 dpi), clear of the rounded
        // corners and of the text.
        assertEquals(LightColors.tertiary, pixels[1, pixels.height / 2])
    }

    private val wrapped = Modifier.wrapContentSize(Alignment.TopStart).testTag(TAG)

    /** The most common colour in the captured badge: its fill, since the glyphs cover far less of it. */
    private fun dominant(): Color {
        val pixels = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()
        val counts = mutableMapOf<Color, Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) counts.merge(pixels[x, y], 1, Int::plus)
        return counts.maxByOrNull { it.value }?.key ?: error("nothing captured")
    }

    // The root hands its first child the whole window as fixed constraints, so the tagged box wraps the badge
    // explicitly; without it the capture is the window and the dominant colour the window background.
    private companion object {
        const val TAG = "kraft.badge"
    }
}
