package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * THE CARD of redesign spec 3.3 — the cell of a Place's 2-up grid. Three claims, one case each, and each case
 * is what fails if the claim is dropped.
 */
@RunWith(AndroidJUnit4::class)
class ItemCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val rowTag = "card.test.body"
    private val enterTag = "card.test.enter"

    private fun heightOf(tag: String): Int =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .size.height

    /**
     * The count IS the control. A nested `clickable` must consume the press, or one tap both descends and
     * opens, and the user lands on the item they were trying to look inside.
     *
     * MUTATION: make the "7 inside" `TextButton` a plain `Text` and `opens` becomes 1 — the parent card body
     * takes the tap.
     */
    @Test
    fun theCountControlDescendsAndDoesNotOpenTheItem() {
        var opens = 0
        var enters = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(CARD_W.dp)) {
                    ItemCard(
                        item = item(name = "Bin 4", childCount = 7),
                        rowTag = rowTag,
                        enterTag = enterTag,
                        onOpen = { opens++ },
                        onEnter = { enters++ },
                    )
                }
            }
        }
        compose.onNodeWithText("7 inside").assertIsDisplayed()
        compose.onNodeWithTag(enterTag).performClick()
        compose.waitForIdle()
        assertEquals("the count control descended", 1, enters)
        assertEquals("and did not open the item", 0, opens)

        compose.onNodeWithTag(rowTag).performClick()
        compose.waitForIdle()
        assertEquals(1, opens)
        assertEquals(1, enters)
    }

    /**
     * "A leaf shows no count control at all, so a box and a thing are distinguishable at a glance even with no
     * photograph" (3.3). With no photo the count is the ONLY difference between the two, so it must be absent
     * for a leaf and present for a box.
     *
     * MUTATION: compose the control unconditionally (`onEnter` ignored) and the node count below is 1, not 0.
     */
    @Test
    fun aLeafComposesNoCountControl() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(CARD_W.dp)) {
                    ItemCard(
                        item = item(name = "Hammer", childCount = 0),
                        rowTag = rowTag,
                        enterTag = enterTag,
                        onOpen = { },
                        onEnter = null,
                    )
                }
            }
        }
        compose.onNodeWithText("Hammer").assertIsDisplayed()
        assertEquals("a leaf must carry no enter node", 0, compose.nodesWithTag(enterTag))
    }

    /**
     * The photo box is RESERVED whether or not there is an image, so nothing jumps when the bytes land and a
     * photoless item is a deliberate empty box rather than a 44 dp hole.
     *
     * MUTATION: drop the `aspectRatio(1f)` box when `image == null` and the card collapses to name-plus-meta,
     * roughly 60 dp, far under this bound.
     */
    @Test
    fun thePhotoBoxIsReservedWithNoImage() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(CARD_W.dp)) {
                    ItemCard(
                        item = item(name = "Hammer", childCount = 0),
                        rowTag = rowTag,
                        enterTag = enterTag,
                        onOpen = { },
                        onEnter = null,
                    )
                }
            }
        }
        // The card is CARD_W wide with 10 dp of padding each side, so the square alone is CARD_W - 20 tall.
        compose.onNodeWithTag(rowTag).assertHeightIsAtLeast((CARD_W - PAD_BOTH).dp)
    }

    /**
     * A leaf at quantity one has neither half of the meta row — no `3×`, no count control — and the row was
     * still composed, reserving 34 dp of nothing under the name. In a 2-up grid that put the tag badges of two
     * cards in the same row at different heights, because only the box had paid for the band.
     *
     * Both cards here are LEAVES, differing only in quantity, so the row itself is the only variable: the one
     * at quantity one must be shorter than the one that actually has a `3×` to show. Against a BOX this would
     * prove nothing — a box's count control is a 40 dp button and the empty row was 34 dp, so the leaf came
     * out shorter either way and the comparison passed with the bug still in.
     *
     * MUTATION: drop the `if (item.quantity == 1 && onEnter == null) return` guard from `MetaRow` and the two
     * cards measure the same height, failing the comparison.
     */
    @Test
    fun aLeafAtQuantityOneReservesNoEmptyMetaRow() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Row {
                    Box(Modifier.width(CARD_W.dp)) {
                        ItemCard(
                            item = item(name = "Hammer", childCount = 0, quantity = 1),
                            rowTag = "card.one",
                            enterTag = "card.one.enter",
                            onOpen = { },
                            onEnter = null,
                        )
                    }
                    Box(Modifier.width(CARD_W.dp)) {
                        ItemCard(
                            item = item(name = "Hammer", childCount = 0, quantity = 3),
                            rowTag = "card.three",
                            enterTag = "card.three.enter",
                            onOpen = { },
                            onEnter = null,
                        )
                    }
                }
            }
        }
        val one = heightOf("card.one")
        val three = heightOf("card.three")
        assertTrue("quantity one measured $one px against quantity three's $three px", one < three)
    }

    private companion object {
        const val CARD_W = 182
        const val PAD_BOTH = 20
    }
}
