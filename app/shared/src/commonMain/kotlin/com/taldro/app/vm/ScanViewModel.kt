package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.role
import com.taldro.app.index.IndexState
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodeScanner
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
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the sheet host renders; task 8 composes `ResolveSheet` from it. */
data class SheetModel(
    val state: ScanState,
    val path: List<String>?,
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
    private val codeScanner: CodeScanner?,
    private val tapeStore: Tape,
    private val tagIndex: TagIndex,
    private val active: ActiveInventory,
    private val items: ItemRepository,
    private val clock: AppClock,
    private val scope: CoroutineScope,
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

    init {
        // The one collection of the scanner for the life of AppGraph (7.1); the camera feeds task 12.
        scope.launch { tagScanner.tags.collect { pipeline.submit(it) } }
    }

    fun input(i: ScanInput) = pipeline.input(i)

    fun submitManual(value: String) = pipeline.submit(ScannedTag(value, ScanSource.MANUAL, clock.now()))

    fun retryRow(id: RowId) = pipeline.retry(id)

    fun undoRow(id: RowId) = pipeline.undo(id)

    fun rename(
        id: RowId,
        name: String,
    ) = pipeline.input(ScanInput.Rename(id, name))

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

    /** The parent's name from the index, rendered until the single-item GET brings the full path (4.4). */
    private fun parentPath(parentId: String?): List<String>? =
        parentId?.let { id -> tagIndex.byId(id)?.name?.let { listOf(it) } }

    /** Kept so task 12 can bind the camera without changing the constructor. */
    internal fun codeScannerOrNull(): CodeScanner? = codeScanner

    /** Kept so task 8's sheet can read an item the machine has not folded in yet. */
    internal fun repository(): ItemRepository = items

    /** Kept so task 13's Settings can report the role the sheet hides controls for. */
    internal fun role(): Role? = active.current.value?.role()
}
