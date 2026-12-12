package com.taldro.app.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ImportBlockBody
import com.taldro.app.ui.screens.InventoriesSecondaryRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.InventoriesUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * The Inventories screen in an app's words, not a browser's (design review r2): no "No file chosen." under
 * **Choose a file**, and **Refresh** drawn as the utility it is rather than as a second teal link.
 */
@RunWith(RobolectricTestRunner::class)
class InventoriesWordsTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * MUTATION: compose the file line with `state.importFile ?: ImportCopy.CANCELLED` again -> "No file chosen." is
     * on screen and the first assertion fails.
     */
    @Test
    fun nothingChosenSaysNothingAndAChosenFileIsNamed() {
        var state by mutableStateOf(InventoriesUiState())
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ImportBlockBody(state = state, onPick = {}, onImport = {}, onContinue = {}, onForget = {})
            }
        }
        assertTrue(
            "the browser's wording is on a phone screen",
            compose.onAllNodesWithText("No file chosen.").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "a file line with no file in it",
            compose.onAllNodes(hasTestTag(Tags.INVENTORIES_IMPORT_FILE)).fetchSemanticsNodes().isEmpty(),
        )
        state = InventoriesUiState(importFile = "home-2026-12-12.zip")
        compose.onNodeWithText("home-2026-12-12.zip").assertExists()
    }

    /**
     * MUTATION: drop `colors = ButtonDefaults.textButtonColors(contentColor = onSurfaceVariant)` from Refresh -> it is
     * drawn in the primary teal, like Join, and the second assertion fails.
     */
    @Test
    fun refreshIsDrawnInTheMutedInkAndJoinInTheLinkTeal() {
        var primary = Color.Unspecified
        var muted = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                primary = MaterialTheme.colorScheme.primary
                muted = MaterialTheme.colorScheme.onSurfaceVariant
                Box(Modifier.width(ROW_DP.dp).background(MaterialTheme.colorScheme.surface)) {
                    InventoriesSecondaryRow(onJoin = {}, onRefresh = {})
                }
            }
        }
        compose.waitForIdle()
        val join = darkestPixelOf(Tags.INVENTORIES_JOIN)
        val refresh = darkestPixelOf(Tags.INVENTORIES_REFRESH)
        assertTrue("Join is not the link teal: $join vs $primary", near(join, primary))
        assertTrue("Refresh is drawn like a primary link: $refresh", !near(refresh, primary))
        assertTrue("Refresh is not the muted ink: $refresh vs $muted", near(refresh, muted))
    }

    private fun darkestPixelOf(tag: String): Color {
        val pixels = compose.onNodeWithTag(tag, useUnmergedTree = true).captureByPixelCopy().toPixelMap()
        var darkest = pixels[0, 0]
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val pixel = pixels[x, y]
                if (pixel.luminance() < darkest.luminance()) darkest = pixel
            }
        }
        return darkest
    }

    private fun near(
        a: Color,
        b: Color,
    ): Boolean = abs(a.red - b.red) < EPS && abs(a.green - b.green) < EPS && abs(a.blue - b.blue) < EPS

    private companion object {
        const val ROW_DP = 360
        const val EPS = 0.06f
    }
}
