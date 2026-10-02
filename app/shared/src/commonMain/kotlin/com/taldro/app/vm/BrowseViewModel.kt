package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.job.ControllerFactory
import com.taldro.app.job.RefusalReason
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.HomeSort
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.AutoPrintState
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.screens.numberHint
import com.taldro.app.ui.text.NUMBERS_EXHAUSTED_MESSAGE
import com.taldro.app.ui.text.numberRetiredMessage
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What a query is matched against (redesign spec 3.3). `ThisLevel` sends `parent` AND `q` in one request — a
 * server capability (`api/src/items/handlers.rs`: the two predicates compose) that the client never used before
 * step 2 gave `ItemRepository` a `searchIn`. `Everywhere` drops the parent.
 *
 * It steers the SEARCH and nothing else: with a blank query a Place always shows its own level, because a flat
 * listing of the whole inventory is Home's screen, not this one. The scope row says so in words.
 */
enum class BrowseScope { ThisLevel, Everywhere }

/**
 * Client-side over the pages that are loaded, because `list_items` is `order by id` over UUIDv7 and the API
 * offers no sort key. [AsAdded] is the server's own order and therefore the only one that does not rewrite
 * itself as pages land — which is why it is the default.
 */
enum class BrowseSort(
    val label: String,
) {
    AsAdded("As added"),
    NameAZ("Name A–Z"),
    RecentlyChanged("Recently changed"),

    // Home's two (#167) and the web's `ListPage` options, in the web's order (parity #7).
    Number("Number"),
    Quantity("Quantity"),
    ;

    fun next(): BrowseSort = entries[(ordinal + 1) % entries.size]
}

/** Cards is the default inside a Place: the owner's answer to spec 9.4 is that most items have photographs. */
enum class BrowseView { Cards, Rows }

/** The two pickers of spec 4.7. At most one is set; both come from the route. */
sealed interface PickMode {
    /** `Item › Move…` or the sheet's *Put in box…*: `itemId` is the item being moved. */
    data class MoveTarget(
        val itemId: String,
    ) : PickMode

    /** The sheet's *Attach to an existing item…*: `tag` is the scanned tag being linked. */
    data class AttachTarget(
        val tag: String,
    ) : PickMode

    /**
     * The label pick (spec "Printing"). The one MULTIPLE pick in the app: the other two choose a target and
     * this one collects things, so it keeps its own set rather than reusing [PickSelection], which holds one.
     */
    data object Labels : PickMode
}

sealed interface PickSelection {
    data object None : PickSelection

    /** The pinned **Top level** row (`parent_id: null`); MoveTarget only. */
    data object Root : PickSelection

    data class Target(
        val id: String,
    ) : PickSelection
}

data class BrowseRow(
    val item: ItemDto,
    /**
     * The item has children, so the CARD composes its "7 inside" count control (3.3). It is not "can this be
     * entered": every ROW composes an enter target, `child_count` zero included, because an empty box used to
     * be the one thing in the app with no door into it (§5).
     */
    val hasChildren: Boolean,
    val disabled: Boolean,
    val selected: Boolean,
)

