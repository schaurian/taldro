package com.taldro.app.ai

import com.taldro.app.ai.ProposalFixtures.ATTIC_ID
import com.taldro.app.ai.ProposalFixtures.attic
import com.taldro.app.ai.ProposalFixtures.bag
import com.taldro.app.ai.ProposalFixtures.batteries
import com.taldro.app.ai.ProposalFixtures.box
import com.taldro.app.ai.ProposalFixtures.change
import com.taldro.app.ai.ProposalFixtures.drill
import com.taldro.app.ai.ProposalFixtures.drill2
import com.taldro.app.ai.ProposalFixtures.op
import com.taldro.app.ai.ProposalFixtures.router
import com.taldro.app.ai.ProposalFixtures.tent
import com.taldro.app.ai.ProposalFixtures.things
import com.taldro.app.ai.ProposalFixtures.view
import com.taldro.app.api.generated.models.Blocked
import com.taldro.app.api.generated.models.ConfirmRequest
import com.taldro.app.api.generated.models.LeftItem
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.OpView
import com.taldro.app.api.generated.models.Pick
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.UndoLeft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The web's `proposalLines.test.ts`, case for case: the two clients draw one card. */
class ProposalLinesTest {
    private val none = emptySet<Int>()

    private fun line(op: OpView): String = ProposalLines.linesOf(view(listOf(op))).single().text

    private fun blocked(op: OpView): String? = ProposalLines.linesOf(view(listOf(op))).single().blocked

    @Test
    fun says_every_op_from_the_structured_fields() {
        assertEquals("Move Cordless drill (Garage › Shelf A) → Attic", line(op()))
        assertEquals("Move Cordless drill (Garage › Shelf A) → the top level", line(op(to = null, toTop = true)))
        assertEquals("Move Attic (top level) → Cordless drill", line(op(items = listOf(attic), to = drill)))
        assertEquals(
            "Move the 14 things in Box 3 (Basement) → Attic",
            line(op(op = OpKind.MOVE_CONTENTS, items = listOf(box), contents = things)),
        )
        assertEquals(
            "Move the 1 thing in Box 3 (Basement) → Attic",
            line(op(op = OpKind.MOVE_CONTENTS, items = listOf(box), contents = things.take(1))),
        )
        val quantity = op(items = listOf(batteries), to = null, nowQuantity = 20)
        assertEquals(
            "Set AA batteries (Kitchen › Drawer) to 12 (now 20)",
            line(quantity.copy(op = OpKind.SET_QUANTITY, amount = 12)),
        )
        assertEquals(
            "Take 2 from AA batteries (now 20 → 18)",
            line(quantity.copy(op = OpKind.CHANGE_QUANTITY, amount = -2)),
        )
        assertEquals(
            "Add 4 to AA batteries (now 20 → 24)",
            line(quantity.copy(op = OpKind.CHANGE_QUANTITY, amount = 4)),
        )
        assertEquals(
            "Set AA batteries, Tent (Kitchen › Drawer; Attic) to 3",
            line(op(op = OpKind.SET_QUANTITY, items = listOf(batteries, tent), to = null, amount = 3)),
        )
        assertEquals(
            "Add tag camping to Tent",
            line(op(op = OpKind.ADD_TAG, items = listOf(tent), to = null, value = "camping")),
        )
        assertEquals(
            "Remove tag camping from Tent",
            line(op(op = OpKind.REMOVE_TAG, items = listOf(tent), to = null, value = "camping")),
        )
        assertEquals(
            "Rename Cordless drill → Bosch cordless drill",
            line(op(op = OpKind.RENAME, to = null, value = "Bosch cordless drill")),
        )
        assertEquals("Trash Old router (Office)", line(op(op = OpKind.TRASH, items = listOf(router), to = null)))
        assertEquals(
            "Trash Box 3 (Basement) and the 14 things in it",
            line(op(op = OpKind.TRASH, items = listOf(box), to = null, contentsCount = 14)),
        )
        assertEquals(
            "Trash Box 3 (Basement) and the 1 thing in it",
            line(op(op = OpKind.TRASH, items = listOf(box), to = null, contentsCount = 1)),
        )
    }

    @Test
    fun carries_a_box_move_s_contents_for_the_card_to_list() {
        val l =
            ProposalLines.linesOf(
                view(listOf(op(op = OpKind.MOVE_CONTENTS, items = listOf(box), contents = things))),
            )
        assertEquals(14, l.single().contents.size)
        assertEquals("and 9 more", AiCopy.actionMore(things.size - 5))
    }

