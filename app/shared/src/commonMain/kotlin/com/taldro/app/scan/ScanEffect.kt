package com.taldro.app.scan

import com.taldro.app.auth.SessionCommand
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId

/** Performed by `ScanPipeline`; none of them calls `Session` (spec 5.9). */
sealed interface ScanEffect {
    data class Haptic(
        val feedback: Feedback,
    ) : ScanEffect

    /** Collect `resolver.resolve(tag.value)`; the `Provisional` step is already known, `Confirmed` is fed back. */
    data class Resolve(
        val seq: Long,
        val tag: ScannedTag,
    ) : ScanEffect

    data class StartSkeletonTimer(
        val seq: Long,
    ) : ScanEffect

    data object StartAutoDismiss : ScanEffect

    data object CancelAutoDismiss : ScanEffect

    data object StartQuantityTimer : ScanEffect

    /** `GET …/items/{id}` for `path`, fed back as `ItemRefreshed`. */
    data class FetchPath(
        val itemId: String,
    ) : ScanEffect

    /** `controllers.from(ref)`; `row == null` means `tape.begin` first (5.7). */
    data class Perform(
        val ref: JobRef,
        val resolution: Resolution,
        val row: RowId?,
    ) : ScanEffect

    data class Retry(
        val row: RowId,
    ) : ScanEffect

    data class Undo(
        val row: RowId,
    ) : ScanEffect

    /** `PATCH {"name"}` on the row's item, then `tape.rename` (the reducer cannot know the item id). */
    data class Rename(
        val row: RowId,
        val name: String,
    ) : ScanEffect

    /** `Tape.beginSession()` on entering `Stowing` or `Linking`; the id is stamped into `forState`. */
    data class BeginTapeSession(
        val forState: ScanState,
    ) : ScanEffect

    /**
     * Re-enter a scan that has already passed hygiene and dedupe (5.6): a released `Queued` scan, or the
     * `Failed` sheet's **Retry**. A non-null `ref` begins its `Pending` row first.
     */
    data class BeginRow(
        val tag: ScannedTag,
        val ref: JobRef?,
    ) : ScanEffect

    data class Flash(
        val itemId: String,
    ) : ScanEffect

    data class OpenItem(
        val itemId: String,
    ) : ScanEffect

    /**
     * Open the LEVEL [parentId] holds, not the item — the sheet's crumbs and its parent chip (redesign 4.1).
     * The host pops to Scan first and then pushes `BrowseRoute(parentId)`, so a crumb tapped from a sheet that
     * floated over Item leaves no Item underneath it, and spec 4.7's "a level is only ever entered from the
     * level above" survives: the crumb IS the level above.
     */
    data class OpenPlace(
        val parentId: String?,
    ) : ScanEffect

    data class PickMoveTarget(
        val itemId: String,
    ) : ScanEffect

    data class PickAttachTarget(
        val tag: String,
    ) : ScanEffect

    /** A Browse pick mode: a qualifying `Here` selects the target (4.7). */
    data class PickedInBrowse(
        val itemId: String?,
    ) : ScanEffect

    data class SendCommand(
        val command: SessionCommand,
    ) : ScanEffect

    data class Status(
        val message: String,
    ) : ScanEffect

    /** `TagScanner.arm()` on gesture platforms (7.1). */
    data object Arm : ScanEffect
}

data class Transition(
    val state: ScanState,
    val effects: List<ScanEffect> = emptyList(),
)
