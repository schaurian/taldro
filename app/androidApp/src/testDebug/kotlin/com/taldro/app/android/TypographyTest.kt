package com.taldro.app.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.ui.theme.largeTitle
import com.taldro.app.ui.theme.sectionLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The type scale of docs/design/monochrome.md section 2, as the theme provides it: headings in the bundled DejaVu
 * Sans display face at 700, a 28/700 large title, a 13/600 section label, 15/400 body and 15/600 button labels.
 *
 * Mutation (T1): pass `typography = TaldroTypography` in `TaldroTheme` -> the display-face assertion fails.
 * Mutation (T2): set `bodyLarge` back to `scale(16, 24.0, Body)` -> the body assertion fails.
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
}
