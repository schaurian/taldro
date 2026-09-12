package com.taldro.app.tape

import kotlin.jvm.JvmInline
import kotlin.time.Instant

@JvmInline
value class RowId(
    val value: Int,
)

@JvmInline
value class SessionId(
    val value: Int,
) {
    companion object {
        /** What `ScanMachine` puts in `Stowing` until `Tape.beginSession()` has answered (5.6). */
        val PENDING = SessionId(0)
    }
}

/** A projection: ids, a label and a thumbnail URL. A 300-item Stow session retains 300 of these, not 300 items. */
data class TapeRow(
    val id: RowId,
    val session: SessionId,
    val at: Instant,
    val tag: String,
    val inventoryId: String,
    val itemId: String?,
    val label: String,
    val thumbUrl: String?,
    val job: JobRef,
    val status: RowStatus,
    val effects: List<RowEffect>,
)

/** A row counts while the server has said `Done`, and while an undo of it is in flight (5.6). */
val TapeRow.counts: Boolean get() = status == RowStatus.Done || status == RowStatus.Undoing

fun List<TapeRow>.countingRows(): Int = count { it.counts }
