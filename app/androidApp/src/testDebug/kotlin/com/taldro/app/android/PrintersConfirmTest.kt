package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.screens.BELOW_CONFIRM_DP
import com.taldro.app.ui.screens.ConfirmRemoval
import com.taldro.app.ui.screens.PrintersTags
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Printers > Remove agent asks first, in place on the card -- and the card is the LAST thing on the screen, so the
 * question used to be composed below the fold: on a small phone the red confirm sat under the gesture bar and a
 * tap missed it. This pins that the confirmation brings itself fully into the scrolling viewport when it appears.
 *
 * The fixture is the screen's shape in miniature: a short scrolling column whose content ends exactly where the
 * viewport does, with the Remove agent control on that last line.
 */
@RunWith(RobolectricTestRunner::class)
class PrintersConfirmTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * MUTATION (MU6): `bring.bringIntoView(...)` removed from `ConfirmRemoval` -> the confirm is laid out below the
     * viewport (its top is past the column's bottom) and the bounds assertion fails.
     * MUTATION (MU7): the rect without `+ below` -> the buttons land flush on the viewport's bottom edge and the
     * room assertion fails.
     */
    @Test
    fun the_removal_confirm_scrolls_itself_fully_into_view() {
        var asking by mutableStateOf(false)
        var confirmed = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                // A Box first: the theme's surface propagates its minimum constraints, which would stretch the
                // column to the whole window and leave nothing below the fold.
                Box(
                    Modifier.fillMaxSize(),
                ) { Viewport(asking, onConfirm = { confirmed++ }, onKeep = { asking = false }) }
            }
        }
        asking = true
        compose.waitForIdle()

        // Unclipped positions: `getBoundsInRoot` is CLIPPED to the scrolling parent, so a button laid out below
        // the fold would report a zero-height rectangle at the viewport's edge and pass any "inside" check.
        val viewport = compose.onNodeWithTag(VIEWPORT).fetchSemanticsNode()
        val top = viewport.positionInRoot.y
        val bottom = top + viewport.size.height
        for (tag in listOf(PrintersTags.confirm(AGENT), PrintersTags.keep(AGENT))) {
            val button = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val buttonTop = button.positionInRoot.y
            val buttonBottom = buttonTop + button.size.height
            assertTrue("$tag top $buttonTop is above the viewport top $top", buttonTop >= top)
            // Not flush with the edge: the card's padding and the screen's margin under it are on screen too.
            val room = with(compose.density) { BELOW_CONFIRM_DP.dp.toPx() }
            assertTrue(
                "$tag bottom $buttonBottom leaves less than $room px above the viewport bottom $bottom",
                buttonBottom <= bottom - room + 1f,
            )
        }
        compose.onNodeWithTag(PrintersTags.confirm(AGENT)).performClick()
        compose.waitForIdle()
        assertEquals(1, confirmed)
    }

    @Composable
    private fun Viewport(
        asking: Boolean,
        onConfirm: () -> Unit,
        onKeep: () -> Unit,
    ) {
        Column(
            Modifier
                .height(VIEWPORT_DP.dp)
                .fillMaxWidth()
                // Before the scroll, so the tag is the VIEWPORT's bounds and not the content's.
                .testTag(VIEWPORT)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height((VIEWPORT_DP - LAST_LINE_DP).dp))
            if (asking) {
                ConfirmRemoval(
                    id = AGENT,
                    sentence = "Remove e2e agent? It stops printing at once.",
                    action = "Remove agent",
                    onConfirm = onConfirm,
                    onKeep = onKeep,
                )
                // What the screen has under the confirm: the card's bottom padding and the screen's margin.
                Spacer(Modifier.height(BELOW_CONFIRM_DP.dp))
            } else {
                Text("Remove agent", Modifier.height(LAST_LINE_DP.dp))
            }
        }
    }

    private companion object {
        const val VIEWPORT = "test.viewport"
        const val AGENT = "agent-1"
        const val VIEWPORT_DP = 300
        const val LAST_LINE_DP = 40
    }
}
