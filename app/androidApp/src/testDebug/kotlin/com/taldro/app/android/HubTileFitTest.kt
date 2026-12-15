package com.taldro.app.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.PURGE_LABEL
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HubUiState
import com.taldro.app.vm.TrashUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * The step 3 review note, pinned: the placeholder hub tile was a fixed `.height(TILE_DP.dp)` wrapped around a
 * two-line body, so at any text size above the default the sentence was measured into a box that could not hold
 * it and simply vanished. 72 dp is the tile's FLOOR (spec 3.5 and the 48 dp target rule), never its ceiling.
 *
 * Two font scales, because the two failure modes are different. At 100 % a tile that sized purely to content
 * would come out under 72 dp and break the touch target; at 200 % — the largest step Android's display settings
 * offer, and the one accessibility testing actually uses — a tile that is exactly 72 dp eats its own sentence.
 * The screen has to satisfy both, so both are asserted.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class HubTileFitTest {
    @get:Rule
    val compose = createComposeRule()

    /** The first tile: the longest sentence on the screen, and the one guaranteed to be on screen at 200 %. */
    private val sentence = "Every item, at every level, or one box at a time."

    private class Metrics(
        var bodyLine: Float = 0f,
        var tileFloor: Float = 0f,
    )

    @Composable
    private fun measure(into: Metrics) {
        val type = MaterialTheme.typography
        with(LocalDensity.current) {
            into.bodyLine = type.bodyMedium.lineHeight.toPx()
            into.tileFloor = TILE_DP.dp.toPx()
        }
    }

    private fun show(
        fontScale: Float,
        metrics: Metrics,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = fontScale),
            ) {
                TaldroTheme(darkTheme = false) {
                    measure(metrics)
                    HubScreen(
                        state =
                            HubUiState(
                                inventoryName = "Home",
                                role = Role.OWNER,
                                itemCount = 247,
                                updatedAt = Clock.System.now() - 2.days,
                                trashCount = 12,
                                memberCount = 3,
                                inviteCount = 1,
                                inventoryCount = 3,
                            ),
                        onBack = {},
                        onEverything = {},
                        onTrash = {},
                        onPeople = {},
                        onInvites = {},
                        onSettings = {},
                        onSwitch = {},
                        onAccount = {},
                    )
                }
            }
        }
    }

    /** The tile row itself. `clickable` merges the two texts into it, so the children need the unmerged tree. */
    private fun tile() = compose.onNodeWithTag(Tags.HUB_EVERYTHING).fetchSemanticsNode()

    private fun sentenceNode() = compose.onNodeWithText(sentence, useUnmergedTree = true).fetchSemanticsNode()

    @Test
    fun a_tile_holds_its_floor_and_its_sentence_at_the_default_font() {
        val m = Metrics()
        show(fontScale = 1f, metrics = m)
        compose.onNodeWithTag(Tags.HUB_EVERYTHING).assertIsDisplayed()
        compose.onNodeWithText(sentence).assertIsDisplayed()

        val height = tile().size.height.toFloat()
        assertTrue("a tile is never shorter than its 72 dp floor, got $height px", height >= m.tileFloor - ROUNDING_PX)

        val tileBottom = tile().positionInRoot.y + tile().size.height
        val sentenceBottom = sentenceNode().positionInRoot.y + sentenceNode().size.height
        assertTrue("the sentence is drawn inside the tile", sentenceBottom <= tileBottom + ROUNDING_PX)
    }

    /**
     * MUTATION that fails this test: change `heightIn(min = TILE_DP.dp)` back to `height(TILE_DP.dp)` in
     * `HubTile`. The tile measures exactly 72 dp at every font scale, so the first assertion fails on the nose;
     * the second fails with it, because the 72 dp box minus its padding leaves the title alone taller than the
     * space the Column has to give, and the sentence is measured to nothing. That is the step 3 defect exactly.
     */
    @Test
    fun a_tile_grows_past_its_floor_rather_than_eating_its_sentence_at_two_hundred_percent() {
        val m = Metrics()
        show(fontScale = 2f, metrics = m)

        val height = tile().size.height.toFloat()
        assertTrue(
            "at 200 % a two-line tile needs more than 72 dp (${m.tileFloor} px); it measured $height px",
            height > m.tileFloor + ROUNDING_PX,
        )

        // The sentence wraps at this size, and every line of it is still there: a clipped tile leaves it one
        // line or none. `bodyLine` is already scaled, because it is read under the 200 % density.
        val sentenceHeight = sentenceNode().size.height.toFloat()
        assertTrue(
            "the sentence kept all of its lines, got $sentenceHeight px for a ${m.bodyLine} px line",
            sentenceHeight >= 2 * m.bodyLine - ROUNDING_PX,
        )

        val tileBottom = tile().positionInRoot.y + tile().size.height
        val sentenceBottom = sentenceNode().positionInRoot.y + sentenceHeight
        assertTrue("the sentence is drawn inside the tile", sentenceBottom <= tileBottom + ROUNDING_PX)
    }

    /**
     * The same rule on Trash. The 34 dp row hold is where it bites: "Delete forever" at 200 % needs more height
     * than `COMPACT_TARGET_DP` gives it, so a fixed height clips the only label the control has. The 56 dp bar
     * is asserted as a FLOOR rather than as growth — "Empty the trash" still fits inside 56 dp at 200 %, and a
     * test that claimed otherwise would be asserting a number rather than the rule.
     *
     * MUTATION that fails this test: change `heightIn(min = COMPACT_TARGET_DP.dp)` back to
     * `height(COMPACT_TARGET_DP.dp)` on the row hold in `TrashActions` — it stays 34 dp at every text size and
     * the label is measured into a box that cannot hold it. Dropping `heightIn(min = PRIMARY_TARGET_DP.dp)` from
     * the bar entirely fails the floor assertion with it.
     */
    @Test
    fun a_trash_row_hold_grows_with_its_label_at_two_hundred_percent() {
        val m = Metrics()
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 2f),
            ) {
                TaldroTheme(darkTheme = false) {
                    measure(m)
                    TrashScreen(
                        state = oneTrashedRow(),
                        onBack = {},
                        onRestore = {},
                        onPurge = {},
                        onEmpty = {},
                    )
                }
            }
        }

        // The row hold: its label needs more than 34 dp at 200 %, so the control has to have grown.
        val purge = compose.onNodeWithTag(Tags.browsePurge("itm-1")).fetchSemanticsNode()
        val compact = with(compose.density) { COMPACT_TARGET_DP.dp.toPx() }
        assertTrue(
            "at 200 % a 34 dp row hold ($compact px) must grow for its label; it measured ${purge.size.height} px",
            purge.size.height > compact + ROUNDING_PX,
        )
        // Its whole label is inside it, which is the thing the height was clipping.
        val label = compose.onNodeWithText(PURGE_LABEL, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "the label is drawn inside the hold",
            label.positionInRoot.y + label.size.height <= purge.positionInRoot.y + purge.size.height + ROUNDING_PX,
        )
        // The 56 dp bar keeps its floor. It still fits at 200 %, so the floor is what there is to assert.
        val bar = compose.onNodeWithTag(Tags.BROWSE_EMPTY_TRASH).fetchSemanticsNode()
        val floor = with(compose.density) { PRIMARY_TARGET_DP.dp.toPx() }
        assertTrue(
            "the bar never drops below its 56 dp target ($floor px); it measured ${bar.size.height} px",
            bar.size.height >= floor - ROUNDING_PX,
        )
    }

    /** One trashed row, so the 34 dp hold beside its name has something to sit next to. */
    @OptIn(ExperimentalTime::class)
    private fun oneTrashedRow(): TrashUiState {
        val now = Clock.System.now()
        val item =
            ItemDto(
                childCount = 0L,
                createdAt = now,
                description = "",
                id = "itm-1",
                inventoryId = "inv-1",
                name = "e2e box A",
                properties = emptyMap(),
                quantity = 1,
                tags = emptyList(),
                updatedAt = now,
                deletedAt = now,
            )
        return TrashUiState(entries = listOf(TrashEntry(contains = 4L, item = item)), canEdit = true, loaded = true)
    }

    private companion object {
        /** `HubScreen.TILE_DP`, which is private to that file; the number is the spec's, not the file's. */
        const val TILE_DP = 72
        const val ROUNDING_PX = 4f
    }
}
