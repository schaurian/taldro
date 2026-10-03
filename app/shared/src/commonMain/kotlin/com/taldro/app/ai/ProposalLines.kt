package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.Blocked
import com.taldro.app.api.generated.models.ConfirmRequest
import com.taldro.app.api.generated.models.LeftItem
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.OpView
import com.taldro.app.api.generated.models.Pick
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.api.generated.models.UndoLeft
import kotlin.time.Instant

/** One line of the proposal card. [blocked] non-null: no check box, always skipped. */
data class ProposalLine(
    val index: Int,
    val text: String,
    /** Why this op cannot be done now. */
    val blocked: String? = null,
    /** A side effect worth reading before the tap (a tag that moves off a trashed item). */
    val note: String? = null,
    /** A trash: the button takes the danger colour while it is selected. */
    val danger: Boolean,
    /** One of these is meant; Do it waits for a pick. */
    val choices: List<AskItem>,
    /** The destination is one of these; Do it waits for a pick. */
    val toChoices: List<AskItem>,
    /** A move of contents: the things that move, as read at ask. */
    val contents: List<AskItem>,
)

/**
 * The proposal card's lines, as pure functions of a `ProposalView` -- the web's `ui/web/src/ai/proposalLines.ts`
 * one for one, and that file is the rule.
 *
 * Everything here reads the STRUCTURED fields the server read from the database (spec D11). The model's prose
 * is never an input: a hostile item name can make the model write anything in the bubble above, and the card
 * still says what the button really does. [picks] are keyed by op index and are local until Do it.
 */
object ProposalLines {
    /** Above this many items written, the button takes the danger colour even without a trash. */
    private const val DANGER_ITEMS = 10

    private fun names(items: List<AskItem>): String = items.joinToString(", ") { it.name }

    /** The `{path}` of an op's items: one path, or each distinct one, in order. */
    private fun paths(items: List<AskItem>): String =
        items.map { AiCopy.actionPath(it.path) }.distinct().joinToString("; ")

    private fun destination(op: OpView): String =
        when {
            op.toChoices.isNotEmpty() -> AiCopy.ACTION_WHERE_TO
            op.toTop -> AiCopy.ACTION_TOP
            else -> op.to?.name ?: AiCopy.ACTION_TOP
        }

    private fun textOf(op: OpView): String {
        val to = destination(op)
        if (op.choices.isNotEmpty()) return AiCopy.actionWhich(op.op, op.amount, op.value, to)
        val item = names(op.items)
        val path = paths(op.items)
        val amount = op.amount ?: 0
        val now = op.nowQuantity
        return when (op.op) {
            OpKind.MOVE ->
                if (op.toChoices.isNotEmpty()) AiCopy.actionWhere(item, path) else AiCopy.actionMove(item, path, to)
            OpKind.MOVE_CONTENTS -> AiCopy.actionMoveContents(op.contentsCount, item, path, to)
            OpKind.SET_QUANTITY -> AiCopy.actionSet(item, path, amount, now)
            OpKind.CHANGE_QUANTITY ->
                if (amount < 0) AiCopy.actionTake(-amount, item, now) else AiCopy.actionAdd(amount, item, now)
            OpKind.ADD_TAG -> AiCopy.actionAddTag(op.value, item)
            OpKind.REMOVE_TAG -> AiCopy.actionRemoveTag(op.value, item)
            OpKind.RENAME -> AiCopy.actionRename(item, op.value)
            OpKind.TRASH ->
                if (op.contentsCount > 0) {
                    AiCopy.actionTrashBox(item, path, op.contentsCount)
                } else {
                    AiCopy.actionTrash(item, path)
                }
        }
    }

    private fun blockedText(op: OpView): String? =
        when (op.blocked) {
            null -> null
            Blocked.NOT_FOUND -> AiCopy.BLOCKED_NOT_FOUND
            Blocked.PLACE_GONE -> AiCopy.blockedPlaceGone(op.to?.name ?: AiCopy.ACTION_TOP)
            Blocked.CYCLE -> AiCopy.blockedCycle(op.to?.name ?: AiCopy.ACTION_TOP, names(op.items))
            Blocked.TAG_TAKEN -> AiCopy.blockedTagTaken(op.value, op.blockedBy?.name.orEmpty())
            Blocked.WOULD_GO_BELOW_ZERO -> AiCopy.BLOCKED_BELOW_ZERO
            Blocked.OUT_OF_RANGE -> AiCopy.BLOCKED_OUT_OF_RANGE
        }

    /** One line per op, Decided question 12 word for word. */
    fun linesOf(view: ProposalView): List<ProposalLine> =
        view.ops.map { op ->
            ProposalLine(
                index = op.index,
                text = textOf(op),
                blocked = blockedText(op),
                note = op.yieldsFrom?.let { AiCopy.actionYields(op.value, it.name) },
                danger = op.op == OpKind.TRASH,
                choices = op.choices,
                toChoices = op.toChoices,
                contents = op.contents,
            )
        }

