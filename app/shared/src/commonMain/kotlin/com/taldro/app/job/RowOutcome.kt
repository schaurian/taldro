package com.taldro.app.job

import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * What a [JobController] finished with. `Tape.finish` overwrites the row's projection from it, which is
 * where a quick-created "Untitled" gets its id (spec 5.6).
 */
data class RowOutcome(
    val status: RowStatus,
    val effects: List<RowEffect>,
    val label: String,
    val itemId: String?,
    val thumbUrl: String?,
)
