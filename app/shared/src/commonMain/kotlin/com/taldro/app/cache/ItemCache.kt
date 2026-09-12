package com.taldro.app.cache

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ClearablePart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Items by id, in memory only (spec 6.3). [get] is a pure snapshot read from any thread; every
 * mutation runs on `dispatcher`, the single writer of 5.1. Eviction is by **write** recency: a read
 * never touches the structure, because a read-recency LRU would make a view model a second writer.
 */
class ItemCache(
    private val dispatcher: CoroutineDispatcher,
    val capacity: Int = DEFAULT_CAPACITY,
) : ClearablePart {
    private val stored = Bounded<String, ItemDto>(capacity)
    private val _items = MutableStateFlow<Map<String, ItemDto>>(emptyMap())

    /** Insertion-ordered snapshot, newest write last. */
    val items: StateFlow<Map<String, ItemDto>> = _items.asStateFlow()

    fun get(id: String): ItemDto? = _items.value[id]

    /** Write-through under the `updated_at` rule of 5.5; re-inserts at the newest end. */
    suspend fun apply(item: ItemDto): Unit =
        withContext(dispatcher) {
            val current = stored[item.id]
            if (current != null && current.updatedAt > item.updatedAt) return@withContext
            stored.put(item.id, item)
            _items.value = stored.snapshot()
        }

    suspend fun invalidate(id: String): Unit =
        withContext(dispatcher) {
            stored.remove(id)
            _items.value = stored.snapshot()
        }

    override suspend fun clear(): Unit =
        withContext(dispatcher) {
            stored.clear()
            _items.value = emptyMap()
        }

    companion object {
        const val DEFAULT_CAPACITY = 256
    }
}
