package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.screens.SignOutButton
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Settings' Sign out is the secondary (outlined) button, not the screen's filled primary (release polish
 * 2026-12-08): leaving is not what Settings is for, and the web draws Sign out outlined.
 * Mutation (SO1): make `SignOutButton` a `TaldroButton` -> the button's dominant colour is the teal fill.
 */
@RunWith(RobolectricTestRunner::class)
class SignOutButtonTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun signOutIsOutlinedNotFilled() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.wrapContentSize(Alignment.TopStart).width(320.dp).testTag(TAG)) {
                    SignOutButton(busy = false, onClick = {})
                }
            }
        }
        compose.waitForIdle()
        val pixels = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()
        val counts = mutableMapOf<Color, Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) counts.merge(pixels[x, y], 1, Int::plus)
        assertEquals(LightColors.background, counts.maxByOrNull { it.value }?.key)
    }

    private companion object {
        const val TAG = "signout.probe"
    }
}
