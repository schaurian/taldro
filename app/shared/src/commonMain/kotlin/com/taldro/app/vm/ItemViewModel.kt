package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptCreate
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.SystemClock
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.PrintNote
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.ReceiptRepository
import com.taldro.app.repo.TrashRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.CodePayload
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.ui.text.NUMBERS_EXHAUSTED_MESSAGE
import com.taldro.app.ui.text.NUMBER_MAX_LENGTH
import com.taldro.app.ui.text.numberRetiredMessage
import com.taldro.app.ui.text.numberTakenMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The tap-to-edit fields of 4.5; each save is one `PATCH` carrying only that field. */
enum class ItemField(
    val wire: String,
) {
    Name("name"),
    Description("description"),
    Quantity("quantity"),

    /**
     * The item's number (API section 9). It joins the same single-field machine the other three use rather
     * than getting an editor of its own: one field open at a time is what `ScanContext.dirty` is built on.
     * `wire` is `number`, which is also the 422 field name, so a server refusal lands on this field's node
     * with no extra mapping.
     */
    Number("number"),
}

/**
 * A property row being edited. `index` is the row's position (the testTag qualifier); `originalKey` is null
 * for a row added by `item.propAdd` and non-null while an existing row is edited, so a renamed key is a
 * `setProperties` mutation and not a stray extra key.
 */
data class PropertyDraft(
    val index: Int,
    val originalKey: String?,
    val key: String,
    val value: String,
)

data class ItemUiState(
    val id: String,
    val item: ItemDto? = null,
    val crumbs: List<PathEntry> = emptyList(),
    val children: List<ItemDto> = emptyList(),
    val childrenCapped: Boolean = false,
    val loading: Boolean = false,
    val resolving: Boolean = false,
    val busy: Boolean = false,
    val editing: ItemField? = null,
    val draft: String = "",
    val property: PropertyDraft? = null,
    val linking: Boolean = false,
    val queued: Boolean = false,
    val flashing: Boolean = false,
    val gone: Boolean = false,
    val canEdit: Boolean = false,
    val inventoryName: String? = null,
    /** 4.5: the **Tag** field. A `String` defaulting to `""`, not a `String?`, so the field is always composed. */
    val tagDraft: String = "",
    val error: TaldroError? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    /** #378: the line after **Add n to it** on a new-item form, with **Undo**; null when this visit has none. */
    val added: AddedLine? = null,
    /** #377: a purchase write, an attach or a receipt open in flight. */
    val purchaseBusy: Boolean = false,
    /** #377: the Purchase section's own refusal, shown in the section and never as "this item is gone". */
    val purchaseError: TaldroError? = null,
    /** #377: the stored receipt, fetched for the viewer (an image or text; a PDF goes to the platform). */
    val receiptView: ReceiptView? = null,
) {
    val trashed: Boolean get() = item?.deletedAt != null

    /** A text field on this screen holds unsaved input (section 4): the pipeline queues scans while it is true. */
    val dirty: Boolean get() = editing != null || property != null || tagDraft.isNotBlank()

    val editable: Boolean get() = canEdit && !trashed && item != null

    val properties: List<Pair<String, String>> get() =
        item
            ?.properties
            .orEmpty()
            .toList()
            .sortedBy { it.first }

    val tags: List<String> get() = item?.tags.orEmpty()
}

