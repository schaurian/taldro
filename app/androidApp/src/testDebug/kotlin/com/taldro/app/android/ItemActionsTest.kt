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
import com.taldro.app.ui.screens.ItemFooterRow
import com.taldro.app.ui.screens.ItemOverflowMenu
import com.taldro.app.ui.screens.ItemTrashConfirm
import com.taldro.app.ui.screens.PUT_THINGS_IN
import com.taldro.app.ui.screens.TRASH_ELLIPSIS
import com.taldro.app.ui.screens.trashBody
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The item screen's actions after design review r2, P1-4: ONE footer row (**Edit** and **More**), a menu that
 * holds everything else, and the question **Trash…** asks. The old block of five secondaries plus Edit took
 * about 40 % of a phone, and a box's hold-to-trash sat shorter than the button beside it in dark.
 *
 * Every case MEASURES or TAPS: a node that is only looked up by tag passes at zero size too.
 */
@RunWith(RobolectricTestRunner::class)
class ItemActionsTest {
    @get:Rule
    val compose = createComposeRule()

    private val minTargetPx: Float get() = with(compose.density) { 48.dp.toPx() }

    private fun boundsOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun showFooter(
        onEdit: () -> Unit = {},
        onMore: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                Box(Modifier.width(ROW_W.dp)) {
                    ItemFooterRow(busy = false, menuOpen = false, onEdit = onEdit, onMore = onMore)
                }
            }
        }
    }

    /**
     * One row, one height: **Edit** and **More** share a top and a bottom, and **Edit** takes most of the width.
     *
     * MUTATION: give **More** `height(SECONDARY_DP)` instead of `PRIMARY_DP` in `ItemFooterRow` -> the heights
     * differ by 8 dp and the height assertion fails.
     */
    @Test
    fun theFooterIsOneRowOfButtonsOfOneHeight() {
        showFooter()
        val edit = boundsOf(Tags.ITEM_EDIT)
        val more = boundsOf(Tags.ITEM_MORE)
        assertEquals("one row", edit.top, more.top, SLOP_PX)
        assertEquals("one height", edit.height, more.height, SLOP_PX)
        assertTrue("Edit is the wide one", edit.width > more.width)
        compose.onNodeWithText("Edit").assertIsDisplayed()
        compose.onNodeWithText("More").assertIsDisplayed()
    }

    /** Each footer button reaches its own callback. MUTATION: wire **More** to `onEdit` -> `mores` stays 0. */
    @Test
    fun editAndMoreAreTwoActions() {
        var edits = 0
        var mores = 0
        showFooter(onEdit = { edits++ }, onMore = { mores++ })
        compose.onNodeWithTag(Tags.ITEM_MORE).performClick()
        compose.waitForIdle()
        assertEquals("More took the tap", 1, mores)
        assertEquals("and only More", 0, edits)
        compose.onNodeWithTag(Tags.ITEM_EDIT).performClick()
        compose.waitForIdle()
        assertEquals("Edit took the tap", 1, edits)
    }

    private fun showMenu(
        canTakeOut: Boolean,
        hits: MutableList<String> = mutableListOf(),
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(ROW_W.dp)) {
                    ItemOverflowMenu(
                        canTakeOut = canTakeOut,
                        onMove = { hits += Tags.ITEM_MOVE },
                        onAddInside = { hits += Tags.ITEM_ADD_INSIDE },
                        onStowInto = { hits += Tags.ITEM_STOW_INTO },
                        onPrintLabel = { hits += Tags.ITEM_PRINT_LABEL },
                        onTakeOut = { hits += Tags.ITEM_TAKE_OUT },
                        onTrash = { hits += Tags.ITEM_TRASH },
                    )
                }
            }
        }
    }

    /**
     * The menu holds every action the web's item has, with the web's words, in its order, and each row reaches
     * its own callback (design review r2, P1-4 and P1-5).
     *
     * MUTATION: wire **Take out of box** to `onMove` -> the recorded taps no longer match the rows tapped.
     */
    @Test
    fun theMenuHoldsEveryActionAndEachReachesItsOwnCallback() {
        val hits = mutableListOf<String>()
        showMenu(canTakeOut = true, hits = hits)
        val order =
            listOf(
                Tags.ITEM_MOVE,
                Tags.ITEM_ADD_INSIDE,
                Tags.ITEM_STOW_INTO,
                Tags.ITEM_PRINT_LABEL,
                Tags.ITEM_TAKE_OUT,
                Tags.ITEM_TRASH,
            )
        val tops = order.map { boundsOf(it).top }
        assertEquals("the web's order, top to bottom", tops.sorted(), tops)
        for (tag in order) {
            assertTrue("$tag is a 48 dp target", boundsOf(tag).height >= minTargetPx - SLOP_PX)
            compose.onNodeWithTag(tag).performClick()
        }
        compose.waitForIdle()
        assertEquals(order, hits)
        for (word in listOf("Move…", ADD_INSIDE, PUT_THINGS_IN, "Print label", "Take out of box", TRASH_ELLIPSIS)) {
            compose.onNodeWithText(word).assertIsDisplayed()
        }
    }

    /**
     * At the top level there is no box to take it out of, so the row is not composed, as on the web.
     *
     * MUTATION: drop `if (canTakeOut)` in `ItemOverflowMenu` -> the row exists and the assertion fails.
     */
    @Test
    fun takeOutOfBoxIsOfferedOnlyWhileTheItemIsInOne() {
        showMenu(canTakeOut = false)
        compose.onNodeWithTag(Tags.ITEM_TAKE_OUT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ITEM_MOVE).assertIsDisplayed()
    }

    /**
     * **Trash…** asks first, for a box and a single thing alike, and the answer buttons are one height.
     *
     * MUTATION: wire **Move to trash** to `onCancel` -> `trashed` stays 0.
     */
    @Test
    fun theTrashQuestionSaysWhatGoesWithItAndOnlyConfirmTrashes() {
        var trashed = 0
        var cancelled = 0
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                Box(Modifier.width(ROW_W.dp)) {
                    ItemTrashConfirm(
                        name = "Christmas box",
                        childCount = 4,
                        busy = false,
                        onCancel = { cancelled++ },
                        onConfirm = { trashed++ },
                    )
                }
            }
        }
        compose.onNodeWithText("Move Christmas box to the trash?").assertIsDisplayed()
        compose.onNodeWithText(trashBody(4)).assertIsDisplayed()
        val cancel = boundsOf(Tags.ITEM_TRASH_CANCEL)
        val confirm = boundsOf(Tags.ITEM_TRASH_CONFIRM)
        assertEquals("one height", cancel.height, confirm.height, SLOP_PX)
        compose.onNodeWithTag(Tags.ITEM_TRASH_CONFIRM).performClick()
        compose.waitForIdle()
        assertEquals(1, trashed)
        assertEquals(0, cancelled)
    }

    /** The web's `trashBody`, word for word, so the two platforms ask the same question. */
    @Test
    fun trashBodyMatchesTheWeb() {
        assertEquals("You can restore it from the trash.", trashBody(0))
        assertEquals("1 item filed inside goes with it. You can restore both from the trash.", trashBody(1))
        assertEquals("4 items filed inside go with it. You can restore them from the trash.", trashBody(4))
    }

    private companion object {
        /** A narrow phone: the width the labels have to survive. */
        const val ROW_W = 360

        const val SLOP_PX = 4f
    }
}
