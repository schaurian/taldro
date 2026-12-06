package com.taldro.app.android

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * docs/design/monochrome.md, Radius: chips 6, controls 10, cards and sheets 16. The theme used to pass no `shapes`
 * at all, so every component reading `MaterialTheme.shapes` got M3's 8/12/16 — a `Theme.kt` that drops the
 * parameter again fails here on the first assertion.
 */
@RunWith(RobolectricTestRunner::class)
class ThemeShapesTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theThemeCarriesTheRadiusTokens() {
        lateinit var shapes: Shapes
        compose.setContent { TaldroTheme(darkTheme = false) { shapes = MaterialTheme.shapes } }
        compose.waitForIdle()
        assertEquals(RoundedCornerShape(6.dp), shapes.small)
        assertEquals(RoundedCornerShape(10.dp), shapes.medium)
        assertEquals(RoundedCornerShape(16.dp), shapes.large)
    }
}
