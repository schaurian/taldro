package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.ImportSummary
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
import com.taldro.app.platform.ArchiveReader
import com.taldro.app.platform.ExportArchives
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.ImportResume
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.platform.exportArchives
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.ExportRead
import com.taldro.app.repo.ImportRepository
import com.taldro.app.repo.InventoryRepository
import com.taldro.app.repo.LoopEnd
import com.taldro.app.repo.MAX_IMPORT_BYTES
import com.taldro.app.repo.PendingPhotos
import com.taldro.app.repo.PendingPhotosStore
import com.taldro.app.repo.PhotoLoop
import com.taldro.app.repo.PhotoTally
import com.taldro.app.repo.StopReason
import com.taldro.app.repo.planPhotos
import com.taldro.app.repo.readExport
import com.taldro.app.scan.LaunchInviteGate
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
import kotlinx.coroutines.flow.filterNotNull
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
    /** Photographs are going up: the `STAY` line shows under the progress. */
    val photosRunning: Boolean = false,
    /** A run paused on this screen: Continue resumes it, with the archive still open. */
    val photosPaused: Boolean = false,
    /** An unfinished upload from an earlier run of the app, by its inventory's name (`ImportCopy.pending`). */
    val pendingName: String? = null,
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
@Suppress("LongParameterList") // Four collaborators and two seams, every one named at the call site.
class InventoriesViewModel(
    private val session: Session,
    private val repo: InventoryRepository,
    private val active: ActiveInventory,
    private val imports: ImportRepository,
    private val pendingPhotos: PendingPhotosStore = PendingPhotosStore(ImportResume.InMemory()),
    private val archives: ExportArchives = exportArchives(),
    scope: CoroutineScope? = null,
    private val invites: LaunchInviteGate = LaunchInviteGate(),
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

    /** The run whose photographs are going up, kept across a pause so Continue asks for nothing (question 7). */
    private var photoRun: PhotoRun? = null

    /** A record from an earlier run of the app, until a run starts from it or it is forgotten. */
    private var pending: PendingPhotos? = null

    private class PhotoRun(
        val loop: PhotoLoop,
        val reader: ArchiveReader,
        val record: PendingPhotos,
        val name: String,
        val items: Long,
        /** The import's own answer when the run follows it; null for a run continued from a record. */
        val made: InventorySummary?,
    )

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
                        pendingName = pendingNameIn(list),
                    )
                }
            }
        }
        this.scope.launch {
            val user = session.current.value?.userId ?: return@launch
            pending = pendingPhotos.read(user)
            _uiState.update { it.copy(pendingName = pendingNameIn(session.inventories.value)) }
        }
        // An invite link opened while signed in; the signed-in graph brought this screen up for it.
        this.scope.launch {
            invites.pending.filterNotNull().collect { invites.take()?.let(::openInvite) }
        }
        refresh()
    }

    /** Offered only while its inventory is one of this person's: deleted or left, there is nothing to continue. */
    private fun pendingNameIn(list: List<InventorySummary>): String? =
        pending?.let { record -> list.firstOrNull { it.id == record.inventoryId }?.name }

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

    /** An invite link opened while signed in: Join, with the code filled in. Nothing is accepted until Join. */
    private fun openInvite(code: String) {
        _uiState.update { it.copy(joining = true, creating = false) }
        setJoinCode(code)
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
     * [create] and [join] already do with what they made. The request is the manifest alone; the photographs
     * follow, one `PATCH` each, on this screen.
     */
    fun importInventory() =
        busy {
            val handle = picked ?: return@busy
            picked = null
            val user = session.current.value?.userId
            if (user == null) {
                handle.close()
                return@busy
            }
            _uiState.update { it.copy(importBusy = true, importStatus = ImportCopy.WORKING, importError = null) }
            val reader = archives.open(handle)
            val export =
                when (val read = readExport(reader)) {
                    is ExportRead.Ok -> read
                    is ExportRead.Refused -> {
                        reader.close()
                        refuse(ImportCopy.refusal(read.problem))
                        return@busy
                    }
                }
            val zip = archives.manifestOnly(export.bytes)
            if (zip.size > MAX_IMPORT_BYTES) {
                reader.close()
                refuse(ImportCopy.refusal(ExportProblem.TOO_LARGE))
                return@busy
            }
            when (val result = imports.import(zip)) {
                // One sentence, and the API's own words are never shown: see `ImportCopy.failure`.
                is ApiResult.Err -> {
                    reader.close()
                    refuse(ImportCopy.failure(result.error))
                }
                is ApiResult.Ok -> photographs(result.value, export, reader, user)
            }
        }

    /**
     * What follows the `201`: the id map says which item each photograph belongs to, the record is written
     * before the first of them goes up, and the loop runs on this screen.
     */
    private suspend fun photographs(
        made: ImportSummary,
        export: ExportRead.Ok,
        reader: ArchiveReader,
        user: String,
    ) {
        val plan = planPhotos(export.manifest.items, made.ids)
        if (plan.isEmpty) {
            reader.close()
            finish(made.inventory, made.inventory.id, made.inventory.name, made.items, PhotoTally.NONE)
            return
        }
        val record =
            PendingPhotos(
                user = user,
                inventoryId = made.inventory.id,
                sourceInventory = export.manifest.inventory.id,
                exportedAt = export.manifest.exportedAt,
                ids = plan.jobs.associate { it.archiveId to it.itemId },
            )
        // Before the first photograph: an app closed during it still leaves the way back.
        pendingPhotos.write(record)
        photoRun =
            PhotoRun(
                PhotoLoop(made.inventory.id, plan, reader, imports),
                reader,
                record,
                made.inventory.name,
                made.items,
                made.inventory,
            )
        runPhotos()
    }

    /**
     * Continue: the paused run on this screen, with its archive still open -- or, after the app was closed,
     * the record, which needs the same file again and refuses any other (decided question 5).
     */
    fun continuePhotos(picker: FilePicker) =
        busy {
            if (photoRun != null) {
                runPhotos()
                return@busy
            }
            val record = pending ?: return@busy
            val inventory = session.inventories.value.firstOrNull { it.id == record.inventoryId } ?: return@busy
            val handle = picker.open(ZIP_MIME) ?: return@busy
            _uiState.update { it.copy(importBusy = true, importStatus = ImportCopy.WORKING, importError = null) }
            val reader = archives.open(handle)
            val read = readExport(reader)
            if (read !is ExportRead.Ok ||
                read.manifest.inventory.id != record.sourceInventory ||
                read.manifest.exportedAt != record.exportedAt
            ) {
                reader.close()
                _uiState.update {
                    it.copy(importBusy = false, importStatus = null, importError = ImportCopy.wrongFile(inventory.name))
                }
                return@busy
            }
            pending = null
            photoRun =
                PhotoRun(
                    PhotoLoop(record.inventoryId, planPhotos(read.manifest.items, record.ids), reader, imports),
                    reader,
                    record,
                    inventory.name,
                    inventory.itemCount,
                    made = null,
                )
            runPhotos()
        }

    /** Stop: the rest of the photographs are not coming, and nothing is kept that would offer them again. */
    fun forgetPhotos() =
        busy {
            val user = session.current.value?.userId ?: return@busy
            photoRun?.reader?.close()
            photoRun = null
            pending = null
            pendingPhotos.clear(user)
            _uiState.update {
                it.copy(
                    photosPaused = false,
                    photosRunning = false,
                    pendingName = null,
                    importStatus = null,
                    importError = null,
                )
            }
        }

    private suspend fun runPhotos() {
        val run = photoRun ?: return
        _uiState.update {
            it.copy(
                importBusy = true,
                photosRunning = true,
                photosPaused = false,
                pendingName = null,
                importError = null,
                importStatus = ImportCopy.uploading(0, 0),
            )
        }
        val end =
            run.loop.run { at, total -> _uiState.update { it.copy(importStatus = ImportCopy.uploading(at, total)) } }
        when (end) {
            // The record stays: a pause is the case it exists for.
            is LoopEnd.Paused ->
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        photosRunning = false,
                        photosPaused = true,
                        importStatus = ImportCopy.paused(end.done, end.total),
                    )
                }
            is LoopEnd.Finished -> {
                release(run)
                finish(run.made, run.record.inventoryId, run.name, run.items, end.tally)
            }
            is LoopEnd.Stopped -> {
                release(run)
                val sentence =
                    if (end.reason == StopReason.NO_ACCESS) {
                        ImportCopy.stoppedNoAccess(run.name)
                    } else {
                        ImportCopy.stoppedGone(run.name)
                    }
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        photosRunning = false,
                        photosPaused = false,
                        importStatus = null,
                        importError = sentence,
                    )
                }
            }
        }
    }

    /** A run that will not be continued: its archive closed and its record gone. */
    private suspend fun release(run: PhotoRun) {
        photoRun = null
        pending = null
        run.reader.close()
        pendingPhotos.clear(run.record.user)
    }

    /**
     * The end every import reaches, with or without photographs: the new inventory becomes the active one and
     * the screen closes onto it with the summary, exactly as [create] and [join] end.
     */
    private suspend fun finish(
        made: InventorySummary?,
        inventoryId: String,
        name: String,
        items: Long,
        tally: PhotoTally,
    ) {
        _uiState.update {
            it.copy(
                importBusy = false,
                photosRunning = false,
                photosPaused = false,
                importFile = null,
                importStatus = ImportCopy.summary(name, items, tally),
            )
        }
        if (made != null) {
            session.selectInventory(made)
        } else {
            try {
                session.selectInventory(inventoryId)
            } catch (ignored: InventoryGone) {
                // Deleted while its last photograph went up: the summary still says what happened.
            }
        }
        // The sentence has to outlive this screen, which `Selected` closes: see `SessionNotice.Imported`.
        session.announce(SessionNotice.Imported(name, items, tally))
        _events.emit(InventoriesEvent.Selected)
    }

    private fun refuse(sentence: String) =
        _uiState.update { it.copy(importBusy = false, importFile = null, importStatus = null, importError = sentence) }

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
        val reader = photoRun?.reader
        photoRun = null
        if (handle != null || reader != null) {
            CoroutineScope(NonCancellable).launch {
                handle?.close()
                reader?.close()
            }
        }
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
    ) = copy(
        error = error,
        errorMessage = PlanCopy.planRefusalLine(error, context) ?: InviteCopy.line(error) ?: error.message,
    )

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
