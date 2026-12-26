package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.meaningHitsOf
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Placement
import com.taldro.app.api.generated.models.PlacementRequest
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.HomeLayout
import com.taldro.app.platform.HomeScope
import com.taldro.app.platform.HomeSort
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.nameCollator
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.AutoPrintState
import com.taldro.app.repo.ItemRepository
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.components.locateLineOf
import com.taldro.app.ui.components.locateLineOfPath
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.DraftRoute
import com.taldro.app.ui.screens.numberHint
import com.taldro.app.ui.text.compareNumbers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One row of Home: the item, plus the honest answer to "where is this" (redesign 3.1, 4.3). */
data class HomeRow(
    val item: ItemDto,
    val locate: LocateLine,
)

data class HomeUiState(
    val inventoryName: String = "",
    /** False while no inventory is active: there is nothing to list, and nothing has gone wrong. */
    val hasInventory: Boolean = false,
    /** "Owner · 247 items" — the role as a WORD, not the raw enum the chip printed before. */
    val inventoryLine: String = "",
    val query: String = "",
    /** `GET /server`'s `ai.ask`. False composes no way in to the chat at all (must-run MA1). */
    val canAsk: Boolean = false,
    /** `GET /server`'s `ai.smart_search`. False draws no section and makes no request (must-run MA2). */
    val smartSearch: Boolean = false,
    /** The hits the words did not find, already de-duplicated against [rows]. */
    val meaningRows: List<HomeRow> = emptyList(),
    /** `GET …/search` failed. One line where the section would be; the word matches are untouched. */
    val meaningFailed: Boolean = false,
    val scope: HomeScope = HomeScope.EVERYTHING,
    val sort: HomeSort = HomeSort.ADDED,
    val layout: HomeLayout = HomeLayout.ROWS,
    val rows: List<HomeRow> = emptyList(),
    /** A first page is in flight and nothing is on screen yet. */
    val loading: Boolean = false,
    /** A later page is in flight under the rows that are already there. */
    val loadingMore: Boolean = false,
    /** The server answered a cursor: there are more items than the ones loaded. */
    val hasMore: Boolean = false,
    val error: TaldroError? = null,
    val canEdit: Boolean = false,
    val creating: Boolean = false,
    val createName: String = "",
    /**
     * The optional number the new item starts with (API section 9). Empty is not "no number": it leaves
     * `number` ABSENT, so an `auto` inventory hands out the next counter value — the owner's "every item added
     * gets a number". Only a typed value overrides it.
     */
    val createNumber: String = "",
    /** The active inventory's `numbering`; `auto` when the summary does not carry one (the API's own default). */
    val numbering: Numbering = Numbering.AUTO,
    /** Its counter's next value, so the helper line can name the number this create will get. */
    val nextNumber: Int = 0,
    val busy: Boolean = false,
    /** #374 on Home's panel: where **Add** files the item. Null is the top level, the panel's old only answer. */
    val createParentId: String? = null,
    /** The box's name for the panel's **Goes in** line; null draws **Top level**. */
    val placeName: String? = null,
    /** The box's ancestors, root first; only a suggestion carries them. */
    val placePath: List<PathEntry> = emptyList(),
    /** Why this place, in words; only a suggestion has one. */
    val placeReason: String? = null,
    /** Picked by the person: no later answer replaces it (MA2, as on the draft form). */
    val placePinned: Boolean = false,
    /** The picker while it is open, drawn over Home; null while closed. */
    val placePicker: PlacePickerState? = null,
) {
    val searching: Boolean get() = query.isNotBlank()

    /**
     * Whether the second section exists at all. It is drawn under BOTH scopes: `GET …/search` takes no
     * `parent`, so its hits can come from anywhere in the inventory -- and every row of the section carries a
     * locate line saying exactly where, which is what makes that honest rather than confusing.
     */
    val showsMeaning: Boolean get() = smartSearch && searching && (meaningRows.isNotEmpty() || meaningFailed)

    val loaded: Int get() = rows.size

    /**
     * The cap caveat is composed ONLY when it is true (3.1): a client-side sort over a partial set. Under
     * [HomeSort.ADDED] the server's own `order by id` IS the order on screen, so there is nothing to apologise
     * for and the line is not a permanent apology.
     */
    val sortCaveat: String?
        get() = if (sort != HomeSort.ADDED && hasMore) "Sorting applies to the $loaded items loaded." else null

    /** The honest terminator (3.1, 5): a count, not a dead-end "first 50 matches". */
    val terminator: String?
        get() =
            when {
                hasMore || loading -> null
                rows.isEmpty() -> null
                else -> "$loaded ${if (loaded == 1) "item" else "items"}. That's all of them."
            }

    val canCreate: Boolean get() = creating && canEdit && !busy && createName.isNotBlank()

    /** What an empty **Number** box will do here, or null once something has been typed. */
    val createNumberHint: String? get() = numberHint(createNumber, numbering, nextNumber)

    /** The create control is hidden for a viewer, as every write affordance is (app spec 3.2). */
    val canShowCreate: Boolean get() = canEdit
}

