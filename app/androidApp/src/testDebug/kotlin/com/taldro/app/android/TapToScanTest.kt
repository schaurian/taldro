package com.taldro.app.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ScanStrip
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 7.5: the one control iOS needs that Android does not. It is composed off `ScannerState`, not off a
 * platform check, so this Android suite can hold both halves of the rule.
 */
@RunWith(RobolectricTestRunner::class)
class TapToScanTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun requiresGestureShowsAFiftySixDpPrimary() {
        var taps = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ScanStrip(
                    state = ScanState.Idle,
                    scanner = ScannerState.RequiresGesture,
                    status = null,
                    onLookup = {},
                    onTapToScan = { taps++ },
                )
            }
        }
        compose.onNodeWithTag(Tags.SCAN_TAP_TO_SCAN).assertIsDisplayed().assertHeightIsAtLeast(56.dp)
        // Review #22: the button the band names ("Tap Scan to read a tag"). Mutation: label it "Tap to scan".
        compose.onNodeWithTag(Tags.SCAN_TAP_TO_SCAN).assertTextEquals("Scan")
        compose.onNodeWithTag(Tags.SCAN_TAP_TO_SCAN).performClick()
        assertEquals(1, taps)
    }

    /** Android reports Armed and must not grow a control that does nothing there. */
    @Test
    fun armedShowsNoTapControl() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ScanStrip(
                    state = ScanState.Idle,
                    scanner = ScannerState.Armed,
                    status = null,
                    onLookup = {},
                    onTapToScan = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.SCAN_TAP_TO_SCAN).assertDoesNotExist()
    }
}
