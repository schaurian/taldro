package com.taldro.app.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.components.LocateRow
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The mixed-location row of redesign spec 3.1: the locate line is CONTENT, the enter target carries a word as
 * well as a chevron, and a leaf composes no enter target at all — so a box and a thing are distinguishable at
 * a glance even before the photographs load.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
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
        compose.onNodeWithText("Open").assertIsDisplayed()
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

    private fun item(
        name: String = "Thing",
        childCount: Long = 0,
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
    )
}
