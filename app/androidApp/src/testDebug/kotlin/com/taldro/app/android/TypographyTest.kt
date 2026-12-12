package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.ui.theme.largeTitle
import com.taldro.app.ui.theme.numberMono
import com.taldro.app.ui.theme.sectionLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The type scale of docs/design/theme.md section 2, as the theme provides it: headings in the bundled DejaVu
 * Sans display face at 700, a 28/700 large title, a 13/600 section label, 15/400 body and 15/600 button labels.
 *
 * Mutation (T1): pass `typography = TaldroTypography` in `TaldroTheme` -> the display-face assertion fails.
 * Mutation (T2): set `bodyLarge` back to `scale(16, 24.0, Body)` -> the body assertion fails.
 * Mutation (T3): point `taldroTypography()` at `FontFamily.Default` instead of the bundled font -> the rendered
 * heading is as wide as the system sans and the second case fails.
 * Mutation (T5, parity L5): set `bodyMedium` back to `scale(14, 19.6, Body)` -> the bodyMedium assertion fails.
 */
@RunWith(RobolectricTestRunner::class)
class TypographyTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theThemeProvidesTheSpecsTypeScale() {
        var type: Typography? = null
        compose.setContent { TaldroTheme(darkTheme = false) { type = MaterialTheme.typography } }
        compose.waitForIdle()
        val t = requireNotNull(type)

        assertNotEquals("headings are in the display face", FontFamily.Default, t.headlineLarge.fontFamily)
        assertEquals("display and headings share one face", t.headlineLarge.fontFamily, t.displaySmall.fontFamily)
        assertEquals("body stays in the system sans", FontFamily.Default, t.bodyLarge.fontFamily)
        assertEquals("large title size", 28.sp, t.largeTitle.fontSize)
        assertEquals("large title weight", FontWeight(700), t.largeTitle.fontWeight)
        assertEquals("section label size", 13.sp, t.sectionLabel.fontSize)
        assertEquals("section label weight", FontWeight(600), t.sectionLabel.fontWeight)
        assertEquals("body size", 15.sp, t.bodyLarge.fontSize)
        assertEquals("body weight", FontWeight(400), t.bodyLarge.fontWeight)
        assertEquals("button label size", 15.sp, t.labelLarge.fontSize)
        assertEquals("button label weight", FontWeight(600), t.labelLarge.fontWeight)
    }

    /**
     * Titles are a row's name or a card's title, which the web draws as system-sans text at 600 -- not as headings
     * (release polish 2026-12-08). Mutation (T6): put `titleMedium` back into `withDisplay` -> the face assertion
     * fails. Mutation (T7): `titleMedium` at `Heading` -> the weight assertion fails.
     */
    @Test
    fun titlesAreInTheSystemSansAt600AndBodyMediumIsTheSpecsBody() {
        var type: Typography? = null
        compose.setContent { TaldroTheme(darkTheme = false) { type = MaterialTheme.typography } }
        compose.waitForIdle()
        val t = requireNotNull(type)

        listOf(t.titleLarge, t.titleMedium, t.titleSmall).forEach { title ->
            assertEquals(
                "titles are in the system sans, like the web's row names",
                FontFamily.Default,
                title.fontFamily,
            )
            assertEquals("titles are 600, like the web's row names", FontWeight(600), title.fontWeight)
        }
        assertEquals("labels stay in the system sans", FontFamily.Default, t.labelLarge.fontFamily)
        assertEquals("bodyMedium size", 15.sp, t.bodyMedium.fontSize)
        assertEquals("bodyMedium weight", FontWeight(400), t.bodyMedium.fontWeight)
    }

    /** The bundled face actually loads and lays out: DejaVu Sans Bold sets this line wider than the system sans. */
    @Test
    fun aHeadingIsSetInTheDisplayFaceAndNotTheSystemSans() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column(Modifier.wrapContentSize(Alignment.TopStart)) {
                    val heading = MaterialTheme.typography.headlineLarge
                    Text(SAMPLE, style = heading, softWrap = false, modifier = Modifier.testTag("display"))
                    Text(
                        SAMPLE,
                        style = heading.copy(fontFamily = FontFamily.Default),
                        softWrap = false,
                        modifier = Modifier.testTag("system"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val display = compose.onNodeWithTag("display").getUnclippedBoundsInRoot().width
        val system = compose.onNodeWithTag("system").getUnclippedBoundsInRoot().width
        assertTrue("DejaVu Sans Bold is $display wide, the system sans $system", display > system)
    }

    /**
     * Item numbers and tags are set in the BUNDLED DejaVu Sans Mono, not the platform monospace: iOS's Menlo has
     * no numero sign, so "№ 000-042" fell back to a glyph that read "N°" (design review r2), and one bundled face
     * draws the same on both platforms.
     *
     * MUTATION (T6): provide `FontFamily.Monospace` instead of `taldroMonoFamily()` in `TaldroTheme` -> the
     * family assertion fails.
     */
    @Test
    fun numbersAndTagsAreSetInTheBundledMonoThatHasTheNumeroSign() {
        var family: FontFamily? = null
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val number = MaterialTheme.typography.numberMono
                family = number.fontFamily
                Text(NUMBER, style = number, softWrap = false, modifier = Modifier.testTag("bundled"))
            }
        }
        compose.waitForIdle()
        assertNotEquals("the platform monospace", FontFamily.Monospace, family)
        assertTrue(
            "the number lays out",
            compose
                .onNodeWithTag("bundled")
                .getUnclippedBoundsInRoot()
                .width.value > 0f,
        )
    }

    private companion object {
        const val NUMBER = "№ 000-042"
        const val SAMPLE = "Kitchen drawer 042"
    }
}
