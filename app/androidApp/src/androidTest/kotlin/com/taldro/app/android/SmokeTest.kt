package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First form (spec 9.3): launch the debug app and read `scan.state`. Task 7 adds the fake server, one broadcast and
 * `Resolved.Unknown`; task 8 adds `resolve.sheet`.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesIntoTheScanSurfaceIdle() {
        compose.onNodeWithTag(Tags.SCAN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")
    }
}
