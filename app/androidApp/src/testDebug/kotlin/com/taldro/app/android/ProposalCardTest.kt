@file:OptIn(ExperimentalTime::class)

package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.ChangeView
import com.taldro.app.api.generated.models.LeftItem
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.OpView
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Pick
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.api.generated.models.UndoLeft
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ProposalCard
import com.taldro.app.ui.components.ProposalCardActions
import com.taldro.app.ui.components.ProposalDanger
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.ProposalCardState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Fixed proposals the card tests and the accessibility audit share: the web's `test/fixtures.ts` names. */
object ProposalCardFixtures {
    val now: Instant = Instant.parse("2026-10-03T10:00:00Z")
    val drill = AskItem("i-1", "Cordless drill", listOf(PathEntry("p-1", "Garage"), PathEntry("p-2", "Shelf A")))
    val drill2 = AskItem("i-2", "Cordless drill", listOf(PathEntry("p-3", "Basement")))
    val attic = AskItem("i-3", "Attic", emptyList())
    val router = AskItem("i-4", "Old router", listOf(PathEntry("p-4", "Office")))

    fun op(
        index: Int = 0,
        op: OpKind = OpKind.MOVE,
        items: List<AskItem> = listOf(drill),
        choices: List<AskItem> = emptyList(),
        to: AskItem? = attic,
    ): OpView =
        OpView(
            choices = choices,
            contents = emptyList(),
            contentsCount = 0,
            index = index,
            items = items,
            op = op,
            toChoices = emptyList(),
            toTop = false,
            `value` = "",
            to = to,
        )

    fun view(
        ops: List<OpView> = listOf(op()),
        state: ProposalState = ProposalState.PROPOSED,
        change: ChangeView? = null,
    ): ProposalView = ProposalView(Instant.parse("2026-10-03T10:30:00Z"), "pr-1", ops, state, change)

    fun change(
        undoneAt: Instant? = null,
        left: List<LeftItem> = emptyList(),
        undoUntil: Instant = Instant.parse("2026-10-04T10:00:00Z"),
    ): ChangeView = ChangeView("ch-1", 1, left, undoUntil, undoneAt)

    val choice: ProposalView = view(listOf(op(items = emptyList(), choices = listOf(drill, drill2))))
    val twoOps: ProposalView = view(listOf(op(), op(index = 1, op = OpKind.TRASH, items = listOf(router), to = null)))
}

/**
 * The proposal card as a person and a screen reader meet it (#460): every state's words, Do it waiting for a
 * pick, and the danger colour on a trash. Stateless: fixed views, no view model, no server.
 */
