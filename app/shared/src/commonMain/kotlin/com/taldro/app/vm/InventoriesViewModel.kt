package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.InventoryGone
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionNotice
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanContext
import com.taldro.app.plan.PlanCopy
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.repo.ImportRepository
import com.taldro.app.repo.InventoryRepository
import com.taldro.app.ui.text.ImportCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InventoriesUiState(
    val inventories: List<InventorySummary> = emptyList(),
    val activeId: String? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val creating: Boolean = false,
    val createName: String = "",
    val joining: Boolean = false,
    val joinCode: String = "",
    val preview: InvitePreview? = null,
    val reason: String? = null,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
    /** The name of the archive the person chose, or null when they have not chosen one yet. */
    val importFile: String? = null,
    /** True only while the archive is going up, which is what the button says `Importing…` for. */
    val importBusy: Boolean = false,
    val importStatus: String? = null,
    val importError: String? = null,
) {
    /** No inventories and no refresh in flight: the `inventories.empty` node (4.2). */
    val empty: Boolean get() = inventories.isEmpty() && !loading

    /** Back goes to Scan only while an inventory is active; otherwise it is disabled (4.2). */
    val canGoBack: Boolean get() = activeId != null
}

sealed interface InventoriesEvent {
    /** An inventory became active: the screen pops to Scan. */
    data object Selected : InventoriesEvent
}

/**
 * The Inventories screen (spec 4.2). The list is `Session.inventories` — the session owns it and keeps the
 * `inventories` cache entry in step (6.2) — and create, preview, join and leave go through the repository.
 * `scope` is the test seam: production passes nothing and gets `viewModelScope`.
 */
