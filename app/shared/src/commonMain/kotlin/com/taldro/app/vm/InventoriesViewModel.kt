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
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scope ?: viewModelScope

    private val _uiState = MutableStateFlow(InventoriesUiState())
    val uiState: StateFlow<InventoriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<InventoriesEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<InventoriesEvent> = _events.asSharedFlow()

    private var previewJob: Job? = null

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
                is ApiResult.Err -> _uiState.update { it.withError(result.error) }
            }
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

    private fun InventoriesUiState.withError(error: TaldroError) = copy(error = error, errorMessage = error.message)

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