/** What the screen turns into `Navigator` calls. The view model never holds a `Navigator`. */
sealed interface HomeEvent {
    data class OpenItem(
        val id: String,
    ) : HomeEvent

    data class EnterLevel(
        val route: BrowseRoute,
    ) : HomeEvent
}

/**
 * Home (redesign spec 3.1, 5): the whole inventory, searchable, scoped, sorted and CURSOR-PAGED, with a locate
 * line on every row.
 *
 * Four listings, one loader. `Everything` sends no `parent` at all — the listing the OpenAPI document describes
 * as "omitted for every live item", which `TagIndex` has always paged and which no user has ever seen; `This
 * level` sends `parent=root`. A query adds `q` to either, so searching inside the top level sends `parent` AND
 * `q` together, which the server has always accepted and the client never sent.
 *
 * Sorting is client-side over the loaded pages, because `list_items` is `order by id` over UUIDv7 and the API
 * offers no sort key. That is why the default is "As added" — the server's own order, and the only one that
 * does not rewrite itself as pages land — and why the caveat line appears exactly when a non-default sort is
 * looking at a partial set ([HomeUiState.sortCaveat]).
 */
@Suppress("LongParameterList", "TooManyFunctions")
@OptIn(FlowPreview::class)
class HomeViewModel(
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
    private val preferences: ScannerPreferences,
    private val capabilities: ServerCapabilities,
    /** Null in hand-built test fixtures: no switch, no print after the save. */
    private val autoPrint: AutoPrint? = null,
    /**
     * Re-reads the active inventory's summary (`Session.refreshInventories`), so the header's item count and
     * **Next number** follow a create here, and a trash or restore elsewhere, instead of the launch's snapshot.
     */
    private val refreshSummary: suspend () -> Unit = {},
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            preferences.homeView.value.let { view ->
                HomeUiState(scope = view.scope, sort = view.sort, layout = view.layout)
                    .withInventory(active.current.value)
            },
        )
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    private val query = MutableStateFlow("")

    /** #374: the words to ask about, or null for "ask nothing". Debounced in `init`. */
    private val placeWords = MutableStateFlow<PlacementRequest?>(null)

    /** The picker's search, or null while it is closed. */
    private val pickerQueries = MutableStateFlow<String?>(null)

    /** Everything loaded so far for the current (scope, query), in the server's order. */
    private var loaded: List<ItemDto> = emptyList()

    /** The next page's cursor; null means the listing is exhausted. */
    private var cursor: String? = null

    /** Bumped by every change of scope or query: a page that belongs to an older listing never lands. */
    private var generation = 0

    /** The first `ON_RESUME` is the arrival itself, which the `active.current` collector has already loaded. */
    private var resumed = false

    init {
        // ONE listing at start, not three. `active.current` is a StateFlow and emits the inventory it holds the
        // moment it is collected, so that emission IS the initial load; an explicit `load()` here as well, and
        // the debounce's own first emission of the empty query, each started a second and a third request that
        // the generation guard then threw away.
        viewModelScope.launch {
            var shownId: String? = null
            var first = true
            active.current.collect { inv ->
                _state.update { it.withInventory(inv) }
                // A refreshed summary of the SAME inventory (a new count, a moved counter) is only the header:
                // reloading the list for it would throw the rows away under the person after every create.
                if (!first && inv?.id == shownId) return@collect
                val switched = !first
                first = false
                shownId = inv?.id
                // A search typed in one inventory is not a question about the next one (app sweep 2, #5).
                if (switched && query.value.isNotEmpty()) {
                    query.value = ""
                    _state.update { it.copy(query = "") }
                }
                // A switched inventory is a different list AND a different index; nothing loaded survives it.
                load(reset = true)
            }
        }
        // `GET /server` is asked once on the way in by the screens that need it; this collects what it
        // published. No request is made here: a screen that asked for itself would ask again on every
        // inventory switch as well.
        viewModelScope.launch {
            capabilities.ai.collect { capability ->
                _state.update { it.copy(canAsk = capability.ask, smartSearch = capability.smartSearch) }
            }
        }
        viewModelScope.launch {
            // `drop(1)`: the query's initial "" is not a search. No `distinctUntilChanged` after the debounce,
            // for the reason BrowseViewModel writes out: `query` is a StateFlow and already conflates, and
            // downstream it would swallow a term retyped inside one window after a create reset the field.
            query.drop(1).debounce(SEARCH_DEBOUNCE_MS).collectLatest { load(reset = true) }
        }
        // The locate lines are snapshot reads, so they are stale until the index publishes. Re-render on every
        // index transition: Empty -> Loading -> Ready is exactly the skeleton -> chain sequence of 4.3.
        viewModelScope.launch { index.state.collect { render() } }
        // #374, the draft form's rule on Home's panel: one request per settled pause, the latest name only. A
        // failure -- an older server's 404 -- is Top level and no notice; a closed or pinned panel takes none.
        viewModelScope.launch {
            placeWords.debounce(PLACE_DEBOUNCE_MS).distinctUntilChanged().collectLatest { body ->
                if (body == null) return@collectLatest
                when (val result = items.suggestPlacement(body)) {
                    is ApiResult.Ok -> {
                        val suggestion = result.value.suggestion ?: return@collectLatest
                        _state.update { it.withSuggestion(suggestion) }
                    }
                    // Parity #8: a failed ask is Top level with no reason line, never the previous words' place.
                    is ApiResult.Err -> _state.update { it.withoutSuggestion() }
                }
            }
        }
        viewModelScope.launch {
            pickerQueries.debounce(PICK_DEBOUNCE_MS).collectLatest { q -> if (q != null) loadPickRows(q) }
        }
    }

    // --- steering ---

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
    }

    fun setScope(scope: HomeScope) {
        if (_state.value.scope == scope) return
        preferences.setHomeScope(scope)
        _state.update { it.copy(scope = scope) }
        load(reset = true)
    }

    /**
     * One of the five the menu offers (#167). It replaces the cycle: with five values a chip that cycles is
     * four taps to the last one and shows nobody what the choices are.
     *
     * `render()` and not `load()`: every sort but [HomeSort.ADDED] is client-side over the pages already
     * loaded, and [HomeSort.ADDED] is the order they arrived in, so no sort needs a request.
     */
    fun setSort(sort: HomeSort) {
        if (sort == _state.value.sort) return
        preferences.setHomeSort(sort)
        _state.update { it.copy(sort = sort) }
        render()
    }

    fun toggleLayout() {
        val next = _state.value.layout.toggled()
        preferences.setHomeLayout(next)
        _state.update { it.copy(layout = next) }
    }

    /**
     * 4.5's rule, applied to Home: the list re-reads every time this entry comes back to the top, so an edit made
     * on Item shows up here. Two things it must not do. It must not blank the screen while it reads — the rows
     * stay up and are replaced when the answer lands — and it must not throw away the pages the user scrolled
     * through, so it asks for as many items as are loaded, in one request, up to the server's per-page ceiling.
     */
    fun onResume() {
        if (!resumed) {
            resumed = true
            return
        }
        if (_state.value.busy) return
        load(reset = true, keepRows = true, limit = loaded.size.coerceIn(PAGE_SIZE, MAX_PAGE))
        // Back from an item that was trashed, the trash after a restore, a draft form that created: the count.
        viewModelScope.launch { refreshSummary() }
    }

    fun retry() {
        _state.update { it.copy(error = null) }
        load(reset = true)
    }

    // --- paging ---

    /** The keyboard-reachable **Load more** and the scroll sentinel call the same thing (3.1). */
    fun loadMore() {
        val st = _state.value
        if (!st.hasMore || st.loadingMore || st.loading) return
        load(reset = false)
    }

    /**
     * [reset] starts the listing over; otherwise the next page is appended. [keepRows] leaves the rows that are
     * on screen up until the answer replaces them — a refresh of the same listing — where a change of scope or
     * query clears them at once, because they belong to a listing the user has just left.
     */
    private fun load(
        reset: Boolean,
        keepRows: Boolean = false,
        limit: Int = PAGE_SIZE,
    ) {
        if (active.id == null) {
            // No inventory is active — a restore that could not reach the server, or the moment between a
            // sign-in and a pick. There is nothing to list, so nothing is asked for: the repository would only
            // answer its local `bad_request`, and Home would print "No inventory is selected" as an error
            // banner under an empty state inviting the user to add their first thing to an inventory that
            // does not exist. The place bar already says "Pick an inventory"; the list says the same.
            generation += 1
            cursor = null
            loaded = emptyList()
            _state.update { it.copy(loading = false, loadingMore = false, error = null) }
            render()
            return
        }
        if (reset) {
            generation += 1
            cursor = null
            if (!keepRows) {
                loaded = emptyList()
                render()
            }
        }
        val builtFor = generation
        val next = cursor
        _state.update { it.copy(loading = reset, loadingMore = !reset) }
        viewModelScope.launch {
            when (val r = fetch(next, limit)) {
                is ApiResult.Ok -> {
                    // A page from a listing that has been replaced is dropped whole: it would otherwise append
                    // yesterday's scope under today's cursor and the two would page against each other.
                    if (builtFor == generation) {
                        loaded = if (reset) r.value.items else loaded + r.value.items
                        cursor = r.value.nextCursor
                        _state.update { it.copy(error = null) }
                    }
                }
                is ApiResult.Err -> if (builtFor == generation) _state.update { it.copy(error = r.error) }
            }
            if (builtFor == generation) {
                _state.update { it.copy(loading = false, loadingMore = false) }
                render()
                if (reset) searchByMeaning(builtFor)
            }
        }
    }

    /**
     * The second half of a search: `GET …/search`, kept to the hits the word listing did not find.
     *
     * Fired only on a RESET -- a new term or a new scope -- and never on **Load more**: the route has no
     * cursor and answers the same ranked top twenty however many pages of word matches are on screen, so a
     * second call would cost a round trip to replace a list with itself.
     *
     * [builtFor] is Home's own generation. A slow answer for "dri" must not land under a list for "drill",
     * and this reads exactly the counter the word listing reads.
     */
    private suspend fun searchByMeaning(builtFor: Int) {
        val capability = capabilities.ai.value
        if (!capability.smartSearch) return
        val q = _state.value.query.trim()
        if (q.isEmpty()) {
            _state.update { it.copy(meaningRows = emptyList(), meaningFailed = false) }
            return
        }
        when (val result = items.searchByMeaning(q)) {
            is ApiResult.Ok -> {
                if (builtFor != generation) return
                val shown = loaded.map { it.id }.toSet()
                _state.update { state ->
                    state.copy(
                        meaningFailed = false,
                        meaningRows =
                            meaningHitsOf(result.value, shown).map { hit ->
                                HomeRow(item = hit.item, locate = locateLineOfPath(hit.path))
                            },
                    )
                }
            }

            // NOT `HomeUiState.error`: that is the word listing's, and a banner over the rows would take the
            // screen down for a second request that failed. One line where the section would be.
            is ApiResult.Err ->
                if (builtFor == generation) {
                    _state.update { it.copy(meaningRows = emptyList(), meaningFailed = true) }
                }
        }
    }

    private suspend fun fetch(
        cursor: String?,
        limit: Int,
    ): ApiResult<ItemsPage> {
        val st = _state.value
        val q = st.query.trim()
        return when {
            q.isEmpty() && st.scope == HomeScope.EVERYTHING -> items.everything(limit, cursor)
            q.isEmpty() -> items.children(parentId = null, limit = limit, cursor = cursor)
            st.scope == HomeScope.EVERYTHING -> items.search(q, limit, cursor)
            else -> items.searchIn(parentId = null, q = q, limit = limit, cursor = cursor)
        }
    }

    private fun render() {
        _state.update { st ->
            st.copy(
                rows = sorted(loaded, st.sort).map { HomeRow(item = it, locate = locate(it)) },
                hasMore = cursor != null,
            )
        }
    }

    /** The index is an accelerator and never truth (5.5), so this asks it and accepts every answer it gives. */
    private fun locate(item: ItemDto): LocateLine =
        locateLineOf(
            state = index.state.value,
            indexed = index.byId(item.id) != null,
            path = index.path(item.id),
        )

    // --- rows ---

    fun open(id: String) {
        _events.tryEmit(HomeEvent.OpenItem(id))
    }

    /** **Open**: one level down into the box, which is where drilling still lives (2.5, 5). */
    fun enter(id: String) {
        _events.tryEmit(HomeEvent.EnterLevel(BrowseRoute(parentId = id)))
    }

    // --- new item ---

    fun toggleCreate() {
        _state.update { it.closedCreate().copy(creating = !it.creating, error = null) }
        placeWords.value = null
        // The switch shows only while this inventory has a printer, so ask as the panel opens (#420).
        if (_state.value.creating) viewModelScope.launch { autoPrint?.refresh() }
    }

    /** The Print label switch (#420): its state, shared with the other create forms through [AutoPrint]. */
    val printState: StateFlow<AutoPrintState> = autoPrint?.state ?: MutableStateFlow(AutoPrintState())

    fun setPrintOn(on: Boolean) {
        autoPrint?.setOn(on)
    }

    fun setCreateName(name: String) {
        _state.update { it.copy(createName = name) }
        placeChanged()
    }

    fun setCreateNumber(number: String) = _state.update { it.copy(createNumber = number) }

    // --- the place (#374) ---

    private fun placeChanged() {
        val st = _state.value
        placeWords.value = if (st.placePinned || !st.creating) null else placementBody(st.createName, "", emptyList())
    }

    fun openPlacePicker() {
        _state.update { it.copy(placePicker = PlacePickerState()) }
        pickerQueries.value = ""
    }

    fun setPlaceQuery(q: String) {
        _state.update { st -> st.copy(placePicker = st.placePicker?.copy(query = q, loading = true)) }
        pickerQueries.value = q
    }

    fun pickPlace(pick: PlacePick) = _state.update { st -> st.copy(placePicker = st.placePicker?.copy(picked = pick)) }

    /** The person's choice: it pins the place, so no later answer replaces it (MA2). */
    fun confirmPlace() {
        val pick = _state.value.placePicker?.picked ?: return
        _state.update {
            it.copy(
                createParentId = pick.id,
                placeName = pick.id?.let { pick.name },
                placePath = emptyList(),
                placeReason = null,
                placePinned = true,
                placePicker = null,
            )
        }
        pickerQueries.value = null
        placeWords.value = null
    }

    fun closePlacePicker() {
        _state.update { it.copy(placePicker = null) }
        pickerQueries.value = null
    }

    /** Empty: the top level's first page, as Browse shows it. Otherwise the whole inventory's matches. */
    private suspend fun loadPickRows(q: String) {
        val result = if (q.isBlank()) items.children(null) else items.search(q.trim())
        _state.update { st ->
            val picker = st.placePicker ?: return@update st
            when (result) {
                is ApiResult.Ok -> st.copy(placePicker = picker.copy(rows = result.value.items, loading = false))
                is ApiResult.Err -> st.copy(placePicker = picker.copy(loading = false))
            }
        }
    }

    /**
     * **New item** from Home creates where the panel's **Goes in** line says (#374): the top level until the
     * name earns a suggestion or the person picks a place. Creating inside a box is also Place's **New item here**.
     */
    fun create() {
        val st = _state.value
        // canEdit is recomputed continuously from active.current, so a role downgrade with the panel open must
        // not be able to POST; and the busy flag is raised before the launch so two taps in one frame cannot
        // both write.
        if (st.busy || !st.canEdit || !st.canCreate) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            // A blank number is an ABSENT field, never an explicit null: absent lets the inventory's counter
            // number the item, which is the default the owner asked for (API section 9).
            val body =
                CreateItem(
                    name = st.createName.trim(),
                    number = st.createNumber.trim().ifBlank { null },
                    parentId = st.createParentId,
                )
            when (val r = items.create(body)) {
                is ApiResult.Ok -> {
                    _state.update { it.closedCreate().copy(creating = false, busy = false) }
                    placeWords.value = null
                    setQuery("")
                    // Push before the reload, so the screen changes at once; this entry stays on the stack and
                    // the refetch below completes behind it.
                    _events.tryEmit(HomeEvent.OpenItem(r.value.id))
                    // A second request; the save never waits for or depends on it (spec *Printing*).
                    autoPrint?.launchAfterCreate(r.value.id)
                    load(reset = true)
                    // The header's count and **Next number** moved with this create (app sweep 2, #7).
                    refreshSummary()
                }
                is ApiResult.Err -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 250L

        /** The picker's search settles faster than the placement ask, as on the draft form. */
        const val PICK_DEBOUNCE_MS = 250L

        /**
         * One page. Fifty, not the level listing's thousand: Home is the first screen after launch and a first
         * paint that waits on a thousand rows is the void this redesign is removing. Paging is real now, so the
         * page size is a latency choice rather than a ceiling.
         */
        const val PAGE_SIZE = 50

        /** The server's own per-request ceiling (`limit` must be 1..1000); a refresh never asks for more. */
        const val MAX_PAGE = 1000
    }
}