class InventoriesViewModel(
    private val session: Session,
    private val repo: InventoryRepository,
    private val active: ActiveInventory,
    private val imports: ImportRepository,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scope ?: viewModelScope

    private val _uiState = MutableStateFlow(InventoriesUiState())
    val uiState: StateFlow<InventoriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<InventoriesEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<InventoriesEvent> = _events.asSharedFlow()

    private var previewJob: Job? = null

    /**
     * The archive the person chose, held between the two taps. It is a handle on somebody's storage
     * provider and not data, so it lives here and not in the ui state; [ImportRepository] closes it when it
     * has sent it, a second choice closes the one it replaces, and [onCleared] closes one nobody confirmed.
     */
    private var picked: FileHandle? = null

    init {
        this.scope.launch {
            combine(session.inventories, active.current, session.notice) { list, current, notice ->
                Triple(list, current, notice)
            }.collect { (list, current, notice) ->
                _uiState.update {
                    it.copy(
                        inventories = list,
                        activeId = current?.id,
                        reason = (notice as? SessionNotice.AccessLost)?.let { n -> accessLost(n.inventoryName) },
                    )
                }
            }
        }
        refresh()
    }

    fun refresh() {
        scope.launch {
            _uiState.update { it.copy(loading = true, error = null, errorMessage = null) }
            val result = session.refreshInventories()
            _uiState.update { state ->
                when (result) {
                    is ApiResult.Ok -> state.copy(loading = false)
                    is ApiResult.Err -> state.copy(loading = false).withError(result.error)
                }
            }
        }
    }

    fun select(id: String) =
        busy {
            try {
                session.selectInventory(id)
                _events.emit(InventoriesEvent.Selected)
            } catch (gone: InventoryGone) {
                // A row that vanished between render and tap, and never the active one — 6.8's phase two returns
                // at once — so the rule only refetches the list and this screen redraws without the row.
                active.reportGone(gone.inventoryId)
                _uiState.update { it.withError(inventoryGone()) }
            }
        }

    fun toggleCreate() = _uiState.update { it.copy(creating = !it.creating, joining = false, error = null) }

    fun setCreateName(name: String) = _uiState.update { it.copy(createName = name) }

    fun create() =
        busy {
            val name = _uiState.value.createName.trim()
            if (name.isEmpty()) return@busy
            when (val result = repo.create(name)) {
                is ApiResult.Ok -> {
                    session.selectInventory(result.value)
                    _uiState.update { it.copy(creating = false, createName = "") }
                    _events.emit(InventoriesEvent.Selected)
                }
                is ApiResult.Err -> _uiState.update { it.withError(result.error) }
            }
        }

    fun toggleJoin() = _uiState.update { it.copy(joining = !it.joining, creating = false, error = null) }

    fun setJoinCode(code: String) {
        _uiState.update { it.copy(joinCode = code, preview = null, error = null, errorMessage = null) }
        previewJob?.cancel()
        if (code.isBlank()) return
        previewJob =
            scope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                when (val result = repo.previewInvite(code)) {
                    is ApiResult.Ok -> _uiState.update { it.copy(preview = result.value) }
                    is ApiResult.Err -> _uiState.update { it.copy(preview = null).withError(result.error) }
                }
            }
    }

    fun join() =
        busy {
            val code = _uiState.value.joinCode.trim()
            if (code.isEmpty()) return@busy
            when (val result = repo.acceptInvite(code)) {
                // Identified by the returned id only: the preview's name is not unique (4.2).
                is ApiResult.Ok -> {
                    session.selectInventory(result.value)
                    _uiState.update { it.copy(joining = false, joinCode = "", preview = null) }
                    _events.emit(InventoriesEvent.Selected)
                }
                is ApiResult.Err -> _uiState.update { it.withError(result.error, PlanContext.JOIN) }
            }
        }

    /**
     * Import, step one: choose the file. No request is made here, and that is the point -- the import spends
     * a 60 s per-user cooldown, and spending it on somebody who opens the picker and changes their mind
     * locks them out for a minute for nothing. `SettingsViewModel.exportInventory` opens its picker first
     * for the same reason.
     *
     * `null` is a cancellation, which is not an error: the line under the button goes back to saying no file
     * is chosen, and the import button is disabled again.
     */
    fun chooseImportFile(picker: FilePicker) =
        busy {
            val handle = picker.open(ZIP_MIME)
            // A second choice replaces the first, and the first is released rather than leaked.
            picked?.close()
            picked = handle
            _uiState.update { it.copy(importFile = handle?.name, importStatus = null, importError = null) }
        }

    /**
     * Import, step two: send what was chosen.
     *
     * Nothing is uploaded without this tap. The guard is not decoration for a disabled button: the button is
     * disabled while nothing is chosen, and this returns without a request anyway, so a stale tap or a
     * recomposition race cannot spend the cooldown on an empty body.
     *
     * On 201 the new inventory becomes the active one and the screen closes onto it, which is exactly what
     * [create] and [join] already do with what they made.
     */
    fun importInventory() =
        busy {
            val handle = picked ?: return@busy
            picked = null
            _uiState.update { it.copy(importBusy = true, importStatus = ImportCopy.WORKING, importError = null) }
            when (val result = imports.import(handle)) {
                is ApiResult.Ok -> {
                    val made = result.value.inventory
                    session.selectInventory(made)
                    // The sentence has to outlive this screen: `Selected` below closes Inventories onto what
                    // the import made, and a status line on a screen that is gone is a sentence nobody reads.
                    // Measured on the emulator -- the pop wins that race every time. `importStatus` is still
                    // set, because it is this screen's truth while it is still up.
                    session.announce(SessionNotice.Imported(made.name, result.value.items, result.value.photos))
                    _uiState.update {
                        it.copy(
                            importBusy = false,
                            importFile = null,
                            importStatus = ImportCopy.done(made.name, result.value.items, result.value.photos),
                        )
                    }
                    _events.emit(InventoriesEvent.Selected)
                }
                // One sentence, and the API's own words are never shown: see `ImportCopy.failure`.
                is ApiResult.Err ->
                    _uiState.update {
                        it.copy(
                            importBusy = false,
                            importFile = null,
                            importStatus = null,
                            importError = ImportCopy.failure(result.error),
                        )
                    }
            }
        }

    /**
     * A handle nobody confirmed is still an open descriptor on somebody's storage provider.
     *
     * [NonCancellable] and not [scope]: androidx cancels `viewModelScope` BEFORE it calls this, so a launch
     * on the view model's own scope here never runs at all -- a cleanup that silently does nothing is worse
     * than none. This is the same reason `ContentSink.close` runs under `NonCancellable`.
     */
    override fun onCleared() {
        val handle = picked
        picked = null
        if (handle != null) CoroutineScope(NonCancellable).launch { handle.close() }
        super.onCleared()
    }

    fun dismissReason() = session.clearNotice()

    private fun busy(block: suspend () -> Unit): Job =
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, errorMessage = null) }
            try {
                block()
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }

    /**
     * [context] words a plan refusal by where it happened (#186): only **Join** passes one. Everything else keeps
     * the error's own message, which for a plan refusal is already the plan's context-free sentence.
     */
    private fun InventoriesUiState.withError(
        error: TaldroError,
        context: PlanContext = PlanContext.NONE,
    ) = copy(error = error, errorMessage = PlanCopy.planRefusalLine(error, context) ?: error.message)

    /**
     * The client-side twin of the 404 the server would have answered: [InventoryGone] is raised without a request,
     * and every error this screen renders needs a [TaldroError] so that `inventories.errorCode` has something to say.
     */
    private fun inventoryGone() =
        TaldroError.NotFound(
            resource = ErrorParser.RESOURCE_INVENTORY,
            status = null,
            message = "That inventory is no longer available",
            requestId = null,
        )

    private fun accessLost(name: String) = "You no longer have access to $name"

    companion object {
        const val PREVIEW_DEBOUNCE_MS = 400L
    }
}
