package com.taldro.app.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * THE CARD of redesign spec 3.3 — the cell of a Place's 2-up grid. One claim per case, and each case is what
 * fails if the claim is dropped. The last two put the card in the `LazyVerticalGrid` it is the cell of, which
 * is CARDS MODE itself and had no test at all until the step 6 review asked for one.
 */
@RunWith(RobolectricTestRunner::class)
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
     * And it announces itself as a BUTTON. The control used to be a `TextButton`, which carried the role for
     * free; it is a `Text` with a `Modifier.clickable` now, so the card's three content rows could share one
     * left edge (`theCountLabelSharesTheCardsLeftEdgeWithTheName`), and `clickable` supplies onClick semantics
     * and NOTHING else — TalkBack then reads "4 inside" as clickable text rather than as a button, and this is
     * the card's only in-content target.
     *
     * The other two assertions are what the role must not cost: the words stay the node's TEXT, and no
     * `contentDescription` is added beside them, which would have a screen reader say the label twice.
     *
     * MUTATION: drop `role = Role.Button` from the `clickable` in `ItemCard`'s `MetaRow` and the first
     * assertion fails — the node carries no Role at all.
     */
    @Test
    fun theCountControlAnnouncesItselfAsAButton() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(CARD_W.dp)) {
                    ItemCard(
                        item = item(name = "Storage bin", childCount = 4),
                        rowTag = rowTag,
                        enterTag = enterTag,
                        onOpen = { },
                        onEnter = { },
                    )
                }
            }
        }

        compose
            .onNodeWithTag(enterTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onNodeWithTag(enterTag).assertTextEquals("4 inside")
        compose.onNodeWithTag(enterTag).assertContentDescriptionEquals()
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

    /**
     * CARDS MODE, which had no test of its own at all: the card inside the 2-up `LazyVerticalGrid` it is the
     * cell of, with TWO cards alive at once — a box and a leaf on one line. That is the arrangement the whole
     * "a box and a thing tell apart at a glance" rule is about, and it is the one `aLeafComposesNoCountControl`
     * cannot make, because it has only ever had one card on screen.
     *
     * MUTATION: make the count control a plain `Text` that consumes nothing, and the tap on the box's control
     * falls through to the card body — `entered` stays null and `opened` becomes the box, failing the last two
     * assertions. It is the same mutation `theCountControlDescendsAndDoesNotOpenTheItem` names, and that is the
     * honest account: what this case adds is that it holds with TWO cards alive, where a press could cross to
     * the neighbour, not a separate defect of its own.
     *
     * Two other candidate mutations were tried on the AVD and BOTH passed, so neither claim is pinned here and
     * neither is asserted as if it were: dropping `fillMaxWidth()` from the card changes nothing, because
     * `LazyVerticalGrid` hands each cell a FIXED width (min == max); and composing the count control
     * unconditionally changes nothing either, because `MetaRow` returns before it for a leaf at quantity one —
     * that guard is `aLeafAtQuantityOneReservesNoEmptyMetaRow`'s to defend, and it already does.
     */
    @Test
    fun theTwoCardsOfAGridLineTellABoxFromALeafAndDescendIndependently() {
        var entered: String? = null
        var opened: String? = null
        val box = item(name = "Storage bin", childCount = 4, id = BOX_ID)
        val leaf = item(name = "Hammer", childCount = 0, id = LEAF_ID)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(GRID_W.dp)) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(GUTTER.dp),
                        horizontalArrangement = Arrangement.spacedBy(GUTTER.dp),
                        verticalArrangement = Arrangement.spacedBy(GUTTER.dp),
                    ) {
                        items(listOf(box, leaf)) { child ->
                            ItemCard(
                                item = child,
                                rowTag = "grid.${child.id}",
                                enterTag = "grid.${child.id}.enter",
                                onOpen = { opened = child.id },
                                onEnter = if (child.childCount > 0) ({ entered = child.id }) else null,
                            )
                        }
                    }
                }
            }
        }

        val first = compose.onNodeWithTag("grid.$BOX_ID").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("grid.$LEAF_ID").getUnclippedBoundsInRoot()
        assertEquals("the two cards sit on one line", first.top.value, second.top.value, HALF_DP)
        assertTrue("the second is to the right of the first", second.left.value > first.right.value)

        compose.onNodeWithText("4 inside").assertIsDisplayed()
        assertEquals("the leaf beside it composes no count control", 0, compose.nodesWithTag("grid.$LEAF_ID.enter"))

        compose.onNodeWithTag("grid.$BOX_ID.enter").performClick()
        compose.waitForIdle()
        assertEquals("the count control descended into its own item", BOX_ID, entered)
        assertEquals("and opened nothing", null, opened)
    }

    /**
     * A card's three content rows — the name, the meta line and the tag badges — share ONE left edge. The count
     * control used to be a `TextButton`, which put its label about 18 dp in: 8 dp of content padding, then
     * Material's 58 dp minimum button width centring a 38 dp label for the other ~10. The step 6 review read
     * that as literal spaces in the string; the string has one space, and the button is where the gap came
     * from.
     *
     * MUTATION: put the `TextButton` back — `contentPadding = PaddingValues(horizontal = 8.dp)`, the control as
     * it stood at `origin/main` — and the label moves right of the name, past the bound below. (Removing only
     * the 8 dp and keeping the button does NOT move it far enough to fail: the button's minimum width is most
     * of the inset, which is why the control is a plain label now and not a button with its padding tuned.)
     */
    @Test
    fun theCountLabelSharesTheCardsLeftEdgeWithTheName() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(CARD_W.dp)) {
                    ItemCard(
                        item = item(name = "Storage bin", childCount = 4),
                        rowTag = rowTag,
                        enterTag = enterTag,
                        onOpen = { },
                        onEnter = { },
                    )
                }
            }
        }

        // `useUnmergedTree`: the card body carries a `clickable`, which merges its descendants, so the MERGED
        // tree answers "Storage bin" with the whole card — left edge 0, and a comparison that measured the
        // padding of the card instead of the inset of the label. The raw `Text` nodes are what this is about.
        val name = compose.onNodeWithText("Storage bin", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val count = compose.onNodeWithText("4 inside", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(
            "the count label starts at the name's left edge (name=$name count=$count)",
            name.left.value,
            count.left.value,
            EDGE_SLOP,
        )
    }

    /**
     * Review r1, P1 #4: a photoless item was a bare grey square, and a grid of them a grey wall. The empty box
     * now draws one glyph on a kraft tint: the box for a container, a thing for anything else.
     *
     * MUTATION: drop the `else { PhotoPlaceholder(…) }` arm of `PhotoBox` -> neither tag exists.
     * MUTATION: `isContainer()` returns false always -> the box's tag is `photo.empty.item`.
     */
    @Test
    fun aPhotolessCardDrawsABoxForAContainerAndAThingOtherwise() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Row {
                    Box(Modifier.width(CARD_W.dp)) {
                        ItemCard(item(name = "Shelf", childCount = 3, id = BOX_ID), "c.box", "e.box", {}, {})
                    }
                    Box(Modifier.width(CARD_W.dp)) {
                        ItemCard(item(name = "Drill", id = LEAF_ID), "c.leaf", "e.leaf", {}, null)
                    }
                }
            }
        }
        compose.onNodeWithTag(Tags.PHOTO_EMPTY_BOX, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(Tags.PHOTO_EMPTY_ITEM, useUnmergedTree = true).assertExists()
        assertEquals(
            1,
            compose.onAllNodesWithTag(Tags.PHOTO_EMPTY_BOX, useUnmergedTree = true).fetchSemanticsNodes().size,
        )
    }

    private companion object {
        const val CARD_W = 182
        const val PAD_BOTH = 20
        const val GRID_W = 380
        const val GUTTER = 16
        const val BOX_ID = "00000000-0000-7000-8000-00000000000b"
        const val LEAF_ID = "00000000-0000-7000-8000-00000000000c"
        const val HALF_DP = 0.5f

        /**
         * `TextButton` still carries Material's 58 dp minimum width, so a label narrower than that is centred
         * inside it by a pixel or two. 4 dp is under the 8 dp the padding used to add and comfortably over the
         * centring wobble, so the bound separates the two without being tuned to either.
         */
        const val EDGE_SLOP = 4f
    }
}
