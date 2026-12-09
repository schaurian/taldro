package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ADD_INSIDE
import com.taldro.app.ui.screens.ItemActionRow
import com.taldro.app.ui.screens.ItemEditorActions
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * `Item`'s secondary row (redesign spec 3.4): **Put things in this** beside the trash control.
 *
 * This class exists because of a defect no other gate could see. `HoldToConfirm` — the trash control a BOX
 * gets — lays its content out in a `fillMaxWidth` row, and a `Row` measures UNWEIGHTED children first against
 * the full width. An unweighted trash control therefore took the whole row and left `weight(1f)` **Put things
 * in this** exactly zero pixels wide: invisible, and unreachable by a thumb, on every box in the app. A LEAF
 * was fine, because its trash is an `OutlinedButton` that wraps its content — so the two cases below are the
 * broken one and the one that always worked, and the point is that they now agree.
 *
 * A zero-width node is still in the semantics tree, so `onNodeWithTag(...).assertExists()` passed throughout.
 * Every case here therefore MEASURES, and the widths come off the rendered node.
 */
@RunWith(RobolectricTestRunner::class)
class ItemActionRowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        hasChildren: Boolean,
        onStow: () -> Unit = {},
        onTrash: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(ROW_W.dp)) {
                    ItemActionRow(
                        hasChildren = hasChildren,
                        busy = false,
                        onStowInto = onStow,
                        onTrash = onTrash,
                    )
                }
            }
        }
    }

    private fun widthOf(tag: String): Int =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .size.width

    /**
     * How far the control's word sits from the control's own centre.
     *
     * Height is NOT the signal for "this control has a container": `HoldToConfirm`'s outer Box carries
     * `heightIn(min = 56.dp)` whichever overload is used, so a bare word measures 56 dp too and a height
     * assertion passes on both. What actually differs is the LABEL overload's `Arrangement.Center` inside its
     * outlined `Surface`, against the content overload's start-aligned row with 16 dp of padding — so a
     * container shows up as a centred word, and a bare one sits off to the left.
     *
     * The label lookup is on the UNMERGED tree: `HoldToConfirm` merges its descendants' semantics, so the
     * merged node is the control itself and comparing it with its own centre would be a tautology.
     */
    private fun labelOffsetPx(tag: String): Float {
        val control = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val label =
            compose
                .onNodeWithText("Trash", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
        return abs(control.center.x - label.center.x)
    }

    /**
     * The case that was broken. The stow control must be WIDER than the trash control beside it — it carries
     * the longer label — which no arrangement that has starved it can satisfy.
     *
     * MUTATION: drop `.weight(TRASH_WEIGHT)` from the `HoldToConfirm` in `ItemActionRow` and the stow target
     * measures 0 px, failing the first assertion below.
     */
    @Test
    fun aBoxKeepsRoomForPutThingsInThisBesideTheHoldToConfirmTrash() {
        show(hasChildren = true)
        val stow = widthOf(Tags.ITEM_STOW_INTO)
        val trash = widthOf(Tags.ITEM_TRASH)
        assertTrue("the stow control measured $stow px beside a $trash px trash", stow > trash)
        assertTrue("the trash control measured $trash px", trash > 0)
        // Not "stow + trash <= the row": a semantics node reports Material's expanded TOUCH bounds, which
        // overlap the neighbour and legitimately sum past the row's width. The ratio is the real contract.
        assertTrue("the stow control is meant to be the wider of the two", stow >= trash * MIN_RATIO)
        compose.onNodeWithText("Put things in this").assertIsDisplayed()
        compose.onNodeWithText("Trash").assertIsDisplayed()
    }

    /** A leaf gets a plain button and always laid out correctly; it is here so the two cases cannot drift. */
    @Test
    fun aLeafLaysOutTheSameWayWithAPlainTrashButton() {
        show(hasChildren = false)
        val stow = widthOf(Tags.ITEM_STOW_INTO)
        val trash = widthOf(Tags.ITEM_TRASH)
        assertTrue("the stow control measured $stow px beside a $trash px trash", stow > trash)
        compose.onNodeWithText("Put things in this").assertIsDisplayed()
    }

    /**
     * A box and a leaf must look like the same screen. The `hasChildren` branch used `HoldToConfirm`'s CONTENT
     * overload, which draws no container at all, so a box's **Trash** was a bare word floating beside an
     * outlined **Put things in this** while a leaf's was a proper outlined button — the same control, in the
     * same row, rendered as two different kinds of thing depending on the item's child count.
     *
     * MUTATION: put the content overload back (`HoldToConfirm(onConfirmed = …) { Text("Trash") }`) and the word
     * sits at the row's start instead of its centre, failing [labelOffsetPx] below.
     */
    @Test
    fun aBoxTrashControlIsACentredContainerLikeTheLeafsOutlinedButton() {
        show(hasChildren = true)
        assertTrue("a box's trash label is not centred in its control", labelOffsetPx(Tags.ITEM_TRASH) <= SLOP_PX)
        compose.onNodeWithText("Trash", useUnmergedTree = true).assertIsDisplayed()
    }

    /** The leaf half of the same claim, in its own composition — the rule allows one `setContent` per test. */
    @Test
    fun aLeafTrashControlIsCentredTheSameWay() {
        show(hasChildren = false)
        assertTrue("a leaf's trash label is not centred in its control", labelOffsetPx(Tags.ITEM_TRASH) <= SLOP_PX)
    }

    /** And the stow target still reaches its callback — a control that is visible but inert is no better. */
    @Test
    fun theStowTargetOnABoxIsTappable() {
        var stows = 0
        show(hasChildren = true, onStow = { stows++ })
        compose.onNodeWithTag(Tags.ITEM_STOW_INTO).performClick()
        compose.waitForIdle()
        assertEquals("the stow control took the tap", 1, stows)
    }

    private fun showBlock(
        onEdit: () -> Unit = {},
        onAddInside: () -> Unit = {},
        onStowInto: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(ROW_W.dp)) {
                    ItemEditorActions(
                        hasChildren = false,
                        busy = false,
                        onEdit = onEdit,
                        onMove = {},
                        onAddInside = onAddInside,
                        onPrintLabel = {},
                        onStowInto = onStowInto,
                        onTrash = {},
                    )
                }
            }
        }
    }

    private fun boundsOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /**
     * Review r1, P2 #12: **Edit** is the one primary on every platform, and the primary is the LAST child of the
     * thumb bar -- the reach guarantee `ThumbBar` is built on. Move… was the primary before.
     *
     * MUTATION: put the **Edit** button above the rows (first in `ItemEditorActions`) -> its top is no longer
     * below every secondary and the ordering assertion fails.
     */
    @Test
    fun editIsThePrimaryAndSitsBelowEverySecondary() {
        var edits = 0
        showBlock(onEdit = { edits++ })
        val edit = boundsOf(Tags.ITEM_EDIT)
        val secondaries =
            listOf(Tags.ITEM_MOVE, Tags.ITEM_ADD_INSIDE, Tags.ITEM_PRINT_LABEL, Tags.ITEM_STOW_INTO, Tags.ITEM_TRASH)
        for (tag in secondaries) {
            assertTrue("$tag must sit above Edit", boundsOf(tag).bottom <= edit.top + SLOP_PX)
        }
        compose.onNodeWithTag(Tags.ITEM_EDIT).performClick()
        compose.waitForIdle()
        assertEquals("Edit took the tap", 1, edits)
    }

    /**
     * Move…, Add inside and Print label share ONE row in equal thirds, so the secondaries read as one even set
     * and the capped thumb bar gains no row for the new action.
     *
     * MUTATION: drop `.weight(1f)` from the buttons in `ItemMoveRow` -> the widths differ.
     */
    @Test
    fun moveAddInsideAndPrintLabelShareOneRowInEqualThirds() {
        showBlock()
        val move = boundsOf(Tags.ITEM_MOVE)
        val add = boundsOf(Tags.ITEM_ADD_INSIDE)
        val print = boundsOf(Tags.ITEM_PRINT_LABEL)
        assertEquals("one row", move.top, print.top, SLOP_PX)
        assertEquals("one row", move.top, add.top, SLOP_PX)
        assertEquals("equal thirds", move.width, print.width, SLOP_PX)
        assertEquals("equal thirds", move.width, add.width, SLOP_PX)
        compose.onNodeWithText("Move…").assertIsDisplayed()
        compose.onNodeWithText("Print label").assertIsDisplayed()
    }

    /**
     * Review r1 parity: **Add inside** (a NEW item in this one) and **Put things in this** (move existing things
     * in) are two actions with their own words, both on every platform. Each reaches its own callback.
     *
     * MUTATION: wire **Add inside** to `onStowInto` -> `added` stays 0 and `stowed` is 1.
     */
    @Test
    fun addInsideAndPutThingsInThisAreTwoActions() {
        var added = 0
        var stowed = 0
        showBlock(onAddInside = { added++ }, onStowInto = { stowed++ })
        compose.onNodeWithText(ADD_INSIDE).assertIsDisplayed()
        compose.onNodeWithText("Put things in this").assertIsDisplayed()
        compose.onNodeWithTag(Tags.ITEM_ADD_INSIDE).performClick()
        compose.waitForIdle()
        assertEquals("Add inside took the tap", 1, added)
        assertEquals("and only Add inside", 0, stowed)
    }

    private companion object {
        /** A narrow phone: the width the labels have to survive. */
        const val ROW_W = 360

        /** Weights are 2:1; touch-target expansion pads the smaller one, so the floor is well under two. */
        const val MIN_RATIO = 1.4

        /** A centred word lands within a couple of pixels of the middle; a start-aligned one is tens away. */
        const val SLOP_PX = 4f
    }
}