    @Test
    fun asks_which_one_for_every_op_with_choices() {
        val c = op(items = emptyList(), choices = listOf(drill, drill2))
        assertEquals("Move which one? → Attic", line(c))
        assertEquals("Move the things in which one? → Attic", line(c.copy(op = OpKind.MOVE_CONTENTS)))
        assertEquals("Set which one to 12?", line(c.copy(op = OpKind.SET_QUANTITY, amount = 12)))
        assertEquals("Take 2 from which one?", line(c.copy(op = OpKind.CHANGE_QUANTITY, amount = -2)))
        assertEquals("Add 4 to which one?", line(c.copy(op = OpKind.CHANGE_QUANTITY, amount = 4)))
        assertEquals("Add tag camping to which one?", line(c.copy(op = OpKind.ADD_TAG, `value` = "camping")))
        assertEquals("Remove tag camping from which one?", line(c.copy(op = OpKind.REMOVE_TAG, `value` = "camping")))
        assertEquals("Rename which one → Bosch?", line(c.copy(op = OpKind.RENAME, `value` = "Bosch")))
        assertEquals("Trash which one?", line(c.copy(op = OpKind.TRASH)))
        assertEquals(
            "Move Cordless drill (Garage › Shelf A) → where?",
            line(op(to = null, toChoices = listOf(attic, box))),
        )
    }

    @Test
    fun says_why_a_blocked_op_cannot_be_done() {
        assertEquals("No longer here — it is in the trash or gone.", blocked(op().copy(blocked = Blocked.NOT_FOUND)))
        assertEquals("Attic is no longer here.", blocked(op().copy(blocked = Blocked.PLACE_GONE)))
        assertEquals(
            "Tent is now inside Box 3.",
            blocked(op(items = listOf(box), to = tent).copy(blocked = Blocked.CYCLE)),
        )
        assertEquals(
            "'camping' is on Sleeping bag.",
            blocked(
                op(op = OpKind.ADD_TAG, items = listOf(tent), to = null, value = "camping")
                    .copy(blocked = Blocked.TAG_TAKEN, blockedBy = bag),
            ),
        )
        assertEquals("That would go below zero.", blocked(op().copy(blocked = Blocked.WOULD_GO_BELOW_ZERO)))
        assertEquals("That would be more than 1,000,000.", blocked(op().copy(blocked = Blocked.OUT_OF_RANGE)))
        assertNull(blocked(op()))
    }

    @Test
    fun notes_a_tag_that_moves_off_a_trashed_item() {
        val l =
            ProposalLines.linesOf(
                view(
                    listOf(
                        op(
                            op = OpKind.ADD_TAG,
                            items = listOf(tent),
                            to = null,
                            value = "camping",
                        ).copy(yieldsFrom = bag),
                    ),
                ),
            )
        assertEquals("'camping' moves from Sleeping bag, which is in the trash.", l.single().note)
    }

    /**
     * MUST-RUN MUTATION MD3. A blocked op is always in `skip`: sent, it would make the whole confirm stale.
     * Mutation: leave blocked indices out of `skip` in `confirmBody` -> `skip` reads `[]`.
     */
    @Test
    fun a_blocked_op_is_skipped() {
        val v = view(listOf(op(), op(index = 1, op = OpKind.RENAME, value = "x").copy(blocked = Blocked.NOT_FOUND)))
        assertEquals(
            ConfirmRequest(picks = emptyList(), skip = listOf(1)),
            ProposalLines.confirmBody(v, emptyMap(), none),
        )
        assertEquals(
            ConfirmRequest(picks = emptyList(), skip = listOf(0, 1)),
            ProposalLines.confirmBody(v, emptyMap(), setOf(0)),
        )
    }

    @Test
    fun sends_the_picks_and_nothing_else() {
        val v =
            view(
                listOf(
                    op(items = emptyList(), choices = listOf(drill, drill2), to = null, toChoices = listOf(attic, box)),
                ),
            )
        assertEquals(
            ConfirmRequest(picks = listOf(Pick(index = 0, itemId = drill.id, toId = ATTIC_ID)), skip = emptyList()),
            ProposalLines.confirmBody(v, mapOf(0 to Pick(index = 0, itemId = drill.id, toId = ATTIC_ID)), none),
        )
        // A pick on an op without choices is not sent: the server reads every value from its own copy.
        assertEquals(
            ConfirmRequest(picks = emptyList(), skip = emptyList()),
            ProposalLines.confirmBody(view(), mapOf(0 to Pick(index = 0, itemId = drill2.id)), none),
        )
    }