@RunWith(RobolectricTestRunner::class)
class ProposalCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val f = ProposalCardFixtures

    private fun show(
        view: ProposalView,
        card: ProposalCardState = ProposalCardState(),
        actions: ProposalCardActions = actions(),
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) { ProposalCard(view = view, card = card, now = f.now, actions = actions) }
        }
    }

    private fun actions(
        onPick: (Int, String?, String?) -> Unit = { _, _, _ -> },
        onDoIt: () -> Unit = {},
    ) = ProposalCardActions(
        onPick = onPick,
        onToggle = {},
        onDoIt = onDoIt,
        onCancel = {},
        onUndo = {},
        onOpenItem = {},
    )

    private fun outcome(text: String) = compose.onNodeWithTag(Tags.ASK_PROPOSAL_OUTCOME).assertTextEquals(text)

    @Test
    fun a_proposal_says_what_it_will_do_and_changes_nothing_yet() {
        show(f.view())
        compose.onNodeWithText("AI suggestion — nothing has changed yet").assertExists()
        compose.onNodeWithText("Move Cordless drill (Garage › Shelf A) → Attic").assertExists()
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertTextEquals("Do it").assertIsEnabled()
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_CANCEL).assertTextEquals("Cancel")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_UNDO).assertDoesNotExist()
        // The outcome line is always composed, and it is the card's one polite live region.
        compose
            .onNodeWithTag(Tags.ASK_PROPOSAL_OUTCOME)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    /**
     * Do it waits for the drill to be picked; tapping a chip picks it (announced as selected) and enables it.
     * Mutation: drop `ProposalLines.canConfirm` from the button's `enabled` -> the first assertion fails.
     */
    @Test
    fun do_it_is_disabled_until_a_chip_is_tapped() {
        var picks by mutableStateOf(emptyMap<Int, Pick>())
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ProposalCard(
                    view = f.choice,
                    card = ProposalCardState(picks = picks),
                    now = f.now,
                    actions = actions(onPick = { i, item, _ -> picks = picks + (i to Pick(i, item)) }),
                )
            }
        }
        compose.onNodeWithText("Move which one? → Attic").assertExists()
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.askProposalChoice(0, 1)).assertTextEquals("Cordless drill · Basement").performClick()
        compose.onNodeWithTag(Tags.askProposalChoice(0, 1)).assertIsSelected()
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertIsEnabled()
    }

    /** The web's `color="danger"`: a selected trash turns Do it to the theme's danger colour. */
    @Test
    fun a_trash_line_turns_do_it_to_the_danger_colour() {
        show(f.twoOps)
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assert(SemanticsMatcher.expectValue(ProposalDanger, true))
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertTextEquals("Do 2 changes")
        // Several ops: each is a check box row, so one can be left out.
        compose.onNodeWithTag(Tags.askProposalOp(1)).assertExists()
    }

    @Test
    fun the_trash_unchecked_is_not_danger() {
        show(f.twoOps, ProposalCardState(unchecked = setOf(1)))
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assert(SemanticsMatcher.expectValue(ProposalDanger, false))
    }

    @Test
    fun do_it_is_one_tap() {
        var taps = 0
        show(f.view(), actions = actions(onDoIt = { taps++ }))
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).performClick()
        assertEquals(1, taps)
    }

    @Test
    fun done_offers_undo_until_undo_until() {
        show(f.view(state = ProposalState.CONFIRMED, change = f.change()))
        outcome("Done — 1 change.")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_UNDO).assertTextEquals("Undo")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertDoesNotExist()
        compose.onNodeWithText("AI suggestion — nothing has changed yet").assertDoesNotExist()
    }

    @Test
    fun undo_is_hidden_after_undo_until() {
        show(f.view(state = ProposalState.CONFIRMED, change = f.change(undoUntil = f.now)))
        outcome("Done — 1 change.")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_UNDO).assertDoesNotExist()
    }

    @Test
    fun undoing_says_so() {
        show(
            f.view(state = ProposalState.CONFIRMED, change = f.change()),
            ProposalCardState(busy = true, undoing = true),
        )
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_UNDO).assertTextEquals("Undoing…").assertIsNotEnabled()
    }

    @Test
    fun undone_and_undone_except() {
        show(f.view(state = ProposalState.CONFIRMED, change = f.change(undoneAt = f.now)))
        outcome("Undone.")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_UNDO).assertDoesNotExist()
    }

    @Test
    fun undone_except_names_what_it_left() {
        val left = listOf(LeftItem(f.drill, UndoLeft.PLACE_GONE))
        show(f.view(state = ProposalState.CONFIRMED, change = f.change(undoneAt = f.now, left = left)))
        outcome("Undone, except:")
        compose.onNodeWithText("Cordless drill — its old place is gone").assertExists()
    }

    @Test
    fun cancelled_and_expired() {
        show(f.view(state = ProposalState.CANCELLED))
        outcome("Cancelled")
        compose.onNodeWithTag(Tags.ASK_PROPOSAL_DO_IT).assertDoesNotExist()
    }

    @Test
    fun expired_says_ask_again() {
        show(f.view(state = ProposalState.EXPIRED))
        outcome("Expired — ask again")
    }

    @Test
    fun a_stale_notice_is_the_outcome_line() {
        show(f.view(), ProposalCardState(notice = "Something changed since. Check and tap again."))
        outcome("Something changed since. Check and tap again.")
    }
}