data class BrowseUiState(
    val parentId: String? = null,
    val pickMode: PickMode? = null,
    val inventoryName: String = "",
    val query: String = "",
    val scope: BrowseScope = BrowseScope.ThisLevel,
    val sort: BrowseSort = BrowseSort.AsAdded,
    val view: BrowseView = BrowseView.Cards,
    /** Ancestors of the level box, root first, then the box itself; empty at the root level. */
    val crumbs: List<PathEntry> = emptyList(),
    /** The place itself — its photo and its name for the identity row. Null at the root level, and until it lands. */
    val levelItem: ItemDto? = null,
    val rows: List<BrowseRow> = emptyList(),
    /** A further page exists: the sentinel and **Load more** are composed and the terminator is not. */
    val morePages: Boolean = false,
    /** A **Load more** or a sentinel fetch is in flight; the first page's fetch is [loading]. */
    val loadingMore: Boolean = false,
    /** A fetch is in flight while the current content renders (the hairline of 6.3). */
    val loading: Boolean = false,
    val selection: PickSelection = PickSelection.None,
    /** Labels mode: every row tapped so far, in the order it was tapped. */
    val labelPicks: List<String> = emptyList(),
    /** What **Move here** / **Attach here** would target: the selection, else the open level, else "Top level". */
    val targetName: String? = null,
    /** MoveTarget: the item being moved, from ItemCache or one GET; the bar is enabled once it is here. */
    val movedItem: ItemDto? = null,
    /** A write is in flight (a pick, a create). */
    val busy: Boolean = false,
    /** 4.7: the **New item** panel is open, holding [createName] instead of the search field. */
    val creating: Boolean = false,
    val createName: String = "",
    /**
     * The optional number **New item here** starts with (API section 9). Empty leaves `number` ABSENT, so an
     * `auto` inventory's counter decides — the owner's "every item added gets a number". This panel creates
     * INSIDE a box, which is where most things are added, so leaving it out would have made the number a
     * Home-only affordance.
     */
    val createNumber: String = "",
    val numbering: Numbering = Numbering.AUTO,
    val nextNumber: Int = 0,
    val error: TaldroError? = null,
    val canEdit: Boolean = false,
) {
    val searching: Boolean get() = query.isNotBlank()

    /** 4.7: the create control is hidden for viewers and while a pick is running. */
    val canShowCreate: Boolean get() = canEdit && pickMode == null

    val canCreate: Boolean get() = creating && canEdit && !busy && createName.isNotBlank()

    /** What an empty **Number** box will do here, or null once something has been typed. */
    val createNumberHint: String? get() = numberHint(createNumber, numbering, nextNumber)

    /** The name at h2 in the identity row: the place, the crumb that named it, or the inventory at the root. */
    val levelName: String get() = levelItem?.name ?: crumbs.lastOrNull()?.name ?: inventoryName

    val boxCount: Int get() = rows.count { it.hasChildren }

    /**
     * "12 things · 3 of them are boxes", counted over what is LOADED — "so far" while a page is still out, so
     * the line never claims to be a total it cannot know (the locate line's honesty rule, §4.3, applied to a count).
     *
     * NULL in the two states where a count would be a lie or an echo, and the identity row then composes the
     * place's name alone:
     *  - while a SEARCH is running, `rows` is the RESULT SET and not the level. The header names where you
     *    ARE, and typing a query does not move you: "1 thing" over a place holding four of them is simply
     *    false, and the terminator below already reports the match count in its own words.
     *  - when the level is EMPTY, the `EmptyState` panel directly beneath says "Nothing is in here yet" in
     *    much bigger type. "0 things · none of them are boxes" above it is that same fact, said worse.
     */
    val contentsLine: String?
        get() {
            if (searching || rows.isEmpty()) return null
            val things = if (rows.size == 1) "1 thing" else "${rows.size} things"
            val head = if (morePages) "$things so far" else things
            // A single thing is "it", never "them": the plural branch rendered "1 thing · 1 of them is a box".
            val boxes =
                if (rows.size == 1) {
                    if (boxCount == 1) "it is a box" else "it is not a box"
                } else {
                    when (boxCount) {
                        0 -> "none of them are boxes"
                        1 -> "1 of them is a box"
                        else -> "$boxCount of them are boxes"
                    }
                }
            return "$head · $boxes"
        }

    /**
     * The honest terminator, composed only once the listing is exhausted. A dead-end "First 50 matches" footer
     * is what this replaces: the pages are real now.
     */
    val terminator: String?
        get() {
            if (morePages || loading) return null
            val count = rows.size
            if (count == 0) return null
            val noun =
                when {
                    searching && count == 1 -> "match"
                    searching -> "matches"
                    count == 1 -> "thing"
                    else -> "things"
                }
            return "$count $noun. That's all of them."
        }

    /**
     * **Everything** is selected but nothing is typed, so the list below is still this level: the scope steers
     * the search, and a flat listing of the whole inventory is Home's screen. Said in words rather than leaving
     * a selected control over a list that plainly contradicts it.
     */
    val scopeCaveat: String?
        get() = if (scope == BrowseScope.Everywhere && !searching) "Type to search the whole inventory." else null

    /**
     * Spec 3.1's cap caveat, and NOT a permanent apology line: a client-side sort only misrepresents the
     * listing while there is a page it has not seen.
     */
    val sortCaveat: String?
        get() =
            if (sort == BrowseSort.AsAdded || !morePages) null else "Sorting applies to the ${rows.size} items loaded."

    val canPickHere: Boolean
        get() =
            !busy &&
                when (pickMode) {
                    null -> false
                    is PickMode.MoveTarget -> movedItem != null
                    is PickMode.AttachTarget -> selection is PickSelection.Target || parentId != null
                    // Nothing picked is an empty sheet, and a control that prints one is a control that lies.
                    PickMode.Labels -> labelPicks.isNotEmpty()
                }
}

/** What the screen turns into Navigator calls. The view model never holds a Navigator. */
sealed interface BrowseEvent {
    data class OpenItem(
        val id: String,
    ) : BrowseEvent

    data class EnterLevel(
        val route: BrowseRoute,
    ) : BrowseEvent

    /** The level to pop back to, pick mode included: a picker's levels are `BrowseRoute(parentId, pickMoveOf = …)`. */
    data class PopToLevel(
        val route: BrowseRoute,
    ) : BrowseEvent

    data object PopBack : BrowseEvent

    /**
     * The root crumb of an ordinary Browse level: Home IS the top level now that `scan.browse` has retired, so
     * "the root" is `ScanRoute` and not a `BrowseRoute(parentId = null)` entry. Nothing pushes the latter any
     * more — Home and Item both push `BrowseRoute(parentId = <box>)` — and type-safe Navigation matches a route
     * by ALL of its arguments, so popping to it found nothing and the tap did nothing at all.
     */
    data object PopToHome : BrowseEvent

