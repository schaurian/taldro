package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Read side of "which inventory is active" (spec 6.2). Built first in AppGraph, written only by [Session], read by
 * TagIndex, ScanResolver, the repositories and the controllers, so none of them depends on Session.
 */
class ActiveInventory {
    private val _current = MutableStateFlow<InventorySummary?>(null)
    val current: StateFlow<InventorySummary?> = _current.asStateFlow()

    val id: String? get() = current.value?.id

    private val _gone =
        MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A 404 whose `details.resource` names the inventory is reported here by the repositories (6.8). */
    val gone: SharedFlow<String> = _gone.asSharedFlow()

    fun reportGone(inventoryId: String) {
        _gone.tryEmit(inventoryId)
    }

    /** Session only. */
    internal fun set(summary: InventorySummary?) {
        _current.value = summary
    }
}
