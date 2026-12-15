package com.taldro.app.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.placeholderTint
import com.taldro.app.ui.screens.PURGE_LABEL
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.text.TrashCopy
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.LightExtendedColors
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.TrashUiState
import com.taldro.app.vm.TrashViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * Redesign spec 3.6, on a device. Two things are pinned here and nowhere else: a row says in words what a
 * restore would bring back (`TrashEntry.contains`, the API's only recursive count) and when it was removed
 * (`deleted_at` through `formatDate`, which is what used to print a raw `Instant`); and **Delete forever** —
 * `purge_item`, operation 31 of the coverage table — exists on the row and is a hold, never a tap.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class TrashScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val removed = Clock.System.now() - 9.days

    private fun item(
        id: String,
        name: String,
    ) = ItemDto(
        childCount = 0L,
        createdAt = removed,
        description = "",
        id = id,
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = removed,
        deletedAt = removed,
    )

    private fun filled() =
        TrashUiState(
            entries =
                listOf(
                    TrashEntry(contains = 4L, item = item("itm-1", "e2e box A")),
                    TrashEntry(contains = 0L, item = item("itm-2", "e2e item D")),
                ),
            canEdit = true,
            loaded = true,
        )

    @Test
    fun a_row_says_what_went_with_it_and_when_it_was_removed() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(state = filled(), onBack = {}, onRestore = {}, onPurge = {}, onEmpty = {})
            }
        }
        compose.onNodeWithTag(Tags.TRASH_ROOT).assertIsDisplayed()
        compose.onNodeWithText("2 things").assertIsDisplayed()
        compose.onNodeWithText("e2e box A").assertIsDisplayed()
        val date = formatDate(removed)
        compose.onNodeWithText("4 things inside it went with it · removed $date").assertIsDisplayed()
        // `contains == 0` drops the clause rather than printing "0 things inside it went with it".
        compose.onNodeWithText("removed $date").assertIsDisplayed()
        compose.onNodeWithTag(Tags.browseRow("itm-1")).assertIsDisplayed()
    }

    /**
     * MUTATION that fails this test: delete the `HoldToConfirm` block from `TrashActions` (or give the row only
     * a Restore). `browse.purge.<id>` then has no node, and `purge_item` — the one operation the move out of
     * Browse could silently have lost — becomes unreachable from anywhere in the app.
     */
    @Test
    fun every_row_carries_a_restore_and_a_delete_forever_and_the_bar_carries_the_empty() {
        var restored: String? = null
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = filled(),
                    onBack = {},
                    onRestore = { restored = it },
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        listOf("itm-1", "itm-2").forEach { id ->
            assertEquals(1, compose.onAllNodesWithTag(Tags.browseRestore(id)).fetchSemanticsNodes().size)
            assertEquals(1, compose.onAllNodesWithTag(Tags.browsePurge(id)).fetchSemanticsNodes().size)
        }
        compose.onNodeWithTag(Tags.BROWSE_EMPTY_TRASH).assertIsDisplayed()
        // One per row, not one on the screen: `onNodeWithText` asserts a single match and the fixture has two
        // rows, so the label has to be counted rather than fetched.
        assertEquals(
            "every row says what the hold does",
            2,
            compose.onAllNodesWithText(PURGE_LABEL, useUnmergedTree = true).fetchSemanticsNodes().size,
        )

        compose.onNodeWithTag(Tags.browseRestore("itm-1")).performClick()
        compose.waitForIdle()
        assertEquals("itm-1", restored)
    }

    /**
     * MUTATION that fails this test: drop `loaded` from `TrashUiState.isEmpty` (make it `entries.isEmpty()`), or
     * drop the `if (!state.loaded)` early return from `countLine`. Either way the screen tells the user the trash
     * is empty — a panel, or "0 things" — for the whole time the first listing is in flight.
     */
    @Test
    fun the_empty_panel_waits_for_a_listing_and_then_says_so() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = TrashUiState(canEdit = true, loading = true, loaded = false),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        assertEquals(
            "nothing is claimed about the trash before the first listing answers",
            0,
            compose.onAllNodesWithTag(Tags.TRASH_EMPTY).fetchSemanticsNodes().size,
        )
        compose.onNodeWithText("0 things").assertDoesNotExist()
        compose.onNodeWithText("Looking in the trash…").assertIsDisplayed()
    }

    /** An answered empty listing says "0 things" over the panel, and nothing about a cap. */
    @Test
    fun an_answered_empty_listing_composes_the_panel() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = TrashUiState(canEdit = true, loaded = true),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.TRASH_EMPTY).assertIsDisplayed()
        compose.onNodeWithText("The trash is empty").assertIsDisplayed()
        compose.onNodeWithText("0 things").assertIsDisplayed()
        compose.onNodeWithText("lists at most", substring = true).assertDoesNotExist()
    }

    /**
     * The other half of `TrashViewModelTest`'s three refusal cases: the view model re-applies a refused write
     * after its refetch, and this is the screen actually DRAWING it. `trash.error` and `trash.errorCode` were
     * asserted nowhere at all, on either side, which is how a dropped `withError` passed six view-model tests.
     *
     * MUTATION that fails this test: delete the `TrashError(state)` call from `TrashScreen`. The rows are all
     * still correct — the refetch saw to that — and the reason the user's write did nothing is simply not on
     * the screen.
     */
    @Test
    fun a_refused_write_draws_its_reason_over_the_rows_it_kept() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state =
                        filled().copy(
                            error = TaldroError.Server(status = 500, message = "boom", requestId = "req-7"),
                            errorMessage = "Something went wrong",
                        ),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.TRASH_ERROR).assertIsDisplayed()
        compose.onNodeWithText("Something went wrong").assertIsDisplayed()
        compose.onNodeWithTag(Tags.TRASH_ERROR_CODE).assertIsDisplayed()
        compose.onNodeWithText("internal").assertIsDisplayed()
        // The rows the refetch kept are still there underneath: a banner is not an empty state.
        compose.onNodeWithText("e2e box A").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag(Tags.TRASH_EMPTY).fetchSemanticsNodes().size)
    }

    /**
     * MUTATION that fails this test: drop `if (state.canEdit)` from the row (or the `if (!state.canEdit) return`
     * from the bar). A viewer is then offered three writes the API answers 403 to.
     */
    @Test
    fun a_viewer_is_offered_no_write_at_all() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = filled().copy(canEdit = false),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        compose.onNodeWithText("e2e box A").assertIsDisplayed()
        listOf("itm-1", "itm-2").forEach { id ->
            assertEquals(0, compose.onAllNodesWithTag(Tags.browseRestore(id)).fetchSemanticsNodes().size)
            assertEquals(0, compose.onAllNodesWithTag(Tags.browsePurge(id)).fetchSemanticsNodes().size)
        }
        assertEquals(0, compose.onAllNodesWithTag(Tags.BROWSE_EMPTY_TRASH).fetchSemanticsNodes().size)
    }

    /**
     * **MUST-RUN mutation MT4** (#169, parity rows T8 and E6). The row that changed says what happened where the
     * press was, and offers nothing more to press: its **Restore** and its **Delete forever** are gone with the
     * name they belonged to, while every other row is untouched.
     *
     * MUTATION: `val answer = state.answers[entry.item.id]` -> `val answer: String? = null` in `TrashRow`. The
     * row goes back to its name and its two actions, the sentence is nowhere, and the row disappears silently
     * six seconds later -- which is the whole of what this issue is about.
     */
    @Test
    fun the_row_that_changed_says_so_in_place_and_offers_nothing_to_press() {
        val line = TrashCopy.restored("e2e box A", null)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = filled().copy(answers = mapOf("itm-1" to line)),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.trashAnswer("itm-1")).assertIsDisplayed().assertTextEquals(line)
        // The answer is announced where the press was: the app has no toast region, and this is what the web's
        // `role="status"` one does for the same sentence.
        compose
            .onNodeWithTag(Tags.trashAnswer("itm-1"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals(0, compose.onAllNodesWithTag(Tags.browseRestore("itm-1")).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithTag(Tags.browsePurge("itm-1")).fetchSemanticsNodes().size)
        compose.onNodeWithText("e2e box A").assertDoesNotExist()
        // The row that did not change is exactly as it was.
        compose.onNodeWithText("e2e item D").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithTag(Tags.browseRestore("itm-2")).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithTag(Tags.trashAnswer("itm-2")).fetchSemanticsNodes().size)
    }

    /**
     * **Empty the trash** takes the whole list away, so its answer is the panel that replaces it.
     * MUTATION: drop the `if (state.emptied)` from the title -> the panel reads "The trash is empty", which is
     * what it would say if nothing had ever been in there.
     */
    @Test
    fun the_empty_panel_says_what_emptied_it_when_this_screen_did() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(
                    state = TrashUiState(canEdit = true, loaded = true, emptied = true),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.TRASH_EMPTY).assertIsDisplayed()
        compose.onNodeWithText(TrashCopy.EMPTIED).assertIsDisplayed()
        compose.onNodeWithText(TrashCopy.EMPTY_TITLE).assertDoesNotExist()
        compose.onNodeWithText(TrashCopy.EMPTY_BODY).assertIsDisplayed()
    }

    /**
     * theme.md section 7: a row is a card, `--card` with a 1 dp `--border` edge, so the photo box inside it
     * (the kraft placeholder since review r1) stays visible. MUTATION (T1): put `extended.trashedContainer` back
     * as the row's colour -> the fill no longer matches. MUTATION (T2): drop the row's `border`. MUTATION (T3):
     * give the box the old `surfaceVariant` grey -> "photo box" fails.
     */
    @Test
    fun a_row_is_a_card_with_an_edge_and_its_photo_box_stands_out() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(state = filled(), onBack = {}, onRestore = {}, onPurge = {}, onEmpty = {})
            }
        }
        val pixels = compose.onNodeWithTag(Tags.browseRow("itm-1")).captureByPixelCopy().toPixelMap()
        val mid = pixels.height / 2
        // At 420 dpi: the 1 dp edge is about 2.6 px, the row's 8 dp padding about 21 px, then the 56 dp box.
        assertEquals("edge", LightExtendedColors.border, pixels[pixels.width / 2, 0])
        assertEquals("fill", LightColors.surfaceContainerLow, pixels[EDGE_TO_PADDING_PX, mid])
        // A trashed row has no photograph, so its box is the kraft placeholder (review r1, P1 #4) -- still a
        // fill of its own against the card's, which is what "stands out" asks of it.
        val kraft = Color(placeholderTint(LightColors.tertiaryContainer, LightColors.surfaceContainerLow).toArgb())
        assertEquals("photo box", kraft, pixels[INSIDE_PHOTO_BOX_PX, mid])
        assertNotEquals("the box is not the card", LightColors.surfaceContainerLow, kraft)
    }

    private companion object {
        const val EDGE_TO_PADDING_PX = 10
        const val INSIDE_PHOTO_BOX_PX = 40
    }

    /**
     * Design review r2: the count is "N things" and the developer wording "the server lists at most 1000" is
     * gone; a listing AT the cap says "1000+ things", because that is when what is shown is not all there is.
     *
     * MUTATION: drop the `n >= TrashViewModel.TRASH_CAP` branch of `countLine` -> it reads "1000 things".
     */
    @Test
    fun the_count_line_is_plain_and_says_plus_at_the_cap() {
        val full =
            TrashUiState(
                entries =
                    (1..TrashViewModel.TRASH_CAP).map {
                        TrashEntry(
                            contains = 0L,
                            item = item("itm-$it", "thing $it"),
                        )
                    },
                canEdit = true,
                loaded = true,
            )
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(state = full, onBack = {}, onRestore = {}, onPurge = {}, onEmpty = {})
            }
        }
        compose.onNodeWithTag(Tags.TRASH_COUNT).assertTextEquals("${TrashViewModel.TRASH_CAP}+ things")
    }

    /**
     * Design review r2: the actions sit UNDER the name, so a long name gets the row's whole width instead of
     * being cut beside two buttons, and **Restore** is the outlined button with the purge a red word beside it.
     *
     * MUTATION: move `TrashActions(...)` back out of the name's column, beside it in the row -> Restore's top is
     * no longer below the name's bottom.
     */
    @Test
    fun the_actions_sit_under_the_name_which_keeps_the_rows_width() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                TrashScreen(state = filled(), onBack = {}, onRestore = {}, onPurge = {}, onEmpty = {})
            }
        }
        val name = compose.onNodeWithTag(Tags.trashName("itm-1")).fetchSemanticsNode().boundsInRoot
        val restore = compose.onNodeWithTag(Tags.browseRestore("itm-1")).fetchSemanticsNode().boundsInRoot
        val purge = compose.onNodeWithTag(Tags.browsePurge("itm-1")).fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag(Tags.browseRow("itm-1")).fetchSemanticsNode().boundsInRoot
        assertTrue("Restore sits under the name", restore.top >= name.bottom)
        assertTrue("the purge shares Restore's line", abs(purge.center.y - restore.center.y) < 4f)
        assertTrue("the purge sits after Restore", purge.left >= restore.right)
        compose.onNodeWithTag(Tags.trashName("itm-1")).assertIsDisplayed()
        assertTrue("both actions fit inside the card", purge.right <= row.right)
    }
}
