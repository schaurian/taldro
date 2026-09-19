package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.screens.HomeList
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HomeRow
import com.taldro.app.vm.HomeUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The section as a person meets it: a heading in words, a mark in words on every row, and an empty word list
 * that is not an empty screen.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class MeaningSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: HomeUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                HomeList(state = state, onOpen = {}, onEnter = {}, onLoadMore = {}, onLookup = {})
            }
        }
    }

    private fun item(
        id: String,
        name: String,
    ) = ItemDto(
        childCount = 0,
        createdAt = AT,
        description = "",
        id = id,
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = AT,
    )

    private fun searchingState(
        words: List<ItemDto>,
        meaning: List<ItemDto>,
    ) = HomeUiState(
        query = "drill",
        hasInventory = true,
        smartSearch = true,
        rows = words.map { HomeRow(it, LocateLine.Chain("Cellar")) },
        meaningRows = meaning.map { HomeRow(it, LocateLine.Chain("Cellar")) },
    )

    /**
     * The mark is a WORD on every row, not a tint. State is never carried by colour alone, and this one is a
     * claim somebody has to be able to read.
     * Mutation: drop the mark and tint the row instead -> both assertions fail.
     */
    @Test
    fun every_row_of_the_section_is_marked_in_words() {
        show(
            searchingState(
                words = listOf(item("i-1", "Drill bits")),
                meaning = listOf(item("i-9", "Cordless drill")),
            ),
        )
        compose.onNodeWithTag(Tags.HOME_MEANING).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_HEADING).assertIsDisplayed()
        compose.onNodeWithTag(Tags.meaningMark("i-9")).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_MARK).assertIsDisplayed()
    }

    /**
     * An empty WORD list with a full meaning list is the most valuable search there is, and it must not be an
     * empty state over a section full of answers.
     * Mutation: restore `if (state.rows.isEmpty())` as the only guard -> `home.empty` is drawn.
     */
    @Test
    fun an_empty_word_list_with_meaning_hits_is_not_an_empty_screen() {
        show(searchingState(words = emptyList(), meaning = listOf(item("i-9", "Cordless drill"))))
        compose.onNodeWithTag(Tags.HOME_EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.meaningMark("i-9")).assertIsDisplayed()
    }

    /**
     * Both empty, on a server that searches by meaning: the empty state says the truth about THIS search,
     * rather than the sentence about names and descriptions that is now false.
     * Mutation: keep the old body unconditionally -> this fails.
     */
    @Test
    fun both_empty_says_nothing_is_close_in_meaning_either() {
        show(searchingState(words = emptyList(), meaning = emptyList()))
        compose.onNodeWithText(AiCopy.NOTHING_BY_MEANING).assertIsDisplayed()
    }

    /** A failed search says one line where the section would be, and the word rows are still there. */
    @Test
    fun a_failed_search_by_meaning_is_one_line_over_the_word_matches() {
        show(
            searchingState(words = listOf(item("i-1", "Drill bits")), meaning = emptyList())
                .copy(meaningFailed = true),
        )
        compose.onNodeWithTag(Tags.HOME_MEANING_FAILED).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MEANING_FAILED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.browseRow("i-1")).assertIsDisplayed()
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-09-18T10:00:00Z")
    }
}