/**
 * One item. Fetches on construction and on every `ON_RESUME` of its back-stack entry (4.5) — the only refresh
 * rule; no picker hands a result back. Tags and properties are written through `ItemRepository`'s
 * read-modify-write functions (5.8), never from `state.item`. Writes are not optimistic: `busy` holds until the
 * server answers and the returned `ItemDto` is what re-renders.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class ItemViewModel(
    val itemId: String,
    private val items: ItemRepository,
    private val trashRepo: TrashRepository,
    private val cache: ItemCache,
    private val lists: ListCache,
    private val active: ActiveInventory,
    private val pipeline: ScanPipeline,
    private val tape: Tape,
    private val haptics: Haptics,
    private val scanContext: MutableStateFlow<ScanContext>,
    /** Null in hand-built test fixtures: no print note. */
    private val autoPrint: AutoPrint? = null,
    private val clock: AppClock = SystemClock,
    /** #377: the stored receipt's routes; null in hand-built fixtures, which then offer no receipt. */
    private val receipts: ReceiptRepository? = null,
    /** #377: an attached photo is compressed like every photo; identity in tests. */
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, _, _ -> bytes },
) : ViewModel() {
    private val note = MutableStateFlow<PrintNote?>(null)

    /** What the last print of this item says (#420, decided question 24), or null. */
    val printNote: StateFlow<PrintNote?> = note.asStateFlow()

    private val _state =
        MutableStateFlow(
            ItemUiState(
                id = itemId,
                item = cache.get(itemId),
                children =
                    lists
                        .peek<ItemsPage>(ListKeys.children(itemId))
                        ?.value
                        ?.items
                        .orEmpty(),
                canEdit =
                    active.current.value
                        ?.role()
                        ?.canEdit == true,
                inventoryName = active.current.value?.name,
            ),
        )
    val state: StateFlow<ItemUiState> = _state.asStateFlow()

    private var flashJob: Job? = null
    private val linkJob = JobRef.Link(itemId)

    /**
     * The note after a print: the job is asked every 5 s while it waits or is sent, the note goes away once it
     * is printed or cancelled, and a failure stays until **Print again** makes a new job.
     */
    private fun watchPrintNote() {
        val ap = autoPrint ?: return
        viewModelScope.launch {
            while (true) {
                val record = ap.notes.value[itemId]
                val now = record?.let { AutoPrint.view(it, ap.job(it), clock.now()) }
                note.value = now
                if (record != null && now == null) ap.clear(itemId)
                if (now == null || now is PrintNote.Failed) {
                    // Nothing to ask until a new print of this item replaces the record.
                    ap.notes.first { it[itemId] != null && it[itemId] != record }
                } else {
                    delay(POLL_MS)
                }
            }
        }
    }

    fun printAgain() {
        val ap = autoPrint ?: return
        viewModelScope.launch { ap.printAgain(itemId) }
    }

    init {
        watchPrintNote()
        viewModelScope.launch {
            active.current.collect { inventory ->
                _state.update {
                    it.copy(canEdit = inventory?.role()?.canEdit == true, inventoryName = inventory?.name)
                }
            }
        }
        viewModelScope.launch {
            pipeline.state.collect { scan ->
                _state.update {
                    it.copy(
                        linking = scan is ScanState.Linking && scan.itemId == itemId,
                        resolving = scan is ScanState.Resolving || scan is ScanState.Provisional,
                        // A `Resolved` resume draws its own `scan.queuedChip` on the sheet, and the sheet is
                        // hosted ABOVE the NavHost — so a queued sheet floating over this screen put two nodes
                        // on the one tag. `HomeScreen` has always taken the same `resume !is Resolved` guard,
                        // and `ScanScreen` takes it structurally (its chip is inside the Stow branch).
                        queued = scan is ScanState.Queued && scan.resume !is ScanState.Resolved,
                    )
                }
            }
        }
        // The Linking row finishes after the machine has already returned to Idle (5.9), so the refresh hangs
        // off the Tape row, not off the state.
        viewModelScope.launch {
            tape.rows
                .map { rows -> rows.firstOrNull { it.job == linkJob && it.status != RowStatus.Pending }?.id }
                .distinctUntilChanged()
                .filter { it != null }
                .collect { refresh() }
        }
        viewModelScope.launch {
            pipeline.navigation
                .filterIsInstance<ScanEffect.Flash>()
                .filter { it.itemId == itemId }
                .collect { flash() }
        }
        refresh()
    }

    /**
     * `ON_RESUME` of this entry (4.5). It refreshes, and it re-reports `dirty`, because this screen owns that
     * half of the context: `ScanContextProvider` writes the host half for the new top entry and leaves `dirty`
     * alone for a screen that reports its own, so an entry that comes back with its editor open — covered by a
     * pushed `Item` or by Browse, and settled by whatever was on top meanwhile — would otherwise read clean and
     * let a scan through onto unsaved input.
     */
    fun onResume() {
        refresh()
        setDirty(_state.value.dirty)
    }

    /** `ON_RESUME` of this entry, and after every write that changed the item or its children (4.5, 6.6). */
    fun refresh() {
        if (_state.value.gone) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            fetch()
            _state.update { it.copy(loading = false) }
        }
        loadChildren()
    }

    fun retry() {
        _state.update { it.copy(error = null, gone = false) }
        refresh()
    }

    private suspend fun fetch(): Boolean =
        when (val result = items.get(itemId)) {
            is ApiResult.Ok -> {
                // `ItemDetail` is `ItemDto`'s fields plus `path`: the crumbs come off it, `toItem()` copies the rest.
                val detail = result.value
                _state.update { it.copy(item = detail.toItem(), crumbs = detail.path, error = null, gone = false) }
                true
            }
            is ApiResult.Err -> {
                val error = result.error
                if (error is TaldroError.NotFound && error.resource != ErrorParser.RESOURCE_INVENTORY) {
                    fromTrash(error)
                } else {
                    applyError(error)
                }
                false
            }
        }

    /**
     * `GET …/items/{id}` answers 404 for a trashed item exactly as for a purged one, so the trashed variant of
     * 4.5 is fed from the trash listing's `item` (11.6). Only an id the listing does not carry is `item.gone`.
     */
    private suspend fun fromTrash(notFound: TaldroError) {
        when (val listing = trashRepo.list()) {
            is ApiResult.Ok -> {
                val trashed = listing.value.firstOrNull { it.item.id == itemId }?.item
                if (trashed == null) {
                    applyError(notFound)
                } else {
                    _state.update { it.copy(item = trashed, error = null, gone = false) }
                }
            }
            is ApiResult.Err -> applyError(listing.error)
        }
    }

    private fun loadChildren() {
        viewModelScope.launch {
            when (val result = items.children(itemId, LEVEL_LIMIT)) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(
                            children = result.value.items,
                            childrenCapped = result.value.items.size >= LEVEL_LIMIT,
                        )
                    }
                is ApiResult.Err -> applyError(result.error)
            }
        }
    }

    // --- inline field editing ---

    fun startEdit(field: ItemField) {
        val item = _state.value.item ?: return
        if (!_state.value.editable || _state.value.busy) return
        val draft =
            when (field) {
                ItemField.Name -> item.name
                ItemField.Description -> item.description
                ItemField.Quantity -> item.quantity.toString()
                // Empty for an unnumbered item, which is also what CLEARS one: the editor and the eraser are
                // the same control, as they are for the description.
                ItemField.Number -> item.number.orEmpty()
            }
        _state.update {
            it.copy(editing = field, draft = draft, property = null, tagDraft = "", fieldErrors = emptyMap())
        }
        setDirty(true)
    }

    fun setDraft(text: String) {
        if (_state.value.editing == null) return
        _state.update { it.copy(draft = text) }
    }

    fun stepQuantity(delta: Int) {
        if (_state.value.editing != ItemField.Quantity) return
        val draft = _state.value.draft.trim()
        // A cleared field steps from zero, which is what **+** on an empty box means. Anything else that is not
        // a number — "12x", a pasted "3 boxes" — is *typed input*, and stepping it used to throw that text away
        // and replace it with 1: `toIntOrNull() ?: 0` cannot tell the two apart. Stepping is inert there and
        // `save()` is what reports it.
        val from = if (draft.isEmpty()) 0 else draft.toIntOrNull() ?: return
        val next = (from + delta).coerceIn(0, MAX_QUANTITY)
        _state.update { it.copy(draft = next.toString()) }
    }

    fun cancel() {
        _state.update {
            it.copy(editing = null, property = null, draft = "", tagDraft = "", fieldErrors = emptyMap())
        }
        setDirty(false)
    }

    fun save() {
        when {
            // Mutually exclusive by construction — startEdit, addProperty, editProperty and setTagDraft each
            // null the others — so the order is defensive only.
            _state.value.property != null -> saveProperty()
            _state.value.editing != null -> saveField()
            _state.value.tagDraft.isNotBlank() -> saveTag()
            else -> Unit
        }
    }

    private fun saveField() {
        val field = _state.value.editing ?: return
        val draft = _state.value.draft
        if (_state.value.busy) return
        // Quantity is the one field whose draft can fail to be a value at all, and `toIntOrNull() ?: 0` made a
        // cleared field and a mistyped "12x" both mean *zero* and PATCHed it — no validation message, and the
        // quantity the user was looking at simply gone. Checked before anything is committed, the way
        // `saveTag` checks hygiene: no `busy`, no `setDirty(false)`, and the editor stays open on its draft.
        val quantity = draft.trim().toIntOrNull()
        if (field == ItemField.Quantity && quantity == null) return rejectField(field, QUANTITY_NEEDS_A_NUMBER)
        // The API's own bound (`maxLength: 64` on `number`). Checked here so an over-long paste is answered on
        // the field instead of costing a request that comes back 422 saying the same thing.
        if (field == ItemField.Number && draft.trim().length > NUMBER_MAX_LENGTH) {
            return rejectField(field, NUMBER_TOO_LONG)
        }
        _state.update { it.copy(busy = true, error = null, fieldErrors = emptyMap()) }
        setDirty(false)
        viewModelScope.launch {
            val result =
                when (field) {
                    ItemField.Name -> items.patch(itemId, UpdateItem(name = draft.trim()))
                    // Not trimmed, and cleared as `""` rather than dropped: description is the field 4.5's
                    // tri-state patch rests on (`PatchBody`), and its own leading spaces are the user's.
                    ItemField.Description -> items.patch(itemId, UpdateItem(description = draft))
                    ItemField.Quantity -> items.setQuantity(itemId, checkNotNull(quantity))
                    // A cleared field REMOVES the number, which travels as an explicit JSON null
                    // (`NullableField.NUMBER`) and not as an omitted field; `setNumber` owns that split.
                    ItemField.Number -> items.setNumber(itemId, draft.trim().ifBlank { null })
                }
            finishWrite(result, closeEditor = true)
        }
    }

    /**
     * A refusal the screen makes without a request (6.7): the draft stays, the editor stays, and the field node
     * says why. `saveTag`'s two local refusals take the same shape — nothing here may leave `Save` inert and
     * silent.
     */
    private fun rejectField(
        field: ItemField,
        message: String,
    ) {
        _state.update { it.copy(fieldErrors = mapOf(field.wire to message)) }
    }

    // --- properties (read-modify-write, 5.8) ---

    fun addProperty() {
        if (!_state.value.editable || _state.value.busy) return
        val index = _state.value.properties.size
        _state.update {
            it.copy(
                property = PropertyDraft(index, null, "", ""),
                editing = null,
                tagDraft = "",
                fieldErrors = emptyMap(),
            )
        }
        setDirty(true)
    }

    fun editProperty(index: Int) {
        if (!_state.value.editable || _state.value.busy) return
        val (key, value) = _state.value.properties.getOrNull(index) ?: return
        _state.update {
            it.copy(
                property = PropertyDraft(index, key, key, value),
                editing = null,
                tagDraft = "",
                fieldErrors = emptyMap(),
            )
        }
        setDirty(true)
    }

    fun setPropertyKey(key: String) {
        _state.update { it.copy(property = it.property?.copy(key = key)) }
    }

    fun setPropertyValue(value: String) {
        _state.update { it.copy(property = it.property?.copy(value = value)) }
    }

    private fun saveProperty() {
        val draft = _state.value.property ?: return
        if (_state.value.busy) return
        // Not a silent return. `save()` dispatches here while the editor is open and `dirty` stays true either
        // way, so a blank key left **Save** a live button that did nothing at all: no request, no field error,
        // no banner, no hairline, and a Save / Cancel bar that never went away. `saveTag` routes its two local
        // refusals to `fieldErrors`; this is the same refusal, on the node `PropertiesBlock` composes for it.
        if (draft.key.isBlank()) {
            _state.update { it.copy(fieldErrors = mapOf(PROPERTIES_FIELD to PROPERTY_NEEDS_A_KEY)) }
            return
        }
        _state.update { it.copy(busy = true, error = null, fieldErrors = emptyMap()) }
        setDirty(false)
        viewModelScope.launch {
            val key = draft.key.trim()
            val previous = draft.originalKey
            val result =
                if (previous != null && previous != key) {
                    items.setProperties(itemId) { fresh -> fresh - previous + (key to draft.value) }
                } else {
                    items.setProperty(itemId, key, draft.value)
                }
            finishWrite(result, closeEditor = true)
        }
    }

    fun removeProperty(key: String) {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch { finishWrite(items.removeProperty(itemId, key), closeEditor = false) }
    }

    // --- tags ---

    fun removeTag(tag: String) {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch { finishWrite(items.removeTag(itemId, tag), closeEditor = false) }
    }

    /** 4.5: the Tag field. Typed, pasted, or filled from a QR payload (task 12) — one string, one write. */
    fun setTagDraft(text: String) {
        if (!_state.value.editable) return
        val was = _state.value.tagDraft.isNotBlank()
        _state.update { it.copy(tagDraft = text, editing = null, property = null) }
        // Only on the edge: setDirty(false) also sends FieldSettled, which releases a queued scan.
        if (text.isNotBlank() != was) setDirty(text.isNotBlank())
    }

    private fun saveTag() {
        val raw = _state.value.tagDraft
        if (_state.value.busy || !_state.value.editable) return
        when (val checked = CodePayload.normalise(raw)) {
            is CodePayload.Result.Refused ->
                _state.update { it.copy(fieldErrors = mapOf(TAGS_FIELD to checked.message)) }
            is CodePayload.Result.Tag -> {
                // A tag this item already has is refused locally; a tag held by *another* item never is —
                // TagIndex is a guess and Global Constraints forbid a write decision on one, so the 409 is the
                // authority (see `applyError`).
                if (checked.value in _state.value.tags) {
                    _state.update { it.copy(fieldErrors = mapOf(TAGS_FIELD to ALREADY_ON_THIS_ITEM)) }
                    return
                }
                _state.update { it.copy(busy = true, error = null, fieldErrors = emptyMap()) }
                setDirty(false)
                viewModelScope.launch { finishWrite(items.addTag(itemId, checked.value), closeEditor = true) }
            }
        }
    }

    /** Enters `Linking(itemId)` (5.9): the next scan goes to `LinkTagController`, the banner shows meanwhile. */
    fun addTagByScan() {
        if (!_state.value.editable) return
        // Step 12 composes this button only while the field is empty, so this is the invariant in code, not a
        // path: `Linking` must never be armed from a dirty context or the reducer queues the read instead
        // (07-scan-pipeline.md) and `state.linking` goes false, taking the banner and its Cancel with it.
        // setDirty writes the flag before it sends anything, and `input()` is FIFO on the one state dispatcher,
        // so FieldSettled is reduced before AddTagByScan.
        if (_state.value.tagDraft.isNotBlank()) {
            _state.update { it.copy(tagDraft = "") }
            setDirty(false)
        }
        pipeline.input(ScanInput.AddTagByScan(itemId))
    }

    fun cancelLinking() {
        pipeline.input(ScanInput.Cancel)
    }

    // --- thumb bar ---

    /** **Put things in this**: the box projection is built from the item and its crumbs; no `GET` is needed. */
    fun stowInto() {
        val item = _state.value.item ?: return
        if (!_state.value.editable) return
        pipeline.input(
            ScanInput.StowIntoItem(BoxRef(item.id, item.name, _state.value.crumbs)),
        )
    }

    /**
     * **Take out of box** (design review r2, P1-5; the web's has always been on every item): one PATCH with the
     * explicit `parent_id: null` through [ItemRepository.move], which drops the cached lists both levels show,
     * then `fetch()`, so the locate chip reads "Top level". A no-op at the top level, where the menu omits it.
     */
    fun takeOut() {
        if (!_state.value.editable || _state.value.busy || _state.value.item?.parentId == null) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = items.move(itemId, null)) {
                is ApiResult.Ok -> fetch()
                is ApiResult.Err -> applyError(result.error)
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** `DELETE`, then `fetch()`, so the screen re-renders in place as the trashed variant (4.5, 11.6). */
    fun trash() {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = items.trash(itemId)) {
                is ApiResult.Ok -> fetch()
                is ApiResult.Err -> applyError(result.error)
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** The restore body has no `path` (API section 8) and may have re-parented the item, so refetch. */
    fun restore() {
        if (!_state.value.canEdit || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = items.restore(itemId)) {
                is ApiResult.Ok -> fetch()
                is ApiResult.Err -> applyError(result.error)
            }
            _state.update { it.copy(busy = false) }
            loadChildren()
        }
    }

    /** A re-scan of the open item, or an open that resolves to it (section 4): the header flashes for 600 ms. */
    fun flash() {
        flashJob?.cancel()
        flashJob =
            viewModelScope.launch {
                _state.update { it.copy(flashing = true) }
                delay(FLASH_MS)
                _state.update { it.copy(flashing = false) }
            }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    // --- added from a new-item form (#378) ---

    /** The route said [n] were just added here. Once per visit: a recomposition does not bring **Undo** back. */
    fun showAdded(n: Int) {
        if (n > 0) _state.update { if (it.added == null) it.copy(added = AddedLine(n)) else it }
    }

    /** **Undo**: the same relative change, negated -- never the old quantity written back over someone else's. */
    fun undoAdd() {
        val line = _state.value.added ?: return
        if (line.phase != AddedLine.Phase.OFFERED) return
        _state.update { it.copy(added = line.copy(phase = AddedLine.Phase.UNDOING)) }
        viewModelScope.launch {
            when (val result = items.addToQuantity(itemId, -line.n)) {
                is ApiResult.Ok -> {
                    haptics.play(Feedback.CORRECTED)
                    _state.update {
                        it.copy(item = result.value, added = line.copy(phase = AddedLine.Phase.UNDONE))
                    }
                }

                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    _state.update { it.copy(added = line.copy(phase = AddedLine.Phase.UNDO_FAILED)) }
                }
            }
        }
    }

    // --- shared write tail ---

    private fun finishWrite(
        result: ApiResult<ItemDto>,
        closeEditor: Boolean,
    ) {
        when (result) {
            is ApiResult.Ok -> {
                _state.update {
                    it.copy(
                        item = result.value,
                        busy = false,
                        error = null,
                        fieldErrors = emptyMap(),
                        editing = if (closeEditor) null else it.editing,
                        property = if (closeEditor) null else it.property,
                        draft = if (closeEditor) "" else it.draft,
                        tagDraft = if (closeEditor) "" else it.tagDraft,
                    )
                }
                refresh()
            }
            is ApiResult.Err -> {
                applyError(result.error)
                // This write is over, so this is where its `busy` is cleared — `applyError` no longer does it
                // for anyone; see the note there.
                _state.update { it.copy(busy = false) }
                // `saveField` and `saveProperty` settle the field before the request goes out, so a queued scan
                // is not held by a write in flight. A refusal leaves the editor open (6.7), which is unsaved
                // input again: report it, or the next scan lands on a field the user is still holding.
                setDirty(_state.value.dirty)
            }
        }
    }

    // --- the purchase (#377, Task 22) ---

    /** The whole purchase, replaced (never merged); null deletes it. */
    fun savePurchase(write: PurchaseWrite?) {
        if (!_state.value.editable || _state.value.purchaseBusy) return
        _state.update { it.copy(purchaseBusy = true, purchaseError = null) }
        viewModelScope.launch {
            when (val result = items.setPurchase(itemId, write)) {
                is ApiResult.Ok -> _state.update { it.copy(item = result.value, purchaseBusy = false) }
                is ApiResult.Err -> _state.update { it.copy(purchaseBusy = false, purchaseError = result.error) }
            }
        }
    }

    /**
     * **Attach receipt**: a photo or a PDF stored as this item's receipt, with NO AI call -- `POST receipts`, then
     * the purchase it already had with the new id. Free on every plan.
     */
    fun attachReceipt(bytes: ByteArray?) {
        val repo = receipts ?: return
        val inv = active.id ?: return
        if (bytes == null || !_state.value.editable || _state.value.purchaseBusy) return
        _state.update { it.copy(purchaseBusy = true, purchaseError = null) }
        viewModelScope.launch {
            val source = (sharedReceipt(bytes, null, compress) as? SharedReceipt.Ready)?.source
            if (source == null) {
                _state.update { it.copy(purchaseBusy = false, purchaseError = UNREADABLE) }
                return@launch
            }
            val had = _state.value.item?.purchase
            val body =
                ReceiptCreate(
                    source = source,
                    shop = had?.shop,
                    purchasedOn = had?.purchasedOn,
                    currency = had?.currency,
                )
            val made =
                when (val r = repo.store(inv, body)) {
                    is ApiResult.Ok -> r.value
                    is ApiResult.Err -> return@launch _state.update {
                        it.copy(
                            purchaseBusy = false,
                            purchaseError = r.error,
                        )
                    }
                }
            when (val result = items.setPurchase(itemId, purchaseWriteOf(had).copy(receiptId = made.id))) {
                is ApiResult.Ok -> _state.update { it.copy(item = result.value, purchaseBusy = false) }
                is ApiResult.Err -> _state.update { it.copy(purchaseBusy = false, purchaseError = result.error) }
            }
        }
    }

    /** **Delete receipt**: the document goes, the purchase details stay (the server clears the reference). */
    fun deleteReceipt() {
        val repo = receipts ?: return
        val inv = active.id ?: return
        val id =
            _state.value.item
                ?.purchase
                ?.receiptId ?: return
        if (!_state.value.editable || _state.value.purchaseBusy) return
        _state.update { it.copy(purchaseBusy = true, purchaseError = null) }
        viewModelScope.launch {
            when (val result = repo.delete(inv, id)) {
                is ApiResult.Ok -> {
                    fetch()
                    _state.update { it.copy(purchaseBusy = false) }
                }
                is ApiResult.Err -> _state.update { it.copy(purchaseBusy = false, purchaseError = result.error) }
            }
        }
    }

    /** **Receipt**: the document's bytes for the viewer. Editors and owners only, here and on the server. */
    fun openReceipt() {
        val repo = receipts ?: return
        val inv = active.id ?: return
        val id =
            _state.value.item
                ?.purchase
                ?.receiptId ?: return
        if (!_state.value.canEdit || _state.value.purchaseBusy) return
        _state.update { it.copy(purchaseBusy = true, purchaseError = null) }
        viewModelScope.launch {
            when (val result = repo.document(inv, id)) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(
                            purchaseBusy = false,
                            receiptView = ReceiptView.of(id, result.value),
                        )
                    }
                is ApiResult.Err -> _state.update { it.copy(purchaseBusy = false, purchaseError = result.error) }
            }
        }
    }

    fun closeReceipt() = _state.update { it.copy(receiptView = null) }

    /** The inventory's default warranty (#377), applied when a purchase date is entered and none is set. */
    val defaultWarrantyMonths: Int get() =
        active.current.value?.defaultWarrantyMonths
            ?: ReceiptViewModel.DEFAULT_WARRANTY_MONTHS

    /**
     * 6.7: a 404 naming the item is "that item is gone"; a 404 naming the inventory was already reported to
     * `ActiveInventory` by the repository (6.8) and is only a banner here; 422 lands on the field nodes, and a
     * field no node carries on the error line.
     *
     * It does **not** clear `busy`. `busy` belongs to the write that set it, and only that write's tail clears
     * it — `finishWrite`, `trash()` and `restore()` each do. This is also reached from `fetch()` and
     * `loadChildren()`, which are background reads running concurrently with a write: a children `GET` that
     * failed while a `DELETE` was in flight used to re-enable **Trash** under the banner, and the second hold
     * sent a second `DELETE` that 404s — leaving the screen saying "That item is gone" about an item that is in
     * the trash and restorable.
     */
    private fun applyError(error: TaldroError) {
        when {
            error is TaldroError.NotFound && error.resource != ErrorParser.RESOURCE_INVENTORY ->
                _state.update { it.copy(gone = true, error = null, loading = false) }
            // 4.5: a tag the server says is on another item is the Tag field's answer, not the banner's.
            //
            // Tags and numbers share one namespace and therefore ONE error code (API section 9), so the code
            // alone cannot say which control was refused. `editing` can: the Number editor is still open when
            // this lands, because `saveField` leaves it open for a refusal (6.7).
            error is TaldroError.TagTaken ->
                _state.update {
                    val field = if (it.editing == ItemField.Number) NUMBER_FIELD else TAGS_FIELD
                    val message =
                        if (field == NUMBER_FIELD) numberTakenMessage(error.tag) else TAG_ON_ANOTHER_ITEM
                    it.copy(fieldErrors = mapOf(field to message), error = null, loading = false)
                }
            // Nothing holds a retired string, so there is no holder to name — and the inventory's own setting
            // is what decides it, which is why the message points at the setting rather than at an item.
            error is TaldroError.NumberRetired ->
                _state.update {
                    it.copy(
                        fieldErrors = mapOf(NUMBER_FIELD to numberRetiredMessage(error.tag)),
                        error = null,
                        loading = false,
                    )
                }
            // The counter has walked the whole range. It answers the Number field because that field is the
            // way out of it: a custom number is accepted whatever the counter has left (API section 9).
            error is TaldroError.NumbersExhausted ->
                _state.update {
                    it.copy(
                        fieldErrors = mapOf(NUMBER_FIELD to NUMBERS_EXHAUSTED_MESSAGE),
                        error = null,
                        loading = false,
                    )
                }
            error is TaldroError.Validation -> _state.update { it.withValidation(error) }
            else -> _state.update { it.copy(error = error, loading = false) }
        }
        if (error !is TaldroError.Validation) haptics.play(Feedback.ERROR)
    }

    /**
     * Only the three `ItemField.wire` names have an `item.fieldError.<field>` node. A property write is refused
     * on `properties.<key>`, a name that varies with the data, so every such field goes to the banner as
     * `field: message` — 6.7's "unmapped fields into the screen's error line" — or the refusal would show
     * nowhere.
     */
    private fun ItemUiState.withValidation(rejected: TaldroError.Validation): ItemUiState {
        val (onNode, unmapped) =
            rejected.fields.partition { f ->
                // `tags` has a node too since 4.5 gave the screen a Tag field; without it a 422 naming `tags`
                // would fall into `unmapped` and render on the banner instead of `item.fieldError.tags`.
                f.field == TAGS_FIELD || ItemField.entries.any { it.wire == f.field }
            }
        val message = unmapped.joinToString("; ") { "${it.field}: ${it.message}" }.ifEmpty { rejected.message }
        return copy(
            fieldErrors = onNode.associate { it.field to it.message },
            error = if (onNode.isNotEmpty() && unmapped.isEmpty()) null else rejected.copy(message = message),
            loading = false,
        )
    }

    /**
     * The screen's edit state is one half of `ScanContext` (section 4). The view model writes it itself so the
     * context is already clean when `FieldSettled` releases a queued scan; a composition-driven callback would
     * race the input. `FieldSettled` is sent only on the edge from dirty to clean: `onResume()` re-reports the
     * same value on every return to the top, and a settled field must not be announced twice.
     */
    private fun setDirty(dirty: Boolean) {
        val was = scanContext.value.dirty
        scanContext.update { it.copy(dirty = dirty) }
        if (was && !dirty) pipeline.input(ScanInput.FieldSettled)
    }

    companion object {
        /** A file that is neither a JPEG, a PNG nor a PDF, refused before anything is sent. */
        private val UNREADABLE: TaldroError = TaldroError.UnsupportedMedia(null, ReceiptCopy.FAILED, null)

        /** How often the print note asks after its job (decided question 24). */
        const val POLL_MS = 5_000L

        const val FLASH_MS = 600L
        const val LEVEL_LIMIT = 1000
        const val MAX_QUANTITY = 1_000_000

        /** The API's field name for the tag list, and the two refusals the screen makes without a request. */
        const val TAGS_FIELD = "tags"
        const val ALREADY_ON_THIS_ITEM = "This item already has that tag"
        const val TAG_ON_ANOTHER_ITEM = "That tag is on another item"

        /** The number editor's node, and the API's own 422 field name, so a server refusal needs no mapping. */
        const val NUMBER_FIELD = "number"
        const val NUMBER_TOO_LONG = "A number is at most $NUMBER_MAX_LENGTH characters"

        /**
         * The property editor's own error node. A *server* refusal names `properties.<key>`, which varies with
         * the data and has no node — `withValidation` still sends those to the banner. This is the local
         * refusal, and it belongs beside the row being edited.
         */
        const val PROPERTIES_FIELD = "properties"
        const val PROPERTY_NEEDS_A_KEY = "Give the property a name"
        const val QUANTITY_NEEDS_A_NUMBER = "Enter a whole number"
    }
}

/** A stored receipt as the item screen shows it: an image drawn, text in a monospace block, a PDF handed off. */
class ReceiptView(
    val id: String,
    val bytes: ByteArray,
    val kind: Sniffed,
) {
    val mime: String get() =
        when (kind) {
            Sniffed.PDF -> "application/pdf"
            Sniffed.IMAGE -> "image/jpeg"
            Sniffed.OTHER -> "text/plain"
        }

    companion object {
        fun of(
            id: String,
            bytes: ByteArray,
        ): ReceiptView = ReceiptView(id, bytes, sniff(bytes))
    }
}
