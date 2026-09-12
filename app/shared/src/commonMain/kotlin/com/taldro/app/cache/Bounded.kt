package com.taldro.app.cache

/**
 * Insertion-ordered map with a cap (spec 6.3). `put` re-inserts at the newest end; past [capacity] the oldest
 * *write* goes — a read never changes the order, because a read-recency LRU would make every reader a second
 * writer off `stateDispatcher` (5.1, Global Constraints "one writer"). Not thread-safe by design: it is mutated
 * on one dispatcher only and read through the immutable snapshots its owner publishes.
 */
class Bounded<K, V>(
    val capacity: Int,
) {
    private val entries = LinkedHashMap<K, V>()

    val size: Int get() = entries.size

    operator fun get(k: K): V? = entries[k]

    fun put(
        k: K,
        v: V,
    ) {
        entries.remove(k)
        entries[k] = v
        while (entries.size > capacity) {
            entries.remove(entries.keys.first())
        }
    }

    fun remove(k: K) {
        entries.remove(k)
    }

    fun clear() = entries.clear()

    fun snapshot(): Map<K, V> = LinkedHashMap(entries)
}