/** "Owner · 247 items", from `InventorySummary.role` and `.item_count` — both fetched today, neither shown. */
private fun HomeUiState.withInventory(inv: InventorySummary?): HomeUiState =
    copy(
        inventoryName = inv?.name.orEmpty().ifEmpty { "No inventory" },
        hasInventory = inv != null,
        inventoryLine = inventoryLine(inv),
        canEdit = inv?.role()?.canEdit == true,
        // `numbering` is `required: false` in the document for fixture reasons and the API always sends it, so
        // a missing one is a gap rather than a state; the fallback is the API's own default.
        numbering = inv?.numbering ?: Numbering.AUTO,
        nextNumber = inv?.nextNumber ?: 0,
    )

internal fun inventoryLine(inv: InventorySummary?): String {
    if (inv == null) return "Pick an inventory"
    // The role as a word. `InventorySummary.role` is the generated enum, and the chip printed it verbatim —
    // "OWNER" — which is a machine's spelling of a person's standing.
    val role = inv.role().wire.replaceFirstChar { it.uppercase() }
    val count = inv.itemCount
    return "$role · $count ${if (count == 1L) "item" else "items"}"
}

/**
 * Client-side, over the loaded pages only, and stable: `sortedBy` / `sortedByDescending` keep the server's own
 * order among equal keys, so two items with the same name stay in the order the server sent them rather than
 * swapping every time a page lands.
 */
