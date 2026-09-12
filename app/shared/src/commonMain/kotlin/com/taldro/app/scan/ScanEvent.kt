package com.taldro.app.scan

import com.taldro.app.job.JobController
import com.taldro.app.tape.RowId
import com.taldro.app.tape.TapeRow

/**
 * What the single drain coroutine executes, in order (spec 5.6). Internal to `ScanPipeline`: `Perform`
 * carries the row the tap already marked, `Undo` carries the row snapshot whose `UndoFailed.undone` says
 * where to resume, `Rename` is the one write that is not a controller call, and `FieldSettled` is the one UI
 * action that travels the queue instead of being reduced straight away.
 */
sealed interface ScanEvent {
    data class Scanned(
        val seq: Long,
        val tag: ScannedTag,
        val context: ScanContext,
        val row: RowId?,
    ) : ScanEvent

    data class Perform(
        val controller: JobController,
        val resolution: Resolution,
        val row: RowId,
    ) : ScanEvent

    data class Retry(
        val rowId: RowId,
    ) : ScanEvent

    data class Undo(
        val row: TapeRow,
    ) : ScanEvent

    data class Rename(
        val row: RowId,
        val itemId: String,
        val name: String,
    ) : ScanEvent

    /**
     * `ScanInput.FieldSettled` in the queue. It releases the scan that is waiting behind a dirty field, and a
     * scan accepted while the field was dirty may still be in this channel behind a write — reduced ahead of
     * it, the release would find no `Queued` state and the scan would then queue against a snapshot that is
     * already stale (5.9).
     */
    data object FieldSettled : ScanEvent
}
