package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateProbe
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.ItemAddedLine
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AddedLine
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.DuplicateAnswerFor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The draft's duplicate rows and the item's added line on a device (#378): the words, **Add**, ✕, **Undo**. */
@RunWith(RobolectricTestRunner::class)
class DraftDuplicateRowTest {
    @get:Rule
    val compose = createComposeRule()

    @OptIn(ExperimentalTime::class)
    private fun match(addOffer: Boolean) =
        DuplicateMatch(
            childCount = 0,
            createdAt = Instant.parse("2026-10-01T12:00:00Z"),
            description = "",
            id = "i1",
            inventoryId = "inv",
            name = "Bohrmaschine",
            properties = emptyMap(),
            quantity = 1,
            tags = emptyList(),
            updatedAt = Instant.parse("2026-10-01T12:00:00Z"),
            addOffer = addOffer,
            path = listOf(PathEntry("p1", "Garage"), PathEntry("p2", "Regal A")),
            signal = DuplicateSignal.NAME,
        )

    private fun state(
        addOffer: Boolean,
        dismissed: Set<String> = emptySet(),
    ) = DraftUiState(
        parentId = null,
        stage = DraftStage.Editing,
        photo = ByteArray(8),
        name = "Bohrmaschine",
        duplicates =
            DuplicateAnswerFor(
                DuplicateProbe(name = "Bohrmaschine", description = "", properties = emptyMap(), tags = emptyList()),
                listOf(match(addOffer)),
            ),
        dismissed = dismissed,
    )

    @Test
    fun the_row_shows_the_lead_and_where() {
        compose.setContent { TaldroTheme { DraftForm(state(addOffer = true), DraftFormActions()) } }
        compose.onNodeWithTag(Tags.DUP_LEAD).assertTextEquals("You may already have this:")
        compose.onNodeWithTag(Tags.DUP_WHERE).assertTextEquals("Bohrmaschine, in Garage › Regal A")
        compose.onNodeWithTag(Tags.DUP_ADD, useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Not the same").assertExists()
    }

    @Test
    fun no_add_without_the_offer() {
        compose.setContent { TaldroTheme { DraftForm(state(addOffer = false), DraftFormActions()) } }
        compose.onNodeWithTag(Tags.DUP_ROW).assertExists()
        compose.onNodeWithTag(Tags.DUP_ADD).assertDoesNotExist()
    }

    @Test
    fun the_cross_removes_the_row() {
        var current by mutableStateOf(state(addOffer = true))
        var dismissedId: String? = null
        compose.setContent {
            TaldroTheme {
                DraftForm(
                    current,
                    DraftFormActions(
                        dismissDuplicate = { id ->
                            dismissedId = id
                            current = state(addOffer = true, dismissed = setOf(id))
                        },
                    ),
                )
            }
        }
        compose.onNodeWithTag(Tags.DUP_DISMISS).performClick()
        compose.waitForIdle()
        assertEquals("i1", dismissedId)
        compose.onNodeWithTag(Tags.DUP_ROW).assertDoesNotExist()
    }

    @Test
    fun the_added_line_offers_undo_until_it_is_used() {
        var line by mutableStateOf(AddedLine(1))
        var undone = 0
        compose.setContent {
            TaldroTheme { ItemAddedLine(line = line, name = "Bohrmaschine", onUndo = { undone++ }) }
        }
        compose.onNodeWithTag(Tags.ITEM_ADDED).assertTextEquals("Added to Bohrmaschine")
        compose.onNodeWithTag(Tags.ITEM_ADDED_UNDO).performClick()
        assertEquals(1, undone)
        line = AddedLine(1, AddedLine.Phase.UNDOING)
        compose.onNodeWithTag(Tags.ITEM_ADDED_UNDO).assertIsNotEnabled()
        line = AddedLine(1, AddedLine.Phase.UNDONE)
        compose.onNodeWithTag(Tags.ITEM_ADDED).assertTextEquals("Bohrmaschine is back as it was")
        compose.onNodeWithTag(Tags.ITEM_ADDED_UNDO).assertDoesNotExist()
    }
}