internal fun sorted(
    items: List<ItemDto>,
    sort: HomeSort,
): List<ItemDto> =
    when (sort) {
        // The server's own `order by id` over UUIDv7. Re-sorting it here would be a no-op at best and a
        // reordering at worst; it is passed through untouched on purpose.
        HomeSort.ADDED -> items
        // The device locale's collation, as the web's `localeCompare`: `Äxte` between `apfel` and `Zange`.
        HomeSort.NAME -> items.sortedWith(compareBy(nameCollator()) { it.name })
        HomeSort.CHANGED -> items.sortedByDescending { it.updatedAt }
        // Label order (#167). Unnumbered LAST, never first: an item with no number is not "before `000-000`",
        // and a block of blanks at the top of a list sorted by number is the opposite of what was asked for
        // -- the web's own reasoning, in its `case 'number'`. `compareNumbers` is where the digits are
        // compared as digits rather than as text; see it for why that is not the same sort.
        HomeSort.NUMBER ->
            items.sortedWith(
                compareBy<ItemDto> { it.number.isNullOrBlank() }
                    .thenComparator { a, b -> compareNumbers(a.number.orEmpty(), b.number.orEmpty()) }
                    .thenBy { it.name.lowercase() },
            )
        // Most of a thing first: "how many of these do I have" is the question, and the answer is at the top.
        // Ties by name, because a list of forty items that all say 1 is otherwise in an order with no reason
        // to it -- the same order as the web's Quantity sort (ListPage.tsx).
        HomeSort.QUANTITY ->
            items.sortedWith(
                compareByDescending<ItemDto> { it.quantity }.thenBy { it.name.lowercase() },
            )
    }