    private fun isBlocked(op: OpView): Boolean = op.blocked != null

    /** The ops Do it would send: not unchecked and not blocked. */
    private fun selected(
        view: ProposalView,
        unchecked: Set<Int>,
    ): List<OpView> = view.ops.filter { it.index !in unchecked && !isBlocked(it) }

    /** Items one op writes: its items (or the one picked), a box's contents, a trash 1 + what is inside. */
    private fun written(op: OpView): Int {
        if (op.op == OpKind.MOVE_CONTENTS) return op.contentsCount
        val n = if (op.choices.isNotEmpty()) 1 else op.items.size
        return if (op.op == OpKind.TRASH) n + op.contentsCount else n
    }

    private fun count(
        view: ProposalView,
        unchecked: Set<Int>,
    ): Int = selected(view, unchecked).sumOf { written(it) }

    /** Proposed, at least one op selected, and every selected op with choices has its pick. */
    fun canConfirm(
        view: ProposalView,
        picks: Map<Int, Pick>,
        unchecked: Set<Int>,
    ): Boolean {
        if (view.state != ProposalState.PROPOSED) return false
        val ops = selected(view, unchecked)
        if (ops.isEmpty()) return false
        return ops.all { op ->
            val pick = picks[op.index]
            !(op.choices.isNotEmpty() && pick?.itemId == null) && !(op.toChoices.isNotEmpty() && pick?.toId == null)
        }
    }

    /**
     * The confirm body: which stored choice was picked on each selected op, and every op that is not sent -- the
     * unchecked ones AND every blocked one (Decided question 9: a non-skipped blocked op makes the whole confirm
     * stale). Nothing else; the server reads every value from its own copy.
     */
    fun confirmBody(
        view: ProposalView,
        picks: Map<Int, Pick>,
        unchecked: Set<Int>,
    ): ConfirmRequest {
        val out =
            selected(view, unchecked).mapNotNull { op ->
                val pick = picks[op.index] ?: return@mapNotNull null
                val itemId = if (op.choices.isNotEmpty()) pick.itemId else null
                val toId = if (op.toChoices.isNotEmpty()) pick.toId else null
                if (itemId == null && toId == null) null else Pick(index = op.index, itemId = itemId, toId = toId)
            }
        val skip =
            view.ops
                .filter { it.index in unchecked || isBlocked(it) }
                .map { it.index }
                .sorted()
        return ConfirmRequest(picks = out, skip = skip)
    }

    fun doItLabel(
        view: ProposalView,
        unchecked: Set<Int>,
    ): String {
        val ops = selected(view, unchecked)
        val every =
            when {
                ops.isEmpty() -> null
                ops.all { it.op == OpKind.MOVE || it.op == OpKind.MOVE_CONTENTS } -> OpKind.MOVE
                ops.all { it.op == OpKind.TRASH } -> OpKind.TRASH
                else -> null
            }
        return AiCopy.actionDoIt(maxOf(count(view, unchecked), 1), every)
    }

    /** Any selected trash, or more than ten items written. */
    fun isDanger(
        view: ProposalView,
        unchecked: Set<Int>,
    ): Boolean = selected(view, unchecked).any { it.op == OpKind.TRASH } || count(view, unchecked) > DANGER_ITEMS

    /** What the card says instead of its buttons once the proposal is over; null while proposed. */
    fun stateLine(view: ProposalView): String? =
        when (view.state) {
            ProposalState.PROPOSED -> null
            ProposalState.CANCELLED -> AiCopy.ACTION_CANCELLED
            ProposalState.EXPIRED -> AiCopy.ACTION_EXPIRED
            ProposalState.CONFIRMED -> {
                val change = view.change
                when {
                    change == null -> AiCopy.actionDone(0)
                    change.undoneAt == null -> AiCopy.actionDone(change.count)
                    change.left.isNotEmpty() -> AiCopy.ACTION_UNDONE_EXCEPT
                    else -> AiCopy.ACTION_UNDONE
                }
            }
        }

    /** Undo is offered while the change is not undone and [now] is before `undo_until`. */
    fun canUndo(
        view: ProposalView,
        now: Instant,
    ): Boolean {
        val change = view.change ?: return false
        return change.undoneAt == null && now < change.undoUntil
    }

    /** The items an undo left where they are, once undone. */
    fun leftOf(view: ProposalView): List<LeftItem> {
        val change = view.change ?: return emptyList()
        return if (change.undoneAt != null) change.left else emptyList()
    }

    fun leftLine(left: LeftItem): String =
        when (left.reason) {
            UndoLeft.CHANGED_SINCE -> AiCopy.leftChangedSince(left.item.name)
            UndoLeft.TAG_TAKEN -> AiCopy.leftTagTaken(left.item.name)
            UndoLeft.PLACE_GONE -> AiCopy.leftPlaceGone(left.item.name)
        }
}
