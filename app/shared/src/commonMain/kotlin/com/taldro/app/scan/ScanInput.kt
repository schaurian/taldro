package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.index.IndexEntry
import com.taldro.app.job.RowOutcome
import com.taldro.app.tape.RowId
import com.taldro.app.tape.SessionId

/** Resolver steps, UI actions, timers and `ContextChanged` (spec 5.9). Every one is reduced on `stateDispatcher`. */
sealed interface ScanInput {
    // from the drain

    /** `guess` is `index.lookup(tag.value)` read by the drain; null is a miss, `Disabled` or a `Partial` miss. */
    data class Scanned(
        val seq: Long,
        val tag: ScannedTag,
        val context: ScanContext,
        val row: RowId?,
        val guess: IndexEntry?,
    ) : ScanInput

    /** Ignored when the state no longer holds `seq`. `context` is read when the confirmation lands. */
    data class Confirmed(
        val seq: Long,
        val resolution: Resolution,
        val corrected: Boolean,
        val context: ScanContext,
    ) : ScanInput

    /**
     * A `GET …/items/{id}` for `path`, or the item a write returned; `inventory` is `ActiveInventory.current`.
     * `GET …/items/{id}` answers an `ItemDetail`: the pipeline reads its `path` here — the ancestors, root first,
     * id and name each — and converts the rest with `toItem()`. A write response carries no path, so `path` is
     * null for one.
     */
    data class ItemRefreshed(
        val item: ItemDto,
        val inventory: InventorySummary?,
        val path: List<PathEntry>? = null,
    ) : ScanInput

    /** A Perform, Retry or Undo finished; the pipeline has already updated the Tape. */
    data class Performed(
        val row: RowId,
        val outcome: RowOutcome,
    ) : ScanInput

    // sheet actions
    data object Open : ScanInput

    /**
     * A crumb on the sheet's place block (redesign 4.1): the sheet closes and the level that crumb names opens.
     * One `ScanInput` like every other sheet action, so the sheet stays a pure rendering of `SheetModel` and
     * the closing half of the gesture is the machine's, not a navigation callback's.
     */
    data class OpenCrumb(
        /** Null is the top level, which is a level like any other: `BrowseRoute(parentId = null)`. */
        val itemId: String?,
    ) : ScanInput

    /** A tile in the place strip (redesign 4.1): a sibling or a child, opened as an item. */
    data class OpenNeighbour(
        val itemId: String,
    ) : ScanInput

    data object CheckOut : ScanInput

    data object PutInBox : ScanInput

    data object StowInto : ScanInput

    data class Quantity(
        val delta: Int,
    ) : ScanInput

    data object Restore : ScanInput

    data object Switch : ScanInput

    data class Pick(
        val n: Int,
    ) : ScanInput

    data class Create(
        val name: String,
        /** The sheet's optional **Number** field; null or blank leaves `number` absent on the create (API 9). */
        val number: String? = null,
    ) : ScanInput

    data object Attach : ScanInput

    data object Retry : ScanInput

    data object Dismiss : ScanInput

    data object Back : ScanInput

    // Stow and Linking
    data object Done : ScanInput

    /**
     * `Item` › Put things in this (4.5). No scan is behind it, so the box comes from the screen that already
     * holds the item and its `path`; `StowInto` stays the sheet's input.
     */
    data class StowIntoItem(
        val box: BoxRef,
    ) : ScanInput

    /**
     * The id `BeginTapeSession` produced. The pipeline performs that effect inline and feeds this back in the
     * same `stateDispatcher` slice (5.6, One writer), so `Stowing.session` is `PENDING` for one reduction and
     * nothing — not `submit`, not a collector — can observe a `Stowing` without its session. Task 9.
     */
    data class SessionStarted(
        val session: SessionId,
    ) : ScanInput

    data class Rename(
        val row: RowId,
        val name: String,
    ) : ScanInput

    /** The foreign banner's `HoldToConfirm` (task 9). */
    data class SwitchInventory(
        val inventoryId: String,
    ) : ScanInput

    data class AddTagByScan(
        val itemId: String,
    ) : ScanInput

    data object Cancel : ScanInput

    // screens and timers

    /** Save or cancel of a dirty field. */
    data object FieldSettled : ScanInput

    data class ContextChanged(
        val context: ScanContext,
    ) : ScanInput

    /** The `FetchPath` GET behind an open sheet failed; [itemId] is the item it was about (4.3). */
    data class PathUnavailable(
        val itemId: String,
    ) : ScanInput

    data class SkeletonElapsed(
        val seq: Long,
    ) : ScanInput

    data object AutoDismissElapsed : ScanInput

    data object QuantityFlush : ScanInput
}
