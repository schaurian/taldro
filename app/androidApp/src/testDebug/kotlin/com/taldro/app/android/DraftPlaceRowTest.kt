package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.PlacePicker
import com.taldro.app.ui.screens.PlacePickerActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PlacePickerState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The **Goes in** row and the picker (#374), under Robolectric: what is drawn, and that Change reaches the view
 * model.
 */
@RunWith(RobolectricTestRunner::class)
class DraftPlaceRowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun suggested() =
        DraftUiState(
            parentId = "box",
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            name = "HDMI cable",
            placeName = "Video cables",
            placePath = listOf(PathEntry("g", "Garage")),
            placeReason = PlaceCopy.likes(7, 8),
        )

    @Test
    fun the_row_names_the_place_its_path_and_why_and_change_opens_the_picker() {
        var changed = 0
        compose.setContent { TaldroTheme { DraftForm(suggested(), DraftFormActions(changePlace = { changed += 1 })) } }
        compose.onNodeWithTag(Tags.DRAFT_PLACE_NAME).performScrollTo().assertTextEquals("Video cables")
        compose.onNodeWithTag(Tags.DRAFT_PLACE_REASON).assertTextEquals("7 of the 8 things most like this are in it")
        compose.onNodeWithTag(Tags.DRAFT_PLACE_CHANGE).performClick()
        assertEquals(1, changed)
    }

    /** Mutation: draw the row whatever `placeFixed` says -> the node exists and `assertDoesNotExist` fails. */
    @Test
    fun a_given_place_draws_no_row() {
        compose.setContent {
            TaldroTheme { DraftForm(suggested().copy(placePinned = true, placeFixed = true), DraftFormActions()) }
        }
        compose.onNodeWithTag(Tags.DRAFT_PLACE).assertDoesNotExist()
    }

    @Test
    fun the_picker_confirms_only_a_pick_and_names_it() {
        var picked: PlacePick? = null
        var state by mutableStateOf(PlacePickerState(loading = false))
        compose.setContent {
            TaldroTheme {
                PlacePicker(
                    state,
                    PlacePickerActions(
                        pick = { p ->
                            picked = p
                            state = state.copy(picked = p)
                        },
                    ),
                )
            }
        }
        compose.onNodeWithTag(Tags.PLACE_PICKER_CONFIRM).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.PLACE_PICKER_TOP).performClick()
        assertEquals(PlacePick(null, PlaceCopy.TOP), picked)
        compose.onNodeWithTag(Tags.PLACE_PICKER_CONFIRM).assertIsEnabled().assertTextEquals("Put it here — Top level")
    }
}
