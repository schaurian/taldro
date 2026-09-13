package com.taldro.app.android

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * docs/design-tokens.md, Radius: `sm` 6, `md` 10, `lg` 14. The theme used to pass no `shapes` at all, so every
 * component reading `MaterialTheme.shapes` got M3's 8/12/16 — a `Theme.kt` that drops the parameter again
 * fails here on the first assertion.
 */
@RunWith(AndroidJUnit4::class)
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
        assertEquals(RoundedCornerShape(14.dp), shapes.large)
    }
}