/**
 * **Add details** from the panel (app sweep 2, #1). Only a place the person PICKED could ever have been a fixed
 * parent, and even that one stays visible: the form opens at the top level of the route (`parentId` null, so
 * its place row is drawn) and carries what **Goes in** said -- pinned when picked, a plain suggestion with
 * **Change** otherwise. A suggestion in a scrolled-away line used to become an invisible, unchangeable parent.
 */
fun HomeUiState.detailsRoute(): DraftRoute =
    DraftRoute(
        parentId = null,
        manual = true,
        name = createName,
        placeId = createParentId,
        placeName = placeName,
        placeReason = placeReason,
        placePinned = placePinned,
    )

/** The panel emptied: no name, no number, back to the top level with nothing pinned and no picker. */
private fun HomeUiState.closedCreate(): HomeUiState =
    copy(
        createName = "",
        createNumber = "",
        createParentId = null,
        placeName = null,
        placePath = emptyList(),
        placeReason = null,
        placePinned = false,
        placePicker = null,
    )

/** A failed ask: back to Top level with no reason line, unless the place is pinned or the panel closed. */
private fun HomeUiState.withoutSuggestion(): HomeUiState =
    if (placePinned || !creating) {
        this
    } else {
        copy(createParentId = null, placeName = null, placePath = emptyList(), placeReason = null)
    }

/** An answer, applied -- unless the person picked a place or closed the panel since it was asked (MA1, MA2). */
private fun HomeUiState.withSuggestion(s: Placement): HomeUiState =
    if (placePinned || !creating) {
        this
    } else {
        copy(
            createParentId = s.place?.id,
            placeName = s.place?.name,
            placePath = s.place?.path.orEmpty(),
            placeReason = PlaceCopy.reason(s),
        )
    }
