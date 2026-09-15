package com.taldro.app.index

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.IndexPart
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * `tag -> IndexEntry` for the active inventory — every tag AND every item NUMBER, which share one namespace
 * (API section 9) — plus `itemId -> IndexEntry` (spec 5.5). An
 * accelerator, never a truth: every provisional sheet is confirmed against the server before any
 * write, so a stale entry costs a `CORRECTED` sheet and never a wrong write.
 *
 * Reads are lock-free snapshot reads from any thread. Every mutation runs on `dispatcher` — the one
 * writer of 5.1 — and publishes a fresh immutable snapshot.
 */
@Suppress("LongParameterList")
class TagIndex(
    private val api: TaldroClient,
    private val active: ActiveInventory,
    private val dispatcher: CoroutineDispatcher,
    private val debug: Boolean,
    private val forceNoIndex: Boolean = false,
    private val clock: AppClock = SystemClock,
    val maxItems: Int = MAX_ITEMS,
) : IndexPart {
    private data class Snapshot(
        val byTag: Map<String, IndexEntry> = emptyMap(),
        val byId: Map<String, IndexEntry> = emptyMap(),
    )

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val buildLock = Mutex()
    private val snapshot = MutableStateFlow(Snapshot())
    private val _state = MutableStateFlow<IndexState>(if (forceNoIndex) IndexState.Disabled else IndexState.Empty)
    private val _warning = MutableStateFlow<String?>(null)
    private var journal: IndexJournal? = null
    private var lastRefreshAt: Instant? = null

    /**
     * Bumped by [clear], read on [dispatcher] only. A build that started before the bump belongs to a world that
     * is gone — a switched inventory or a signed-out account — and never publishes what it paged.
     */
    private var generation: Int = 0

    val state: StateFlow<IndexState> = _state.asStateFlow()

    /** The debug size warning of 5.5; null in release builds and below [WARN_ABOVE] entries. */
    val warning: StateFlow<String?> = _warning.asStateFlow()

    /**
     * The resolver's guess, and null while `force_no_index` is set: spec 5.5 says every scan takes 5.4's
     * miss path under the flag, for the whole session and not only until the first write lands. The
     * write-through carries on — [apply] and [remove] keep the snapshot honest, so nothing has to know
     * about the flag — and nothing reads it: this is the only call that decides a provisional sheet, while
     * [byId] and [isDescendant] label a row or advise a cycle check and change no path.
     */
    fun lookup(tag: String): IndexEntry? = if (forceNoIndex) null else snapshot.value.byTag[tag]

    fun byId(itemId: String): IndexEntry? = snapshot.value.byId[itemId]

    /**
     * The ancestors of [itemId], root first, from the snapshot alone — no network, and the shape of
     * `ItemDetail.path`, so a sheet or a row can render the chain the instant it opens (redesign 4.2). The
     * same upward walk as [isDescendant], bounded by [MAX_DEPTH] and by a visited set, so a stale snapshot
     * holding a cycle still answers. Empty for a top-level item and for one the index has not got; the caller
     * that must tell those apart checks [byId] first. A BROKEN LINK — an ancestor the index has not got —
     * ends the chain there: the nearest boxes survive and the root may be missing. That is the honest local
     * answer (redesign 4.3), and the server's `ItemDetail.path` replaces it when it lands.
     */
    fun path(itemId: String): List<PathEntry> {
        val byId = snapshot.value.byId
        val chain = ArrayDeque<PathEntry>()
        val seen = hashSetOf(itemId)
        var parent = byId[itemId]?.parentId
        while (parent != null && chain.size < MAX_DEPTH && seen.add(parent)) {
            val entry = byId[parent] ?: break
            chain.addFirst(PathEntry(id = entry.itemId, name = entry.name))
            parent = entry.parentId
        }
        return chain.toList()
    }

    /**
     * The entries whose `parentId` is [parentId] — null for the top level — in `itemId` order, which for UUIDv7
     * ids is the server's own `order by id` and therefore the same order a listing would answer. A snapshot
     * read, so the sheet's place strip costs no request (redesign 4.2); trashed items are never in it.
     */
    fun childrenOf(parentId: String?): List<IndexEntry> =
        snapshot.value.byId.values
            .filter { it.parentId == parentId }
            .sortedBy { it.itemId }

    /** Walks `parentId` upwards. Advisory: a missing link answers false and the server's `cycle` decides. */
    fun isDescendant(
        itemId: String,
        ofId: String,
    ): Boolean {
        if (itemId == ofId) return false
        val byId = snapshot.value.byId
        var parent = byId[itemId]?.parentId
        var hops = 0
        while (parent != null && hops < MAX_DEPTH) {
            if (parent == ofId) return true
            parent = byId[parent]?.parentId
            hops += 1
        }
        return false
    }

    /** Full build for `active.current`, coalesced: a concurrent caller waits for the build in flight. */
    override suspend fun rebuild() {
        if (forceNoIndex) {
            withContext(dispatcher) { _state.value = IndexState.Disabled }
            return
        }
        buildLock.withLock { build() }
    }

    /** Requests a rebuild (6.4). Debounced by [REBUILD_DEBOUNCE]; a request during a build queues one more run. */
    fun refresh() {
        if (forceNoIndex) return
        scope.launch {
            val now = clock.now()
            val last = lastRefreshAt
            if (last != null && now - last < REBUILD_DEBOUNCE) return@launch
            lastRefreshAt = now
            rebuild()
        }
    }

    suspend fun apply(item: ItemDto): Unit =
        withContext(dispatcher) {
            journal?.record(IndexJournal.Op.Apply(item))
            snapshot.value = snapshot.value.applying(item)
        }

    suspend fun remove(itemId: String): Unit =
        withContext(dispatcher) {
            journal?.record(IndexJournal.Op.Remove(itemId))
            snapshot.value = snapshot.value.removing(itemId)
        }

    /**
     * Drops [rootId] and every descendant the index knows, which is what one `DELETE` does on the server:
     * trashing or purging a box takes its whole subtree with it (API 9), and the response names the root
     * alone. Returns the ids it dropped — [rootId] included even when nothing was indexed for it — so the
     * caller invalidates exactly the same items in `ItemCache`. See "Plan defects found" 8.
     */
    suspend fun removeSubtree(rootId: String): Set<String> =
        withContext(dispatcher) {
            val doomed = subtreeIds(snapshot.value, rootId)
            doomed.forEach { id ->
                journal?.record(IndexJournal.Op.Remove(id))
                snapshot.value = snapshot.value.removing(id)
            }
            doomed
        }

    /**
     * Empties both maps for a switch (6.2) or a sign-out (11.4). A build [refresh] launched runs in this index's
     * own scope and no caller holds its job, so it is cancelled here; [reset] then bumps [generation], which
     * stops a build already past its last page from publishing the inventory that just went away.
     */
    override suspend fun clear() {
        scope.coroutineContext.cancelChildren()
        reset()
    }

    /** [clear] without the cancellation, so the build that finds no active inventory cannot cancel itself. */
    private suspend fun reset(): Unit =
        withContext(dispatcher) {
            generation += 1
            journal = null
            snapshot.value = Snapshot()
            _warning.value = null
            _state.value = if (forceNoIndex) IndexState.Disabled else IndexState.Empty
        }

    /** True once [clear] ran or the active inventory moved: nothing this build paged may be published. */
    private fun stale(
        builtFor: Int,
        inventoryId: String,
    ): Boolean = generation != builtFor || active.id != inventoryId

    /** One pass of 5.5 — page, cap, replay the journal, swap — kept whole so the journal window has one owner. */
    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth")
    private suspend fun build() {
        val inventoryId = active.id
        if (inventoryId == null) {
            reset()
            return
        }
        val previous = _state.value
        val builtFor =
            withContext(dispatcher) {
                journal = IndexJournal()
                _state.value = IndexState.Loading(0)
                generation
            }
        // Two plain maps, not a Snapshot per item: a copy of both maps per item is quadratic, and at the cap of
        // 5000 that is millions of insertions on the one writer of 5.1. One Snapshot is built at the swap.
        val freshById = mutableMapOf<String, IndexEntry>()
        val freshByTag = mutableMapOf<String, IndexEntry>()
        var cursor: String? = null
        var pages = 0
        var capped = false
        while (true) {
            val page = api.call { items.listItems(inventoryId, limit = PAGE_LIMIT.toLong(), cursor = cursor) }
            when (page) {
                is ApiResult.Err -> {
                    val error = page.error
                    if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                        active.reportGone(inventoryId)
                    }
                    // Scanning continues from the snapshot that is already published (11.3).
                    withContext(dispatcher) {
                        journal = null
                        if (!stale(builtFor, inventoryId)) _state.value = previous
                    }
                    return
                }

                is ApiResult.Ok -> {
                    pages += 1
                    for (item in page.value.items) {
                        if (freshById.size >= maxItems) {
                            capped = true
                            break
                        }
                        applyInto(freshByTag, freshById, item)
                    }
                    val moved =
                        withContext(dispatcher) {
                            val gone = stale(builtFor, inventoryId)
                            if (!gone) _state.value = IndexState.Loading(pages)
                            gone
                        }
                    cursor = page.value.nextCursor
                    // A switch or a sign-out landed: stop paging an inventory nothing will publish.
                    if (moved || capped || cursor == null) break
                }
            }
        }
        withContext(dispatcher) {
            // The world can move while a build pages: a switch clears the index and selects another inventory
            // (6.2), a sign-out clears it and the account is gone (11.4). Either way this build's pages belong
            // to a world nobody is looking at, and publishing them would answer a scan from the wrong inventory
            // or bring a signed-out account's names back.
            if (stale(builtFor, inventoryId)) {
                journal = null
                return@withContext
            }
            for (op in journal?.drain().orEmpty()) {
                when (op) {
                    is IndexJournal.Op.Apply -> applyInto(freshByTag, freshById, op.item)
                    is IndexJournal.Op.Remove -> removeInto(freshByTag, freshById, op.itemId)
                }
            }
            journal = null
            snapshot.value = Snapshot(byTag = freshByTag.toMap(), byId = freshById.toMap())
            val builtAt = clock.now()
            val count = freshById.size
            _state.value = if (capped) IndexState.Partial(builtAt, count) else IndexState.Ready(builtAt, count)
            _warning.value =
                if (debug && count > WARN_ABOVE) {
                    "tag index holds $count items; scanning stays correct but the index is large"
                } else {
                    null
                }
        }
    }

    /**
     * The one write rule of the index, against mutable maps: an older body is a no-op, a trashed body is a
     * removal, and a tag the item lost stops pointing at it. [applying] wraps it for the single-item
     * write-through of [apply]; the rebuild replays a whole listing through it without a map copy per item.
     */
    private fun applyInto(
        byTag: MutableMap<String, IndexEntry>,
        byId: MutableMap<String, IndexEntry>,
        item: ItemDto,
    ) {
        val current = byId[item.id]
        if (current != null && current.updatedAt > item.updatedAt) return
        if (item.deletedAt != null) {
            removeInto(byTag, byId, item.id)
            return
        }
        val entry =
            IndexEntry(
                itemId = item.id,
                name = item.name,
                parentId = item.parentId,
                thumbUrl = item.image?.thumbUrl,
                childCount = item.childCount.toInt(),
                tags = item.tags,
                updatedAt = item.updatedAt,
                number = item.number,
            )
        // `lookupKeys`, not `tags`: an item's NUMBER resolves to it exactly as a tag does (API section 9), so
        // it is a key of this map too. Keying on tags alone left a scanned or typed `000-042` with no local
        // guess at all, and a number the item lost still pointing at it.
        current?.lookupKeys?.forEach { old ->
            if (old !in entry.lookupKeys && byTag[old]?.itemId == item.id) byTag.remove(old)
        }
        entry.lookupKeys.forEach { key -> byTag[key] = entry }
        byId[item.id] = entry
    }

    private fun removeInto(
        byTag: MutableMap<String, IndexEntry>,
        byId: MutableMap<String, IndexEntry>,
        itemId: String,
    ) {
        val current = byId.remove(itemId) ?: return
        current.lookupKeys.forEach { key -> if (byTag[key]?.itemId == itemId) byTag.remove(key) }
    }

    private fun Snapshot.applying(item: ItemDto): Snapshot {
        val current = byId[item.id]
        if (current != null && current.updatedAt > item.updatedAt) return this
        if (item.deletedAt != null) return removing(item.id)
        val tags = byTag.toMutableMap()
        val ids = byId.toMutableMap()
        applyInto(tags, ids, item)
        return Snapshot(byTag = tags, byId = ids)
    }

    private fun Snapshot.removing(itemId: String): Snapshot {
        if (itemId !in byId) return this
        val tags = byTag.toMutableMap()
        val ids = byId.toMutableMap()
        removeInto(tags, ids, itemId)
        return Snapshot(byTag = tags, byId = ids)
    }

    /** [rootId] plus every entry reachable downwards through `parentId`, bounded by [MAX_DEPTH]. */
    private fun subtreeIds(
        from: Snapshot,
        rootId: String,
    ): Set<String> {
        val out = linkedSetOf(rootId)
        var frontier = setOf(rootId)
        var hops = 0
        while (frontier.isNotEmpty() && hops < MAX_DEPTH) {
            frontier =
                from.byId.values
                    .filter { it.parentId in frontier && it.itemId !in out }
                    .map { it.itemId }
                    .toSet()
            out += frontier
            hops += 1
        }
        return out
    }

    companion object {
        const val MAX_ITEMS = 5_000
        const val WARN_ABOVE = 2_000
        const val PAGE_LIMIT = 1_000
        const val MAX_DEPTH = 64
        val REBUILD_DEBOUNCE = 5.seconds
    }
}
