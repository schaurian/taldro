package com.taldro.app.index

import kotlin.time.Instant

sealed interface IndexState {
    data object Empty : IndexState

    data class Loading(
        val pages: Int,
    ) : IndexState

    data class Ready(
        val builtAt: Instant,
        val itemCount: Int,
    ) : IndexState

    /** The cap was reached: the first [itemCount] items are indexed, the rest take the network path. */
    data class Partial(
        val builtAt: Instant,
        val itemCount: Int,
    ) : IndexState

    /** The debug `force_no_index` launch extra. */
    data object Disabled : IndexState
}
