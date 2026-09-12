@file:Suppress("ktlint:standard:filename")

package com.taldro.app.cache

import com.taldro.app.auth.ListCachePart
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Keyed lists with a TTL and stale-while-revalidate (spec 6.3). Every mutation is dispatched to the one writer
 * — `AppGraph.stateDispatcher` — and publishes a new immutable snapshot; `flow`, `peek` and `keys` only read
 * that snapshot, from any thread, and never touch recency. An entry remembers the TTL it was stored with, so
 * `peek` can report staleness without the caller repeating it. Staleness is `now - fetchedAt >= ttl`, which
 * makes a zero TTL ("trash") always stale and therefore always refetched, while the entry stays for
 * invalidation.
 */
class ListCache(
    dispatcher: CoroutineDispatcher,
    val capacity: Int = 32,
    private val clock: AppClock = SystemClock,
) : ListCachePart {
    private data class Entry(
        val value: Any?,
        val fetchedAt: Instant,
        val ttl: Duration,
    )

    /** Never cancelled: its lifetime is the graph's, and a cancelled writer would silently drop mutations. */
    private val writer = CoroutineScope(SupervisorJob() + dispatcher)
    private val bound = Bounded<String, Entry>(capacity)
    private val snapshot = MutableStateFlow<Map<String, Entry>>(emptyMap())

    /** Dispatched in submission order: the single-threaded writer runs them one at a time, FIFO. */
    private fun mutate(block: () -> Unit) {
        writer.launch {
            block()
            snapshot.value = bound.snapshot()
        }
    }

    private fun stale(
        entry: Entry,
        ttl: Duration,
    ): Boolean = clock.now() - entry.fetchedAt >= ttl

    fun <T> flow(
        key: String,
        ttl: Duration,
        fetch: suspend () -> T,
    ): Flow<Cached<T>> =
        flow {
            val hit = snapshot.value[key]
            val fresh =
                if (hit != null) {
                    @Suppress("UNCHECKED_CAST")
                    val cached = Cached(hit.value as T, hit.fetchedAt, stale(hit, ttl))
                    emit(cached)
                    !cached.stale
                } else {
                    false
                }
            if (fresh) return@flow
            val value = fetch()
            val at = clock.now()
            mutate { bound.put(key, Entry(value, at, ttl)) }
            emit(Cached(value, at, stale = false))
        }

    override fun <T> put(
        key: String,
        value: T,
        ttl: Duration,
    ) = mutate { bound.put(key, Entry(value, clock.now(), ttl)) }

    /**
     * Read-modify-write *inside* the writer. [peek] reads the published snapshot, which is one dispatch behind
     * every mutation still in the queue, so a peek-then-put loses whatever landed in between; the transform here
     * sees the writer's own entry and cannot. [transform] is handed the current value, or null when there is no
     * entry, and a null answer leaves the cache untouched — which is how a caller says "only when the entry
     * exists" (6.3).
     */
    fun <T : Any> update(
        key: String,
        ttl: Duration = ListKeys.ttlOf(key),
        transform: (T?) -> T?,
    ) = mutate {
        @Suppress("UNCHECKED_CAST")
        transform(bound[key]?.value as T?)?.let { next -> bound.put(key, Entry(next, clock.now(), ttl)) }
    }

    fun invalidate(prefix: String) =
        mutate {
            bound
                .snapshot()
                .keys
                .filter { it.startsWith(prefix) }
                .forEach(bound::remove)
        }

    /** Every entry, or every entry but [except]: a selection keeps the per-account `inventories` one (6.2). */
    override fun clear(except: String?) =
        mutate {
            bound
                .snapshot()
                .keys
                .filter { it != except }
                .forEach(bound::remove)
        }

    @Suppress("UNCHECKED_CAST")
    fun <T> peek(key: String): Cached<T>? =
        snapshot.value[key]?.let { Cached(it.value as T, it.fetchedAt, stale(it, it.ttl)) }

    fun keys(): Set<String> = snapshot.value.keys
}

/** The four keys of 6.3 and their TTLs. An unknown key never goes stale, so `put` on one is a pure store. */
object ListKeys {
    const val INVENTORIES = "inventories"
    const val CHILDREN = "children:"
    const val TRASH = "trash"

    val INVENTORIES_TTL: Duration = 10.minutes
    val CHILDREN_TTL: Duration = 30.seconds
    val TRASH_TTL: Duration = Duration.ZERO

    fun children(parentId: String?): String = CHILDREN + (parentId ?: "root")

    fun ttlOf(key: String): Duration =
        when {
            key == INVENTORIES -> INVENTORIES_TTL
            key.startsWith(CHILDREN) -> CHILDREN_TTL
            key == TRASH -> TRASH_TTL
            else -> Duration.INFINITE
        }
}
