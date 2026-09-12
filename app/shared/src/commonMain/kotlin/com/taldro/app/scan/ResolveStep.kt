package com.taldro.app.scan

import com.taldro.app.index.IndexEntry

/** The two steps of 5.4: the index guess, then the server's answer. */
sealed interface ResolveStep {
    data class Provisional(
        val entry: IndexEntry,
    ) : ResolveStep

    data class Confirmed(
        val resolution: Resolution,
        val corrected: Boolean,
    ) : ResolveStep
}
