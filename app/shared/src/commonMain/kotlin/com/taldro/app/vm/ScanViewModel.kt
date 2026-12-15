package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.role
import com.taldro.app.index.IndexEntry
import com.taldro.app.index.IndexState
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.scan.TagScanner
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeRow
import com.taldro.app.tape.countingRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the sheet host renders; task 8 composes `ResolveSheet` from it.
 *
 * [place] is the headline (redesign 4.1): the ancestors, root first, in one of 4.3's three states. [strip] is
 * the place strip — a scanned box's children, or a scanned thing's siblings — or null when there is nothing
 * honest to show. Both are read from the local `TagIndex` snapshot on the frame the sheet opens and cost no
 * request (4.2); the server's `ItemDetail.path` replaces [place] behind them.
 */
data class SheetModel(
    val state: ScanState,
    val place: SheetPath,
    val strip: SheetStrip?,
    val writesEnabled: Boolean,
    val viewer: Boolean,
    val error: TaldroError?,
    /** A scan is waiting behind this sheet (5.9); the body shows the queued chip and disables what it must. */
    val queued: Boolean = false,
    /**
     * The active inventory's `numbering` (API section 9). It decides ONE line: what the create field's empty
     * **Number** box will do. `required: false` in the document for fixture reasons while the API always sends
     * it, so a missing one is a gap rather than a state — and the fallback is the API's own default, `auto`.
     * Reading an absent value as `off` would promise no number on an inventory that numbers every item.
     */
    val numbering: Numbering = Numbering.AUTO,
    /** The counter's next value, so the create field's helper line can NAME the number rather than promise one. */
    val nextNumber: Int = 0,
)

/**
 * App-scoped (it lives in `AppGraph`), because the sheet is hosted above the `NavHost` (spec 5.1). It owns
 * the one collection of `TagScanner.tags` for the life of the graph and forwards UI actions as `ScanInput`.
 */
