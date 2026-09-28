package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.screens.BrowsePickBar
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.PickMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec "Printing": the label pick's own primary. It counts what is on the sheet rather than naming a target —
 * the other two pickers choose one place, this one collects things — and it keeps `ThumbBar`'s rule that the
 * primary is the bar's LAST child, so it sits under the thumb.
 */
@RunWith(RobolectricTestRunner::class)
class BrowseLabelPickTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLabelPickBarCountsWhatIsOnTheSheetAndKeepsItsPrimaryLast() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.fillMaxWidth().height(BAR_HOST_H.dp)) {
                    ThumbBar {
                        BrowsePickBar(
                            state =
                                BrowseUiState(
                                    pickMode = PickMode.Labels,
                                    labelPicks = listOf("itm-1", "itm-2"),
                                ),
                            onPickHere = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Print labels (2)").assertIsDisplayed()
        compose.onNodeWithTag(Tags.BROWSE_PICK_LABELS).assertIsDisplayed()
        compose.onNodeWithTag(Tags.BROWSE_PICK_HERE).assertDoesNotExist()

        val cancel = compose.onNodeWithTag(Tags.BROWSE_PICK_CANCEL).getUnclippedBoundsInRoot()
        val print = compose.onNodeWithTag(Tags.BROWSE_PICK_LABELS).getUnclippedBoundsInRoot()
        assertTrue(
            "the primary is the bar's last child, so it is the one under the thumb",
            print.top > cancel.top,
        )
    }

    private companion object {
        const val BAR_HOST_H = 400
    }
}
