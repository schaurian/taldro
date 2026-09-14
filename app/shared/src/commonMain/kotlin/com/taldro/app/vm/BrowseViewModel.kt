package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.TrashEntry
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
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.TrashRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.nav.BrowseRoute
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

enum class BrowseTab { Items, Trash }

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
    val enterable: Boolean,
    val disabled: Boolean,
    val selected: Boolean,
)

data class BrowseUiState(
    val tab: BrowseTab = BrowseTab.Items,
    val parentId: String? = null,
    val pickMode: PickMode? = null,
    val inventoryName: String = "",
    val query: String = "",
    /** Ancestors of the level box, root first, then the box itself; empty at the root level. */
    val crumbs: List<PathEntry> = emptyList(),
    val rows: List<BrowseRow> = emptyList(),
    /** 50 (search) or 1000 (level) when the page hit the cap and the footer says "first N"; null otherwise. */
    val capped: Int? = null,
    val trash: List<TrashEntry> = emptyList(),
    val trashCapped: Boolean = false,
    /** A fetch is in flight while the current content renders (the hairline of 6.3). */
    val loading: Boolean = false,
    val selection: PickSelection = PickSelection.None,
    /** What **Move here** / **Attach here** would target: the selection, else the open level, else "Top level". */
    val targetName: String? = null,
    /** MoveTarget: the item being moved, from ItemCache or one GET; the bar is enabled once it is here. */
    val movedItem: ItemDto? = null,
    /** A write is in flight (restore, purge, empty trash, a pick). */
    val busy: Boolean = false,
    /** 4.7: the **New item** panel is open, holding [createName] instead of the search field. */
    val creating: Boolean = false,
    val createName: String = "",
    val error: TaldroError? = null,
    val canEdit: Boolean = false,
) {
    val searching: Boolean get() = query.isNotBlank()

    /** 4.7: the create control is an Items-mode affordance, hidden for viewers and while a pick is running. */
    val canShowCreate: Boolean get() = canEdit && pickMode == null && tab == BrowseTab.Items

    val canCreate: Boolean get() = creating && canEdit && !busy && createName.isNotBlank()

    val canPickHere: Boolean
        get() =
            !busy &&
                when (pickMode) {
                    null -> false
                    is PickMode.MoveTarget -> movedItem != null
                    is PickMode.AttachTarget -> selection is PickSelection.Target || parentId != null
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
}

/**
 * One instance per `BrowseRoute` back-stack entry (spec 4.7). Levels and search render from `ItemRepository`
 * pages; the crumbs come from the level box's `path`; the pickers perform a `MoveController` or
 * `LinkTagController` row through the pipeline and pop back when the row is `Done`; the trash tab writes
 * through the repositories directly and refetches the listing after every write.
 */
@Suppress("LongParameterList", "TooManyFunctions")
@OptIn(FlowPreview::class)
class BrowseViewModel(
    val route: BrowseRoute,
    private val items: ItemRepository,
    private val trashRepo: TrashRepository,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
    private val pipeline: ScanPipeline,
    private val controllers: ControllerFactory,
    private val tape: Tape,
) : ViewModel() {
    private val pickMode: PickMode? =
        when {
            route.pickMoveOf != null -> PickMode.MoveTarget(route.pickMoveOf)
            route.pickAttachTag != null -> PickMode.AttachTarget(route.pickAttachTag)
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
            ),
        )
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BrowseEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowseEvent> = _events.asSharedFlow()

    private val query = MutableStateFlow("")

    /** The level page: the ListCache copy first (6.3), replaced by the fetched one. */
    private var level: ItemsPage? = null

    /** Results of the last debounced search; null when no search is showing. */
    private var results: ItemsPage? = null

    private var levelLoading = false
    private var searchLoading = false
    private var trashLoading = false

    init {
        loadLevel()
        loadCrumbs()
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
                    it.copy(inventoryName = inv?.name.orEmpty(), canEdit = inv?.role()?.canEdit == true)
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
        lists.peek<ItemsPage>(ListKeys.children(route.parentId))?.let { level = it.value }
        levelLoading = true
        render()
        return viewModelScope.launch {
            when (val r = items.children(route.parentId, LEVEL_LIMIT)) {
                is ApiResult.Ok -> {
                    level = r.value
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
            levelLoading = false
            render()
        }
    }

    /**
     * The crumbs are the level box's `path` plus its own name. `ItemCache` holds `ItemDto`, which carries no
     * `path` (task 6), so the built list is memoised in `ListCache` under [pathKey] instead: the key shares the
     * `children:` prefix, so 6.4's `ListCache.invalidate("children:")` drops it and `ListKeys.ttlOf` gives it
     * the same 30 s staleness bound as the level page it belongs to.
     */
    private fun loadCrumbs() {
        val id = route.parentId ?: return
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
                    _state.update { it.copy(crumbs = crumbs) }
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

    private suspend fun search(q: String) {
        searchLoading = true
        render()
        try {
            when (val r = items.search(q, SEARCH_LIMIT)) {
                is ApiResult.Ok -> {
                    results = r.value
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
        } finally {
            searchLoading = false
            render()
        }
    }

    private fun loadTrash(): Job = viewModelScope.launch { fetchTrash() }

    /**
     * The listing itself, suspending in the caller's coroutine. `trashWrite` calls it directly rather than
     * through [loadTrash]: a refused write sends `ItemRepository` through `invalidateOnWriteFailure`, which
     * launches `TagIndex.refresh()` on the graph scope, and a second `viewModelScope.launch` here would queue
     * the refetch *behind* that rebuild's paged listing. `not_trashed_on_restore_refreshes_silently` pins the
     * order the user sees: the trash refetch answers the write, the index rebuild follows it.
     */
    private suspend fun fetchTrash() {
        trashLoading = true
        render()
        when (val r = trashRepo.list()) {
            is ApiResult.Ok ->
                _state.update {
                    it.copy(trash = r.value, trashCapped = r.value.size >= TRASH_CAP, error = null)
                }
            is ApiResult.Err -> _state.update { it.copy(error = r.error) }
        }
        trashLoading = false
        render()
    }

    private fun render() {
        _state.update { st ->
            val page = if (st.searching) results else level
            val rows = page?.items.orEmpty().map { row(it, st.selection) }
            val limit = if (st.searching) SEARCH_LIMIT else LEVEL_LIMIT
            st.copy(
                rows = rows,
                capped = if (page != null && page.items.size >= limit) limit else null,
                loading = levelLoading || searchLoading || trashLoading,
                targetName = targetName(st, rows),
            )
        }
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
            enterable = item.childCount > 0,
            disabled = disabled,
            selected = selection == PickSelection.Target(item.id),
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

    // --- items tab ---

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
        if (q.isBlank()) results = null
        render()
    }

    fun setTab(tab: BrowseTab) {
        if (pickMode != null || _state.value.tab == tab) return
        _state.update { it.copy(tab = tab, error = null) }
        if (tab == BrowseTab.Trash) loadTrash()
    }

    fun retry() {
        _state.update { it.copy(error = null) }
        val st = _state.value
        when {
            st.tab == BrowseTab.Trash -> loadTrash()
            st.searching -> viewModelScope.launch { search(st.query) }
            else -> {
                loadLevel()
                loadCrumbs()
                loadMovedItem()
            }
        }
    }

    /** Row body outside a pick mode: push the item; Back returns to this level. */
    fun open(id: String) {
        _events.tryEmit(BrowseEvent.OpenItem(id))
    }

    /** **Enter**: one level down, keeping the pick mode so a nested box can be picked. */
    fun enter(id: String) {
        _events.tryEmit(
            BrowseEvent.EnterLevel(
                BrowseRoute(parentId = id, pickMoveOf = route.pickMoveOf, pickAttachTag = route.pickAttachTag),
            ),
        )
    }

    /** **Up** and Back: one level, the entry below this one. */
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

    // --- pick modes ---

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
     * so the wait parked forever with `busy` true — **Move here**, the three trash writes and **New item** all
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

    // --- trash tab ---

    private fun trashWrite(call: suspend () -> ApiResult<*>) {
        if (_state.value.busy || !_state.value.canEdit) return
        // Before the launch, as in pickHere: a second tap in the same frame finds the bar busy.
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            // 409 not_trashed: someone restored or purged it first; the refetch below is the whole answer (6.7).
            val err = (call() as? ApiResult.Err)?.error?.takeUnless { it is TaldroError.NotTrashed }
            fetchTrash()
            _state.update { it.copy(busy = false, error = err ?: it.error) }
        }
    }

    fun restore(id: String) = trashWrite { items.restore(id) }

    fun purge(id: String) = trashWrite { trashRepo.purge(id) }

    fun emptyTrash() = trashWrite { trashRepo.purgeAll() }

    // --- new item (4.7): the one create that needs no tag. A plain repository call, like every other write
    // this screen starts: no JobRef, no controller, no Tape row — Browse composes no Tape strip.

    fun toggleCreate() {
        _state.update { it.copy(creating = !it.creating, createName = "", error = null) }
        // Opening the panel takes the search field away, so clear the search too: the list behind the panel is
        // then the level the item will land in, and there is no second destination to name (4.7).
        if (_state.value.creating) setQuery("")
    }

    fun setCreateName(name: String) = _state.update { it.copy(createName = name) }

    fun create() {
        val st = _state.value
        // The guard trashWrite opens with: canEdit is recomputed continuously from active.current, so a role
        // downgrade with the panel open must not be able to POST.
        if (st.busy || !st.canEdit || !st.canCreate) return
        // Before the launch, as trashWrite and pickHere do: two taps in one frame must not both write.
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = items.create(CreateItem(name = st.createName.trim(), parentId = route.parentId))) {
                is ApiResult.Ok -> {
                    _state.update { it.copy(creating = false, createName = "") }
                    // Not copy(query = ""): the private `query` flow and `results` must be reset too, and
                    // setQuery is the only thing that does all three.
                    setQuery("")
                    // Push before the reload so the screen changes at once; the entry stays on the stack, so the
                    // refetch below still completes and Back returns to a level that holds the new row.
                    _events.tryEmit(BrowseEvent.OpenItem(r.value.id))
                    // items.create invalidated children:<parentId>, so this misses the cache and refetches.
                    loadLevel().join()
                    _state.update { it.copy(busy = false) }
                }
                is ApiResult.Err -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    /** The crumb memo of one level. Under the `children:` prefix on purpose — see [loadCrumbs]. */
    private fun pathKey(id: String): String = ListKeys.CHILDREN + PATH + id

    companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
        const val SEARCH_LIMIT = 50
        const val LEVEL_LIMIT = 1000
        const val TRASH_CAP = 1000
        const val TOP_LEVEL = "Top level"
        const val PATH = "path:"
    }
}