    /**
     * The pick is over: leave **every** picker level it pushed, not just this one. `enter()` keeps the picker
     * below alive, so one `PopBack` after a **Move here** two levels down left a live second picker holding a
     * pre-move `movedItem` — see `Navigator.popPickers`.
     */
    data object PopPickers : BrowseEvent

    /** **Scan things into this** started a Stow session: the panel lives on `ScanRoute`, so pop to it. */
    data object PopToScan : BrowseEvent

    /** The label pick is over: open the sheet for what was picked (spec "Printing"). */
    data class PrintLabels(
        val ids: List<String>,
    ) : BrowseEvent
}

/**
 * One Place — one `BrowseRoute` back-stack entry (spec 4.7, redesign spec 3.3). Levels and search render from
 * cursor-paged `ItemRepository` listings; the crumbs and the identity row come from the level box; the pickers
 * perform a `MoveController` or `LinkTagController` row through the pipeline and pop back when the row is `Done`.
 *
 * Trash is NOT here any more. It was a segmented tab on this screen that was not composed at all during a pick,
 * and it is its own route now (redesign spec 3.6); step 7's `TrashViewModel` owns the listing, restore, purge
 * and "Empty the trash".
 */
@Suppress("LongParameterList", "TooManyFunctions")
@OptIn(FlowPreview::class)
class BrowseViewModel(
    val route: BrowseRoute,
    private val items: ItemRepository,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
    private val pipeline: ScanPipeline,
    private val controllers: ControllerFactory,
    private val tape: Tape,
    /** Null in hand-built test fixtures: no switch, no print after the save. */
    private val autoPrint: AutoPrint? = null,
) : ViewModel() {
    private val pickMode: PickMode? =
        when {
            route.pickMoveOf != null -> PickMode.MoveTarget(route.pickMoveOf)
            route.pickAttachTag != null -> PickMode.AttachTarget(route.pickAttachTag)
            route.pickLabels -> PickMode.Labels
            else -> null
        }

    private val _state =
        MutableStateFlow(
            BrowseUiState(
                parentId = route.parentId,
                pickMode = pickMode,
                inventoryName =
                    active.current.value
                        ?.name
                        .orEmpty(),
                canEdit =
                    active.current.value
                        ?.role()
                        ?.canEdit == true,
                numbering = active.current.value?.numbering ?: Numbering.AUTO,
                nextNumber = active.current.value?.nextNumber ?: 0,
                // A picker is a list you choose from, not a gallery: rows are denser and carry the selection
                // highlight the pick mode draws. Cards are the default only outside a pick.
                view = if (pickMode == null) BrowseView.Cards else BrowseView.Rows,
            ),
        )
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BrowseEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowseEvent> = _events.asSharedFlow()

    private val query = MutableStateFlow("")

    /** Accumulated pages of one listing, with the cursor that would fetch the next one. */
    private class Listing(
        val items: List<ItemDto>,
        val cursor: String?,
    )

    /** The level: the ListCache copy first (6.3), replaced by the fetched first page, then grown by `loadMore`. */
    private var level: Listing? = null

    /** Results of the last debounced search; null when no search is showing. */
    private var results: Listing? = null

    private var levelLoading = false
    private var searchLoading = false
    private var pagingLoading = false

    /**
     * A keystroke has changed the query and its response has not landed. It is not [searchLoading]: that only
     * covers the request itself, and the 250 ms debounce before it is exactly the window in which the screen
     * used to blank. Cleared by the response, by a blank query, and by a scope change that starts a new search.
     */
    private var searchPending = false

    /**
     * Which listing the screen is currently asking for. Bumped by every query, scope change and retry, and
     * captured by each fetch: a response whose generation is stale is DROPPED rather than applied.
     *
     * `collectLatest` on the debounce cancels one in-flight search when the next keystroke arrives, and that is
     * all it can do — [setScope] and [retry] start their own searches outside that collector, so nothing
     * cancelled the request they raced. **Search everywhere** over a slow level search therefore showed the
     * level's answer under the Everywhere chip, and a **Load more** taken before a scope switch appended the
     * previous listing's page two to the new one.
     */
    private var generation = 0

    /** Starts a new listing; every fetch below compares what it captured against this. */
    private fun newGeneration(): Int = ++generation

    init {
        loadLevel()
        loadPlace()
        loadMovedItem()
        viewModelScope.launch {
            // No `distinctUntilChanged` after the debounce. `query` is a StateFlow, which already conflates a
            // repeat of the value it holds, so upstream it would be a deprecated no-op; downstream it is worse
            // than useless. A create resets the query to "" and the user may type the same term again inside
            // one 250 ms window: the debounce then emits that term alone, and a `distinctUntilChanged` after it
            // — comparing against the term the pre-create search used — would swallow it and leave the stale
            // page on screen (`a_create_while_searching_resets_the_search_so_the_same_term_searches_again`).
            // The debounce alone still collapses a burst of typing into one search.
            query.debounce(SEARCH_DEBOUNCE_MS).collectLatest { q ->
                if (q.isBlank()) render() else search(q)
            }
        }
        viewModelScope.launch {
            active.current.collect { inv ->
                _state.update {
                    it.copy(
                        inventoryName = inv?.name.orEmpty(),
                        canEdit = inv?.role()?.canEdit == true,
                        numbering = inv?.numbering ?: Numbering.AUTO,
                        nextNumber = inv?.nextNumber ?: 0,
                    )
                }
            }
        }
    }

    /**
     * Records scan-to-pick selections (section 4) for as long as the caller keeps this running.
     *
     * Deliberately **not** started from `init`. `pipeline.navigation` is a `SharedFlow`, so every live collector
     * receives every `PickedInBrowse`, and `enter()` leaves the picker it came from alive on the back stack: an
     * init-time collector let a scan two levels deep set `selection` on both entries, and the covered one then
     * offered **Move here — <item>** for a target that appeared in neither its list nor its highlight. The
     * screen owns the subscription instead and holds it only while its back-stack entry is RESUMED, so exactly
     * one picker records a pick. A `ScanContext` gate cannot do the same job: the Browse context is built from
     * `pickMoveOf` / `pickAttachTag` alone and names no level, so both entries of one pick share it.
     */
    suspend fun collectPicks() {
        if (pickMode == null) return
        pipeline.navigation.filterIsInstance<ScanEffect.PickedInBrowse>().collect { picked ->
            picked.itemId?.let(::pickFromScan)
        }
    }

    // --- loading ---

    // `Job`, so `create()` can join the reload it starts. The `lists.peek` prelude, `levelLoading` and `render()`
    // stay outside the launch: an expression body would move the cache peek inside the coroutine and change when
    // the cached page first renders, which `a_stale_cached_level_renders_before_the_refetch_lands` asserts.
    private fun loadLevel(): Job {
        lists.peek<ItemsPage>(ListKeys.children(route.parentId))?.let {
            level = Listing(it.value.items, it.value.nextCursor)
        }
        levelLoading = true
        render()
        return viewModelScope.launch {
            when (val r = items.children(route.parentId, LEVEL_LIMIT)) {
                is ApiResult.Ok -> {
                    level = Listing(r.value.items, r.value.nextCursor)
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
            levelLoading = false
            render()
        }
    }

    /**
     * The identity row and the crumbs, both off the level box. `ItemCache` holds `ItemDto`, which carries no
     * `path` (task 6), so the built crumb list is memoised in `ListCache` under [pathKey] instead: the key shares
     * the `children:` prefix, so 6.4's `ListCache.invalidate("children:")` drops it and `ListKeys.ttlOf` gives it
     * the same 30 s staleness bound as the level page it belongs to.
     *
     * The box's own `ItemDto` — the photo and the name the identity row draws — comes from the cache when it is
     * warm, and the memo is still enough on its own: with no cached item the row falls back to the last crumb's
     * name and draws the reserved photo box empty, rather than spending a GET on a header.
     */
    private fun loadPlace() {
        val id = route.parentId ?: return
        cache.get(id)?.let { item -> _state.update { it.copy(levelItem = item) } }
        val memo = lists.peek<List<PathEntry>>(pathKey(id))?.takeUnless { it.stale }
        if (memo != null) {
            _state.update { it.copy(crumbs = memo.value) }
            render()
            return
        }
        viewModelScope.launch {
            when (val r = items.get(id)) {
                is ApiResult.Ok -> {
                    val crumbs = r.value.path + PathEntry(id = r.value.id, name = r.value.name)
                    lists.put(pathKey(id), crumbs)
                    _state.update { it.copy(crumbs = crumbs, levelItem = r.value.toItem()) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = it.error ?: r.error) }
            }
            render()
        }
    }

    private fun loadMovedItem() {
        val mode = pickMode as? PickMode.MoveTarget ?: return
        val cached = cache.get(mode.itemId)
        if (cached != null) {
            _state.update { it.copy(movedItem = cached) }
            return
        }
        viewModelScope.launch {
            // `get` answers an ItemDetail (ItemDto + path); the picker only needs the ItemDto (task 6).
            when (val r = items.get(mode.itemId)) {
                is ApiResult.Ok -> _state.update { it.copy(movedItem = r.value.toItem()) }
                is ApiResult.Err -> _state.update { it.copy(error = it.error ?: r.error) }
            }
        }
    }

    /**
     * One page of `q`. `ThisLevel` sends `parent` and `q` together — the request the client never made — so a
     * search inside a box answers with what is inside THAT box; `Everywhere` drops the parent and searches the
     * whole inventory.
     */
    private suspend fun search(q: String) {
        val gen = generation
        searchLoading = true
        render()
        try {
            val r =
                if (_state.value.scope == BrowseScope.ThisLevel) {
                    items.searchIn(route.parentId, q, SEARCH_LIMIT)
                } else {
                    items.search(q, SEARCH_LIMIT)
                }
            // The race this drops: a slow ThisLevel search still in flight when **Search everywhere** starts its
            // own. Without the guard the loser landed last and overwrote the answer the user is looking at.
            if (gen != generation) return
            when (r) {
                is ApiResult.Ok -> {
                    results = Listing(r.value.items, r.value.nextCursor)
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
        } finally {
            // Only the current listing owns the flags. A cancelled or superseded search that cleared them would
            // hand the screen back to the empty branch while the request that replaced it is still out.
            if (gen == generation) {
                searchLoading = false
                searchPending = false
                render()
            }
        }
    }

    /**
     * The next page of whichever listing is showing — the sentinel's and **Load more**'s one entry point. Both
     * are composed, and both call this: a sentinel that only fires on scroll is unreachable without a pointer,
     * which is the web's own rule.
     *
     * Guarded on `pagingLoading` rather than on `busy`: the sentinel fires on every relayout while the footer is
     * on screen, so without it one flick queued a dozen identical requests for the same cursor.
     */
    fun loadMore() {
        val st = _state.value
        if (pagingLoading || st.loading || !st.morePages) return
        val searching = st.searching
        val cursor = (if (searching) results else level)?.cursor ?: return
        val gen = generation
        pagingLoading = true
        render()
        viewModelScope.launch {
            val r =
                when {
                    !searching -> items.children(route.parentId, LEVEL_LIMIT, cursor)
                    st.scope == BrowseScope.ThisLevel -> items.searchIn(route.parentId, st.query, SEARCH_LIMIT, cursor)
                    else -> items.search(st.query, SEARCH_LIMIT, cursor)
                }
            // A page belongs to the listing that asked for it. **Load more** on a level search followed by
            // **Search everywhere** used to append that first listing's page two to the Everywhere results.
            if (gen != generation) {
                pagingLoading = false
                return@launch
            }
            when (r) {
                is ApiResult.Ok -> {
                    val seen = (if (searching) results else level)?.items.orEmpty()
                    val grown = Listing(seen + r.value.items, r.value.nextCursor)
                    if (searching) results = grown else level = grown
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
            pagingLoading = false
            render()
        }
    }

    private fun render() {
        _state.update { st ->
            // `results ?: level` and not `results`: between a keystroke and the response 250 ms later there is no
            // result set yet, and rendering the empty one blanked a full level and composed "No matches" under
            // it on the FIRST character typed — an answer to a question the app had not asked yet. The rows the
            // user was already looking at stay until the new ones land, and [searchPending] keeps the listing
            // marked loading throughout, so nothing below it claims those rows are matches.
            val listing = if (st.searching) results ?: level else level
            val rows = sorted(listing?.items.orEmpty(), st.sort).map { row(it, st.selection) }
            val settling = st.searching && results == null
            st.copy(
                rows = rows,
                morePages = !settling && listing?.cursor != null,
                loading = levelLoading || searchLoading || searchPending,
                loadingMore = pagingLoading,
                targetName = targetName(st, rows),
            )
        }
    }

    /**
     * Client-side, over the loaded pages, and stable: `sortedBy` is a stable sort, so two items that compare
     * equal keep the server's `order by id` between them rather than shuffling on every re-render.
     */
    private fun sorted(
        items: List<ItemDto>,
        sort: BrowseSort,
    ): List<ItemDto> =
        when (sort) {
            BrowseSort.AsAdded -> items
            // One comparator per key for both lists: Home's `sorted` is where each order is decided and pinned.
            BrowseSort.NameAZ -> sorted(items, HomeSort.NAME)
            BrowseSort.RecentlyChanged -> sorted(items, HomeSort.CHANGED)
            BrowseSort.Number -> sorted(items, HomeSort.NUMBER)
            BrowseSort.Quantity -> sorted(items, HomeSort.QUANTITY)
        }

    private fun row(
        item: ItemDto,
        selection: PickSelection,
    ): BrowseRow {
        val mode = pickMode
        val disabled =
            mode is PickMode.MoveTarget &&
                (item.id == mode.itemId || index.isDescendant(item.id, ofId = mode.itemId))
        return BrowseRow(
            item = item,
            hasChildren = item.childCount > 0,
            disabled = disabled,
            selected =
                if (mode is PickMode.Labels) {
                    item.id in _state.value.labelPicks
                } else {
                    selection == PickSelection.Target(item.id)
                },
        )
    }

    private fun targetName(
        st: BrowseUiState,
        rows: List<BrowseRow>,
    ): String? {
        if (pickMode == null) return null
        return when (val s = st.selection) {
            is PickSelection.Target ->
                rows.firstOrNull { it.item.id == s.id }?.item?.name
                    ?: cache.get(s.id)?.name
                    ?: index.byId(s.id)?.name
                    ?: s.id
            PickSelection.Root -> TOP_LEVEL
            PickSelection.None -> st.crumbs.lastOrNull()?.name ?: TOP_LEVEL
        }
    }

    // --- the level's controls ---

    fun setQuery(q: String) {
        newGeneration()
        _state.update { it.copy(query = q) }
        query.value = q
        if (q.isBlank()) {
            results = null
            searchPending = false
        } else {
            // From the keystroke, not from the request 250 ms later: the debounce window is the gap the empty
            // panel used to fill.
            searchPending = true
        }
        render()
    }

    /**
     * The scope row, and the **Search everywhere** chip beside the field, which is the same decision taken from
     * the other end. A change re-runs the search at once rather than waiting out the debounce: the user has
     * already typed the term and is answering a question about it.
     */
    fun setScope(scope: BrowseScope) {
        if (_state.value.scope == scope) return
        newGeneration()
        _state.update { it.copy(scope = scope) }
        results = null
        val q = _state.value.query
        if (q.isBlank()) {
            searchPending = false
            render()
        } else {
            searchPending = true
            viewModelScope.launch { search(q) }
        }
    }

    /** One 34 dp target cycling the three orders, because three radio buttons for three orders is a bar of its own. */
    fun cycleSort() {
        _state.update { it.copy(sort = it.sort.next()) }
        render()
    }

    fun toggleView() {
        _state.update {
            it.copy(view = if (it.view == BrowseView.Cards) BrowseView.Rows else BrowseView.Cards)
        }
    }

    fun retry() {
        newGeneration()
        _state.update { it.copy(error = null) }
        val st = _state.value
        if (st.searching) {
            searchPending = true
            viewModelScope.launch { search(st.query) }
        } else {
            loadLevel()
            loadPlace()
            loadMovedItem()
        }
    }

    /** Row or card body outside a pick mode: push the item; Back returns to this level. */
    fun open(id: String) {
        _events.tryEmit(BrowseEvent.OpenItem(id))
    }

    /** The enter target: one level down, keeping the pick mode so a nested box can be picked. */
    fun enter(id: String) {
        _events.tryEmit(
            BrowseEvent.EnterLevel(
                BrowseRoute(
                    parentId = id,
                    pickMoveOf = route.pickMoveOf,
                    pickAttachTag = route.pickAttachTag,
                    pickLabels = route.pickLabels,
                ),
            ),
        )
    }

    /**
     * The back target at the start of the back bar, and system Back: one level, the entry below this one. The
     * separate **Up** button is retired — the crumb above the current one is Up, and a trail plus an Up button
     * is two controls for one idea (redesign spec 3.3).
     */
    fun up() {
        _events.tryEmit(BrowseEvent.PopBack)
    }

    /**
     * A crumb pops to the level that shows it, in this entry's pick mode; the crumb of the open level is a no-op.
     * `null` is the root.
     *
     * The root crumb of an ORDINARY level leaves Browse altogether (see [BrowseEvent.PopToHome]): Home is the top
     * level, and `BrowseRoute(parentId = null)` is no longer an entry anybody pushes. A PICKER keeps popping to
     * its own root, because `BrowseRoute(null, pickMoveOf = …)` is exactly what 4.7 pushes when a pick starts at
     * the top level, and that entry IS on the stack.
     */
    fun crumb(id: String?) {
        if (id == route.parentId) return
        if (id == null && pickMode == null) {
            _events.tryEmit(BrowseEvent.PopToHome)
            return
        }
        _events.tryEmit(
            BrowseEvent.PopToLevel(
                BrowseRoute(parentId = id, pickMoveOf = route.pickMoveOf, pickAttachTag = route.pickAttachTag),
            ),
        )
    }

    /**
     * **Scan things into this** (redesign spec 3.3): the strongest workflow in the app, reachable before this
     * only from a text button near the bottom of `Item`'s scroll. The Stow panel is composed inside
     * `ScanRoute` — `ScanMachine` reads `host == ScanHost.Scan` as "the Stow panel is on screen" — so the
     * session is started and this entry pops to it, in that order, exactly as `Item › Put things in this` does.
     *
     * At the root level there is no box to stow into, so the control is not composed and this is a no-op.
     */
    fun stowIntoLevel() {
        val st = _state.value
        if (!st.canEdit || st.pickMode != null) return
        val id = route.parentId ?: return
        val crumbs = st.crumbs.dropLast(1)
        pipeline.input(ScanInput.StowIntoItem(BoxRef(id, st.levelName, crumbs)))
        _events.tryEmit(BrowseEvent.PopToScan)
    }

    // --- pick modes ---

    /** Labels mode: a tap adds the row to the sheet, a second tap takes it off again. */
    fun toggleLabelPick(id: String) {
        if (pickMode !is PickMode.Labels) return
        _state.update {
            val picks = if (id in it.labelPicks) it.labelPicks - id else it.labelPicks + id
            it.copy(labelPicks = picks)
        }
        render()
    }

    /** Re-opens this level as a label pick; the levels below it are pushed by [enter] as any picker's are. */
    fun startLabelPick() {
        _events.tryEmit(BrowseEvent.EnterLevel(route.copy(pickLabels = true)))
    }

    /** Row body in a pick mode: select (or clear) the target instead of opening it. Disabled rows are inert. */
    fun select(id: String) {
        if (pickMode == null) return
        if (_state.value.rows.any { it.item.id == id && it.disabled }) return
        _state.update {
            val target = PickSelection.Target(id)
            it.copy(selection = if (it.selection == target) PickSelection.None else target)
        }
        render()
    }

    fun selectRoot() {
        if (pickMode !is PickMode.MoveTarget) return
        _state.update {
            it.copy(selection = if (it.selection == PickSelection.Root) PickSelection.None else PickSelection.Root)
        }
        render()
    }

    /**
     * A `Here` scanned while this picker is on top (section 4). `ScanPipeline.pick` has already applied the
     * moved-item / descendant guard of 4.7 and played the haptic — `RESOLVED` for the pick it emits, `NEUTRAL`
     * for everything it refuses — so this only records the selection. Playing one here would double the pulse.
     */
    private fun pickFromScan(itemId: String) {
        if (pickMode == null) return
        _state.update { it.copy(selection = PickSelection.Target(itemId)) }
        render()
    }

    fun cancelPick() {
        _events.tryEmit(BrowseEvent.PopBack)
    }

    /**
     * **Move here** / **Attach here** for the selection, or with nothing selected for the open level
     * (root → null). Performs one controller row through the pipeline and pops back once the Tape reports it
     * `Done`; a refusal or failure stays on the picker with the error in the thumb zone. Nothing is handed
     * back: `Item` refreshes on return (4.5).
     */
    @Suppress("CyclomaticComplexMethod")
    fun pickHere() {
        val mode = pickMode ?: return
        val st = _state.value
        if (!st.canPickHere) return
        // The label pick writes nothing: it collects ids and the sheet screen mints their tags, so it takes
        // neither a controller nor a Tape row and leaves through its own event.
        if (mode is PickMode.Labels) {
            _events.tryEmit(BrowseEvent.PrintLabels(st.labelPicks))
            return
        }
        val inventory = active.current.value ?: return
        val target: String? =
            when (val s = st.selection) {
                is PickSelection.Target -> s.id
                PickSelection.Root -> null
                PickSelection.None -> route.parentId
            }
        val (ref: JobRef, resolution: Resolution) =
            when (mode) {
                is PickMode.MoveTarget -> {
                    // No fresh scan: the controller reads the previous parent from a Here built from the
                    // moved item itself.
                    val moved = st.movedItem ?: return
                    val here =
                        Resolution.Here(
                            tag = moved.tags.firstOrNull().orEmpty(),
                            item = moved,
                            inventory = inventory,
                            elsewhere = emptyList(),
                        )
                    JobRef.Move(mode.itemId, target) to here
                }
                is PickMode.AttachTarget -> JobRef.Link(target ?: return) to Resolution.Unknown(mode.tag)
                // Returned above; `when` over a sealed interface has to be exhaustive all the same.
                PickMode.Labels -> return
            }
        val before =
            tape.rows.value
                .map { it.id }
                .toSet()
        _state.update { it.copy(busy = true, error = null) }
        pipeline.perform(controllers.from(ref), resolution)
        viewModelScope.launch {
            val row = awaitPick(ref, before)
            _state.update { it.copy(busy = false) }
            when (val status = row?.status) {
                // `PopPickers`, not `PopBack`: the item has moved, so every picker entry of this pick now holds
                // a `movedItem` loaded before the move, and the one `enter()` left below this entry would offer
                // a live **Move here** whose "already there" guard compares the old parent (see `PopPickers`).
                RowStatus.Done -> _events.tryEmit(BrowseEvent.PopPickers)
                is RowStatus.Refused ->
                    when (val reason = status.reason) {
                        RefusalReason.AlreadyThere -> _events.tryEmit(BrowseEvent.PopPickers)
                        else -> _state.update { it.copy(error = refusalError(reason, mode)) }
                    }
                is RowStatus.Failed -> _state.update { it.copy(error = status.error) }
                else -> Unit
            }
        }
    }

    /**
     * Waits for the row [pickHere] just started and answers it — or answers `null` when that row is **removed**
     * before it settles, which is the pick's second terminal case and not an outcome to report.
     *
     * Waiting for a matching non-`Pending` row alone had no terminal case at all: `Session` pairs
     * `ScanPipeline.reset()` with `Tape.clear()` (11.4), and `clear()` drops the row rather than finishing it,
     * so the wait parked forever with `busy` true — **Move here**, the create panel and **New item** all
     * disabled for the life of the entry, Cancel the only way off the screen. Once the row has been seen it is
     * followed by id, so "it is gone" is a fact this can observe rather than a timeout it has to guess at.
     */
    private suspend fun awaitPick(
        ref: JobRef,
        before: Set<RowId>,
    ): TapeRow? {
        var watched: RowId? = null
        return tape.rows
            .mapNotNull { rows ->
                val id = watched
                if (id == null) {
                    val started = rows.firstOrNull { it.job == ref && it.id !in before }
                    watched = started?.id
                    started?.takeUnless { it.status is RowStatus.Pending }?.let(::Settled)
                } else {
                    val row = rows.firstOrNull { it.id == id }
                    when {
                        row == null -> Settled(null)
                        row.status is RowStatus.Pending -> null
                        else -> Settled(row)
                    }
                }
            }.first()
            .row
    }

    /** The end of an [awaitPick]: the row that settled, or `null` for a row that was cleared away. */
    private class Settled(
        val row: TapeRow?,
    )

    private fun refusalError(
        reason: RefusalReason,
        mode: PickMode,
    ): TaldroError =
        when (reason) {
            RefusalReason.Self ->
                TaldroError.Cycle(409, "An item cannot be put inside itself", requestId = null)
            RefusalReason.Cycle ->
                TaldroError.Cycle(409, "That item contains this box", requestId = null)
            RefusalReason.AlreadyThere ->
                TaldroError.Cycle(409, "It is already there", requestId = null)
            RefusalReason.AlreadyItsNumber ->
                TaldroError.Cycle(409, "This item already carries that as its number", requestId = null)
            is RefusalReason.NumberRetired ->
                TaldroError.NumberRetired(
                    tag = reason.tag,
                    status = 409,
                    message = numberRetiredMessage(reason.tag),
                    requestId = null,
                )
            RefusalReason.NumbersExhausted ->
                TaldroError.NumbersExhausted(409, NUMBERS_EXHAUSTED_MESSAGE, requestId = null)
            is RefusalReason.TagTaken ->
                TaldroError.TagTaken(
                    tag = (mode as? PickMode.AttachTarget)?.tag.orEmpty(),
                    itemId = reason.holderId,
                    status = 409,
                    message = "That tag is already on another item",
                    requestId = null,
                )
            is RefusalReason.Foreign ->
                TaldroError.NotFound(
                    resource = "item",
                    status = 404,
                    message = "That item is in another inventory",
                    requestId = null,
                )
            RefusalReason.Viewer ->
                TaldroError.Forbidden(403, "You can only view this inventory", requestId = null)
        }

    // --- new item (4.7): the one create that needs no tag. A plain repository call: no JobRef, no controller,
    // no Tape row — a Place composes no Tape strip.

    fun toggleCreate() {
        _state.update { it.copy(creating = !it.creating, createName = "", createNumber = "", error = null) }
        // Opening the panel takes the search field away, so clear the search too: the list behind the panel is
        // then the level the item will land in, and there is no second destination to name (4.7).
        if (_state.value.creating) setQuery("")
        // The switch shows only while this inventory has a printer, so ask as the panel opens (#420).
        if (_state.value.creating) viewModelScope.launch { autoPrint?.refresh() }
    }

    /** The Print label switch (#420): its state, shared with the other create forms through [AutoPrint]. */
    val printState: StateFlow<AutoPrintState> = autoPrint?.state ?: MutableStateFlow(AutoPrintState())

    fun setPrintOn(on: Boolean) {
        autoPrint?.setOn(on)
    }

    fun setCreateName(name: String) = _state.update { it.copy(createName = name) }

    fun setCreateNumber(number: String) = _state.update { it.copy(createNumber = number) }

    fun create() {
        val st = _state.value
        // canEdit is recomputed continuously from active.current, so a role downgrade with the panel open must
        // not be able to POST.
        if (st.busy || !st.canEdit || !st.canCreate) return
        // Before the launch: two taps in one frame must not both write.
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            // A blank number is an ABSENT field, never an explicit null: absent lets the inventory's counter
            // number the item, which is the default the owner asked for (API section 9).
            val body =
                CreateItem(
                    name = st.createName.trim(),
                    number = st.createNumber.trim().ifBlank { null },
                    parentId = route.parentId,
                )
            when (val r = items.create(body)) {
                is ApiResult.Ok -> {
                    _state.update { it.copy(creating = false, createName = "", createNumber = "") }
                    // Not copy(query = ""): the private `query` flow and `results` must be reset too, and
                    // setQuery is the only thing that does all three.
                    setQuery("")
                    // Push before the reload so the screen changes at once; the entry stays on the stack, so the
                    // refetch below still completes and Back returns to a level that holds the new row.
                    _events.tryEmit(BrowseEvent.OpenItem(r.value.id))
                    // A second request; the save never waits for or depends on it (spec *Printing*).
                    autoPrint?.launchAfterCreate(r.value.id)
                    // items.create invalidated children:<parentId>, so this misses the cache and refetches.
                    loadLevel().join()
                    _state.update { it.copy(busy = false) }
                }
                is ApiResult.Err -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    /** The crumb memo of one level. Under the `children:` prefix on purpose — see [loadPlace]. */
    private fun pathKey(id: String): String = ListKeys.CHILDREN + PATH + id

    companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
        const val SEARCH_LIMIT = 50
        const val LEVEL_LIMIT = 1000
        const val TOP_LEVEL = "Top level"
        const val PATH = "path:"
    }
}
