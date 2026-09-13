package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.role
import com.taldro.app.index.IndexState
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodeScanner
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

/** What the sheet host renders; task 8 composes `ResolveSheet` from it. `path` is the ancestors, root first. */
data class SheetModel(
    val state: ScanState,
    val path: List<PathEntry>?,
    val writesEnabled: Boolean,
    val viewer: Boolean,
    val error: TaldroError?,
    /** A scan is waiting behind this sheet (5.9); the body shows the queued chip and disables what it must. */
    val queued: Boolean = false,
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

    val sheet: StateFlow<SheetModel?> =
        combine(pipeline.state, active.current, banner) { state, inventory, failed ->
            model(state, inventory, (failed?.status as? RowStatus.Failed)?.error)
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

    private fun model(
        state: ScanState,
        inventory: InventorySummary?,
        error: TaldroError?,
    ): SheetModel? {
        val viewer = inventory?.role()?.canEdit == false
        return when (state) {
            // Nothing opens for a re-scan of the item on top (5.9); a provisional sheet cannot write (5.4).
            is ScanState.Provisional ->
                if (state.silent) {
                    null
                } else {
                    SheetModel(state, parentPath(state.guess.parentId), writesEnabled = false, viewer, null)
                }
            is ScanState.Resolving ->
                if (state.skeleton) SheetModel(state, null, writesEnabled = false, viewer, null) else null
            // `path` is null until `FetchPath` has answered; the sheet renders it once the reducer holds it.
            is ScanState.Resolved -> SheetModel(state, state.path, !viewer, viewer, error)
            is ScanState.Failed -> SheetModel(state, null, writesEnabled = false, viewer, state.error)
            // A queued scan keeps the sheet it interrupted, whichever variant that is (5.9, N7).
            is ScanState.Queued ->
                (state.resume as? ScanState.Resolved)
                    ?.let { model(it, inventory, error)?.copy(queued = true) }
            else -> null
        }
    }

    /** `Stowing`, or a scan waiting behind the Stow panel's rename field (5.9) — the two states it composes. */
    private fun ScanState.inStow(): Boolean =
        this is ScanState.Stowing || (this as? ScanState.Queued)?.resume is ScanState.Stowing

    /** The parent from the index, rendered until the single-item GET brings the full path (4.4). */
    private fun parentPath(parentId: String?): List<PathEntry>? =
        parentId?.let { id -> tagIndex.byId(id)?.let { listOf(PathEntry(id = it.itemId, name = it.name)) } }

    /** Kept so task 8's sheet can read an item the machine has not folded in yet. */
    internal fun repository(): ItemRepository = items

    /** Kept so task 13's Settings can report the role the sheet hides controls for. */
    internal fun role(): Role? = active.current.value?.role()
}
