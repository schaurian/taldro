package com.taldro.app.tape

import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError

/** The row lifecycle of spec 5.6. `tape.row.status.<n>` renders [className] verbatim. */
sealed interface RowStatus {
    data object Pending : RowStatus

    data object Done : RowStatus

    /** `TaldroError.Overflow` is the client-side "Too fast" failure of 5.6. */
    data class Failed(
        val error: TaldroError,
        val retryable: Boolean,
    ) : RowStatus

    data class Refused(
        val reason: RefusalReason,
    ) : RowStatus

    /** An Undo is in flight; no buttons. */
    data object Undoing : RowStatus

    /** An inverse call failed. `undone` effects, counted from the end of `effects`, are already reversed. */
    data class UndoFailed(
        val error: TaldroError,
        val retryable: Boolean,
        val undone: Int,
    ) : RowStatus

    data object Undone : RowStatus
}

val RowStatus.className: String get() = this::class.simpleName!!