@Suppress("LongParameterList")
class ScanViewModel(
    private val pipeline: ScanPipeline,
    private val tagScanner: TagScanner,
    // task 12: `CameraPanel` on Scan reads this to bind the preview and collect decoded codes.
    val codeScanner: CodeScanner?,
    private val tapeStore: Tape,
    private val tagIndex: TagIndex,
    private val active: ActiveInventory,
    private val items: ItemRepository,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    private val scanContext: MutableStateFlow<ScanContext>,
) : ViewModel() {
    val state: StateFlow<ScanState> = pipeline.state
    val status: StateFlow<String?> = pipeline.status
    val navigation: SharedFlow<ScanEffect> = pipeline.navigation
    val scanner: StateFlow<ScannerState> = tagScanner.state
    val index: StateFlow<IndexState> = tagIndex.state
    val inventory: StateFlow<InventorySummary?> = active.current
    val tape: StateFlow<List<TapeRow>> = tapeStore.rows

    /** The current Stow session's rows, newest first; `stow.count` counts `Done` and `Undoing` in it. */
    val stowRows: StateFlow<List<TapeRow>> =
        combine(tapeStore.rows, tapeStore.currentSession) { rows, session ->
            rows.filter { it.session == session }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val stowCount: StateFlow<Int> =
        stowRows.map { it.countingRows() }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The strip on `Scan` idle counts the same statuses across the whole Tape (5.6). */
    val sessionCount: StateFlow<Int> =
        tapeStore.rows.map { it.countingRows() }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The newest failed row, which is what the idle banner and its Retry address. */
    val banner: StateFlow<TapeRow?> =
        tapeStore.rows
            .map { rows -> rows.firstOrNull { it.status is RowStatus.Failed } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The newest row the SHEET has to explain. Wider than [banner] by exactly one status: a REFUSAL. The idle
     * banner is about faults the user can retry, but the sheet is where the person is standing when a create
     * comes back 409 `tag_taken`, and it showed them nothing at all (review of #113).
     */
    private val sheetRow: StateFlow<TapeRow?> =
        tapeStore.rows
            .map { rows -> rows.firstOrNull { it.status is RowStatus.Failed || it.status is RowStatus.Refused } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    val sheet: StateFlow<SheetModel?> =
        combine(pipeline.state, active.current, sheetRow) { state, inventory, row ->
            model(state, inventory, sheetBannerError(row?.status) { id -> holderName(id) })
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _renameError = MutableStateFlow<TaldroError?>(null)

    /** The last inline rename the server refused (`stow.banner`). Cleared when the user tries again. */
    val renameError: StateFlow<TaldroError?> = _renameError.asStateFlow()

    // There is no re-arm collector in this class: `Stowing × Performed → [Arm]` is performed by the pipeline,
    // which holds the `TagScanner`, and a second performer would arm twice per row.
    init {
        // The one collection of the scanner for the life of AppGraph (7.1); the camera feeds task 12.
        scope.launch { tagScanner.tags.collect { pipeline.submit(it) } }
        // The banner belongs to the session that produced it, and a refusal can arrive on either side of that
        // session's end: `Done` answers `Idle` without cancelling anything, so a rename PATCH already on the
        // drain keeps going and refuses afterwards. So both ends are closed. Raising it is guarded by the state
        // the refusal lands in — a banner raised outside Stow would belong to no session, and nothing would
        // clear it — and leaving Stow clears one raised inside, so the next session neither opens showing the
        // refusal before it nor hides its own foreign banner behind it (`StowPanel` prefers `renameError`).
        scope.launch {
            pipeline.rowErrors.collect { if (pipeline.state.value.inStow()) _renameError.value = it.error }
        }
        scope.launch { pipeline.state.collect { if (!it.inStow()) _renameError.value = null } }
    }

    fun input(i: ScanInput) = pipeline.input(i)

    fun submitManual(value: String) = pipeline.submit(ScannedTag(value, ScanSource.MANUAL, clock.now()))

    /** Look up's **All inventories**: the same typed scan, asked of every inventory ([ScannedTag.everywhere]). */
    fun submitEverywhere(value: String) =
        pipeline.submit(ScannedTag(value, ScanSource.MANUAL, clock.now(), everywhere = true))

    /**
     * Opens a scanning session on a platform whose scanner is session-modal (spec 7.5) — what the **Tap to
     * scan** primary does. Idempotent by the `TagScanner` contract: on Android, where the radio is already
     * `Armed`, this is a no-op, and nothing composes the control that calls it, because no Android scanner
     * ever reports `RequiresGesture`.
     */
    fun rearm() {
        scope.launch { tagScanner.arm() }
    }

    /** task 12: a decoded QR enters the pipeline exactly like an NFC tag, with its own `ScanSource`. */
    fun submitScanned(tag: ScannedTag) = pipeline.submit(tag)

    fun retryRow(id: RowId) = pipeline.retry(id)

    fun undoRow(id: RowId) = pipeline.undo(id)

    /** 5.9 `Stowing × Rename`. The PATCH runs on the drain, so it never overlaps a stow write. */
    fun rename(
        id: RowId,
        name: String,
    ) {
        _renameError.value = null
        pipeline.input(ScanInput.Rename(id, name.trim()))
    }

    /** The Stow banner's HoldToConfirm Switch (4.3). The pipeline attaches the refused tag (5.9). */
    fun switchInventory(inventoryId: String) = pipeline.input(ScanInput.SwitchInventory(inventoryId))

    /** The name behind a `Refused(TagTaken)` row's holder, for the row's Open line; null when unindexed. */
    fun holderName(itemId: String): String? = tagIndex.byId(itemId)?.name

    /**
     * Section 4 and 5.9: the Stow panel's rename field is this screen's unsaved input. The view model writes the
     * dirty half of `AppGraph.scanContext` itself, as `ItemViewModel` does, so the context is already clean when
     * `FieldSettled` releases a scan queued behind the field; a flag that reached the pipeline a frame later would
     * queue that scan again. `ScanContextProvider` forwards the change itself as `ContextChanged` (task 7).
     */
    fun setDirty(dirty: Boolean) {
        scanContext.update { it.copy(dirty = dirty) }
        if (!dirty) pipeline.input(ScanInput.FieldSettled)
    }

    /**
     * The sheet [state] would render, as [sheet] composes it. `internal` for the same reason `sheetBack` is:
     * the place block and the place strip are the decisions worth pinning, and the `combine` above them is
     * plumbing a test would only be re-implementing.
     */
    internal fun sheetFor(state: ScanState): SheetModel? = model(state, active.current.value, error = null)

    private fun model(
        state: ScanState,
        inventory: InventorySummary?,
        error: TaldroError?,
    ): SheetModel? {
        val viewer = inventory?.role()?.canEdit == false
        val numbering = inventory?.numbering ?: Numbering.AUTO
        val nextNumber = inventory?.nextNumber ?: 0
        return when (state) {
            // Nothing opens for a re-scan of the item on top (5.9); a provisional sheet cannot write (5.4).
            is ScanState.Provisional ->
                if (state.silent) {
                    null
                } else {
                    SheetModel(
                        state = state,
                        place = localPath(state.guess.itemId, server = null),
                        strip =
                            stripAround(
                                self = state.guess.tile(scanned = true),
                                parentId = state.guess.parentId,
                                childCount = state.guess.childCount,
                            ),
                        writesEnabled = false,
                        viewer = viewer,
                        error = null,
                    )
                }
            is ScanState.Resolving ->
                if (state.skeleton) {
                    SheetModel(state, SheetPath.Building, null, writesEnabled = false, viewer, null)
                } else {
                    null
                }
            is ScanState.Resolved ->
                SheetModel(
                    state,
                    place(state),
                    strip(state),
                    !viewer,
                    viewer,
                    error,
                    numbering = numbering,
                    nextNumber = nextNumber,
                )
            is ScanState.Failed ->
                SheetModel(state, SheetPath.NotRecorded, null, writesEnabled = false, viewer, state.error)
            // A queued scan keeps the sheet it interrupted, whichever variant that is (5.9, N7).
            is ScanState.Queued ->
                (state.resume as? ScanState.Resolved)
                    ?.let { model(it, inventory, error)?.copy(queued = true) }
            else -> null
        }
    }

    /**
     * Redesign 4.1 and 4.3. A live hit shows the chain — the server's once it has landed, the index's until
     * then, a skeleton while neither has it. A trashed hit and a tag held elsewhere have no chain in this
     * inventory and say so in words rather than with a blank line.
     */
    private fun place(state: ScanState.Resolved): SheetPath =
        when (val r = state.resolution) {
            is Resolution.Here -> localPath(r.item.id, state.path, state.pathUnavailable)
            else -> SheetPath.NotRecorded
        }

    private fun strip(state: ScanState.Resolved): SheetStrip? =
        (state.resolution as? Resolution.Here)
            ?.item
            ?.let { item ->
                val self = StripTile(item.id, item.name, item.image?.thumbUrl, scanned = true)
                stripAround(self, item.parentId, item.childCount.toInt())
            }

    /**
     * The `path` the server sent wins outright — it is the truth and it carries ids. Until it lands the index
     * answers from its own snapshot, and the three outcomes are kept apart: an item the index holds with no
     * parent IS at the top level, an item whose chain the index cannot complete is still LOADING as far as the
     * reader is concerned (the single-item GET behind the sheet will say), and neither is a blank line.
     */
    private fun localPath(
        itemId: String,
        server: List<PathEntry>?,
        unavailable: Boolean = false,
    ): SheetPath {
        if (server != null) return SheetPath.Known(server)
        // `Building` is a promise that something is still coming. Once the GET behind the sheet has failed
        // nothing is, so the honest answer is the one 4.3 already has words for.
        val pending = if (unavailable) SheetPath.NotRecorded else SheetPath.Building
        val entry = tagIndex.byId(itemId) ?: return pending
        if (entry.parentId == null) return SheetPath.Known(emptyList())
        val chain = tagIndex.path(itemId)
        return if (chain.isEmpty()) pending else SheetPath.Known(chain)
    }

    /**
     * Redesign 4.1, item 5. A box shows what is inside it; anything else shows what shares its box, with the
     * scanned thing first so the reader finds it without reading. Null rather than an empty strip when the
     * index cannot answer — a heading over nothing is worse than no heading.
     *
     * [self] comes from the scan — the lookup's item or the index's guess — and never from a second index
     * read: a thing created on another device a minute ago is not in this phone's index yet, and its box's
     * other contents still are.
     */
    private fun stripAround(
        self: StripTile,
        parentId: String?,
        childCount: Int,
    ): SheetStrip? {
        val itemId = self.itemId
        if (childCount > 0) {
            val tiles = tagIndex.childrenOf(itemId).take(SheetStrip.MAX_TILES).map { it.tile(scanned = false) }
            return if (tiles.isEmpty()) null else SheetStrip("Inside this — $childCount", tiles)
        }
        val siblings =
            tagIndex
                .childrenOf(parentId)
                .filter { it.itemId != itemId }
                .take(SheetStrip.MAX_TILES - 1)
                .map { it.tile(scanned = false) }
        if (siblings.isEmpty()) return null
        val parentName = parentId?.let { tagIndex.byId(it)?.name }
        val heading =
            when {
                parentId == null -> "Also at the top level"
                parentName != null -> "Also in $parentName"
                // The siblings are real — they name this parent — but the index has not got the box itself.
                else -> "Also in the same box"
            }
        return SheetStrip(heading, listOf(self) + siblings)
    }

    private fun IndexEntry.tile(scanned: Boolean) =
        StripTile(itemId = itemId, name = name, thumbUrl = thumbUrl, scanned = scanned)

    /** `Stowing`, or a scan waiting behind the Stow panel's rename field (5.9) — the two states it composes. */
    private fun ScanState.inStow(): Boolean =
        this is ScanState.Stowing || (this as? ScanState.Queued)?.resume is ScanState.Stowing

    /** Kept so task 8's sheet can read an item the machine has not folded in yet. */
    internal fun repository(): ItemRepository = items

    /** Kept so task 13's Settings can report the role the sheet hides controls for. */
    internal fun role(): Role? = active.current.value?.role()
}
