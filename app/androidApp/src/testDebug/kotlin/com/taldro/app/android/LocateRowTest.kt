package com.taldro.app.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.taldro.app.ui.components.enterLabel
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.components.LocateRow
import com.taldro.app.ui.components.NUMBER_MAX_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The mixed-location row of redesign spec 3.1: the locate line is CONTENT, the enter target carries a word as
 * well as a chevron, and a leaf composes no enter target at all — so a box and a thing are distinguishable at
 * a glance even before the photographs load.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class LocateRowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theChainAndTheNameAreBothRendered() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item = item(name = "Cordless drill"),
                    locate = LocateLine.Chain("Workshop › Shelf B › Bin 4"),
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = null,
                )
            }
        }
        compose.onNodeWithText("Cordless drill").assertIsDisplayed()
        compose.onNodeWithText("Workshop › Shelf B › Bin 4").assertIsDisplayed()
    }

    /** "Or 'Top level'" — words, never a blank line the reader cannot tell from a bug (4.3). */
    @Test
    fun aTopLevelRowSaysSoInWords() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item = item(),
                    locate = LocateLine.TopLevel,
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = null,
                )
            }
        }
        compose.onNodeWithText("Top level").assertIsDisplayed()
    }

    @Test
    fun aLeafComposesNoEnterTargetAndABoxComposesOneThatIsWordedAndReachable() {
        var entered = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item = item(childCount = 7),
                    locate = LocateLine.TopLevel,
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = { entered++ },
                )
            }
        }
        // A plain chevron since design review r2: no visible "Open" taking the name's width, and the screen
        // reader's word says what it opens. MUTATION: put `Text("Open")` back beside the chevron -> the first
        // assertion fails.
        compose.onNodeWithText("Open").assertDoesNotExist()
        compose.onNodeWithContentDescription(enterLabel(item(childCount = 7).name)).assertIsDisplayed()
        compose.onNodeWithText("7 inside").assertIsDisplayed()
        compose
            .onNodeWithTag("locate.test.enter")
            .assertHeightIsAtLeast(SECONDARY_TARGET_DP.dp)
            .performClick()
        compose.waitForIdle()
        assertEquals(1, entered)
    }

    @Test
    fun theRowBodyIsTheEightyEightDpTargetOfTheSpec() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item = item(),
                    locate = LocateLine.Unknown,
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = null,
                )
            }
        }
        compose.onNodeWithTag("locate.test.row").assertHeightIsAtLeast(88.dp)
    }

    /** A pixel or two of rounding, and nothing more: the cap is 120 dp and the failure it guards is 460. */
    private val roundingPx = 2f

    private fun item(
        name: String = "Thing",
        childCount: Long = 0,
        number: String? = null,
    ) = ItemDto(
        childCount = childCount,
        createdAt = Instant.fromEpochSeconds(0),
        description = "",
        id = "itm-1",
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = Instant.fromEpochSeconds(0),
        number = number,
    )

    /**
     * The number is CONTENT on this row too — no test covered it at all — and it must not eat the meta line.
     *
     * An unbounded `ItemNumberLine` takes the whole line, so a 64-character custom number — the API's maximum,
     * and "the label someone already printed" is exactly the case that runs long — left nothing for
     * "7 inside · 3× · #wrench", which disappeared from every row of a numbered inventory.
     *
     * MUTATION: drop the number's `widthIn(max = NUMBER_MAX_DP.dp)` and the meta text stops being displayed.
     * The CAP is the fix; `Modifier.weight(1f)` on the meta line is the ruling's belt to its braces and is
     * NOT proven here — dropping it alone was measured on the device and changed nothing, because `Row`
     * already offers a later unweighted child only the space its siblings left.
     */
    @Test
    fun aVeryLongNumberIsShownWithoutStarvingTheMetaLine() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item =
                        item(
                            name = "Cordless drill",
                            childCount = 7,
                            number = "x".repeat(64),
                        ),
                    locate = LocateLine.TopLevel,
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = null,
                )
            }
        }
        // The number is BOUNDED, which is the whole fix and the only part of it a test can see: the meta line
        // surviving is not evidence, because `Row` offers a later child only what its siblings left either
        // way. What a missing cap changes is the number node's own width.
        val drawn =
            compose
                .onNodeWithContentDescription("Number " + "x".repeat(64), useUnmergedTree = true)
                .fetchSemanticsNode()
        val cap = with(compose.density) { NUMBER_MAX_DP.dp.toPx() }
        assertTrue(
            "the number took ${drawn.size.width}px of the row, past its ${cap}px cap",
            drawn.size.width <= cap + roundingPx,
        )
        compose.onNodeWithText("7 inside").assertIsDisplayed()
        assertTrue("the meta line was measured to nothing", metaWidth() > 0)
    }

    /** The meta line's own width, from the unmerged tree: the row's body is a merging `TextButton`. */
    private fun metaWidth(): Int =
        compose
            .onNodeWithText("7 inside", useUnmergedTree = true)
            .fetchSemanticsNode()
            .size
            .width

    /** The ordinary case: a counter number reads as `№ 000-042` beside the count. */
    @Test
    fun aCounterNumberIsRenderedOnTheRow() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateRow(
                    item = item(name = "Cordless drill", childCount = 7, number = "000-042"),
                    locate = LocateLine.TopLevel,
                    rowTag = "locate.test.row",
                    enterTag = "locate.test.enter",
                    onOpen = {},
                    onEnter = null,
                )
            }
        }
        compose.onNodeWithText("№ 000-042").assertIsDisplayed()
        compose.onNodeWithText("7 inside").assertIsDisplayed()
    }
}
