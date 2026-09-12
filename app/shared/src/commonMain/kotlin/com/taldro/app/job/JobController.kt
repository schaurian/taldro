package com.taldro.app.job

import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef

interface JobController {
    val ref: JobRef

    /** Exactly one call sequence per invocation; returns the finished row data. Never throws. */
    suspend fun onResolution(r: Resolution): RowOutcome
}