    @Test
    fun do_it_names_what_it_does() {
        assertEquals("Do it", ProposalLines.doItLabel(view(), none))
        val contents = op(op = OpKind.MOVE_CONTENTS, items = listOf(box), contents = things)
        assertEquals("Move 14 things", ProposalLines.doItLabel(view(listOf(contents)), none))
        val trash =
            listOf(
                op(op = OpKind.TRASH, items = listOf(router), to = null),
                op(index = 1, op = OpKind.TRASH, items = listOf(tent), to = null),
            )
        assertEquals("Trash 2 things", ProposalLines.doItLabel(view(trash), none))
        val mixed =
            listOf(
                op(),
                op(index = 1, op = OpKind.RENAME, value = "x", items = listOf(tent)),
                op(index = 2, op = OpKind.ADD_TAG, value = "y", items = listOf(bag)),
            )
        assertEquals("Do 3 changes", ProposalLines.doItLabel(view(mixed), none))
        assertEquals("Do it", ProposalLines.doItLabel(view(mixed), setOf(1, 2)))
    }

    @Test
    fun takes_the_danger_colour_for_a_trash_and_for_more_than_ten_items() {
        assertFalse(ProposalLines.isDanger(view(), none))
        assertTrue(ProposalLines.isDanger(view(listOf(op(op = OpKind.TRASH, to = null))), none))
        assertTrue(ProposalLines.isDanger(view(listOf(op(items = things.take(11)))), none))
        assertFalse(ProposalLines.isDanger(view(listOf(op(items = things.take(10)))), none))
    }

    /**
     * MUST-RUN MUTATION MD2. Do it waits for every choice: an op with "which one?" chips has nothing to write
     * until one is picked, and the same for "where?".
     * Mutation: `canConfirm` ignores unpicked choices -> the first assertion reads true.
     */
    @Test
    fun do_it_waits_for_the_drill_to_be_picked() {
        val v = view(listOf(op(items = emptyList(), choices = listOf(drill, drill2))))
        assertFalse(ProposalLines.canConfirm(v, emptyMap(), none))
        assertTrue(ProposalLines.canConfirm(v, mapOf(0 to Pick(index = 0, itemId = drill.id)), none))
        val where = view(listOf(op(to = null, toChoices = listOf(attic, box))))
        assertFalse(ProposalLines.canConfirm(where, emptyMap(), none))
        assertTrue(ProposalLines.canConfirm(where, mapOf(0 to Pick(index = 0, toId = ATTIC_ID)), none))
        assertFalse(ProposalLines.canConfirm(view(), emptyMap(), setOf(0)))
        assertFalse(ProposalLines.canConfirm(view(state = ProposalState.CANCELLED), emptyMap(), none))
    }

    @Test
    fun says_how_the_proposal_ended() {
        assertNull(ProposalLines.stateLine(view()))
        assertEquals("Cancelled", ProposalLines.stateLine(view(state = ProposalState.CANCELLED)))
        assertEquals("Expired — ask again", ProposalLines.stateLine(view(state = ProposalState.EXPIRED)))
        val done = view(state = ProposalState.CONFIRMED, change = change(count = 3))
        assertEquals("Done — 3 changes.", ProposalLines.stateLine(done))
        assertEquals(
            "Done — 1 change.",
            ProposalLines.stateLine(view(state = ProposalState.CONFIRMED, change = change())),
        )
        val undone = change(count = 3, undoneAt = "2026-10-03T10:00:00Z")
        assertEquals("Undone.", ProposalLines.stateLine(view(state = ProposalState.CONFIRMED, change = undone)))
        val except = undone.copy(left = listOf(LeftItem(drill, UndoLeft.CHANGED_SINCE)))
        val v = view(state = ProposalState.CONFIRMED, change = except)
        assertEquals("Undone, except:", ProposalLines.stateLine(v))
        assertEquals(
            listOf("Cordless drill — changed since"),
            ProposalLines.leftOf(v).map { ProposalLines.leftLine(it) },
        )
    }

    @Test
    fun undo_is_offered_until_undo_until_and_not_after_an_undo() {
        val done = view(state = ProposalState.CONFIRMED, change = change(undoUntil = "2026-10-04T10:00:00Z"))
        assertTrue(ProposalLines.canUndo(done, Instant.parse("2026-10-04T09:59:59Z")))
        assertFalse(ProposalLines.canUndo(done, Instant.parse("2026-10-04T10:00:00Z")))
        val undone = done.copy(change = done.change!!.copy(undoneAt = Instant.parse("2026-10-03T10:00:00Z")))
        assertFalse(ProposalLines.canUndo(undone, Instant.parse("2026-10-03T11:00:00Z")))
        assertFalse(ProposalLines.canUndo(view(), Instant.parse("2026-10-03T11:00:00Z")))
    }
}
