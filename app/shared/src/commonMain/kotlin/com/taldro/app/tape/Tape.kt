package com.taldro.app.tape

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.ClearablePart
import com.taldro.app.job.RowOutcome
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The ordered session log of spec 5.6. Every mutation runs on `dispatcher` — the one writer of 5.1 — and
 * `withContext` on the dispatcher the caller is already on does not re-dispatch, so a row begun inside
 * `ScanPipeline.submit` is inserted before the next scan is accepted.
 */
class Tape(
    private val dispatcher: CoroutineDispatcher,
    private val clock: AppClock = SystemClock,
    private val activeInventory: ActiveInventory,
) : ClearablePart {
    private val _rows = MutableStateFlow<List<TapeRow>>(emptyList())

    /** Newest first, the whole session. */
    val rows: StateFlow<List<TapeRow>> = _rows.asStateFlow()

    private val _currentSession = MutableStateFlow(SessionId.PENDING)
    val currentSession: StateFlow<SessionId> = _currentSession.asStateFlow()

    private var nextRow = 0
    private var nextSession = 0

    fun rowsOf(session: SessionId): Flow<List<TapeRow>> =
        _rows.map { all -> all.filter { it.session == session } }.distinctUntilChanged()

    /** On entering `Stowing` or `Linking`; rows created while that state holds carry this id. */
    suspend fun beginSession(): SessionId =
        withContext(dispatcher) {
            val id = SessionId(++nextSession)
            _currentSession.value = id
            id
        }

    suspend fun begin(
        tag: String,
        job: JobRef,
        label: String,
        thumbUrl: String?,
    ): RowId =
        withContext(dispatcher) {
            val row =
                TapeRow(
                    id = RowId(++nextRow),
                    session = _currentSession.value,
                    at = clock.now(),
                    tag = tag,
                    inventoryId = activeInventory.id.orEmpty(),
                    itemId = null,
                    label = label,
                    thumbUrl = thumbUrl,
                    job = job,
                    status = RowStatus.Pending,
                    effects = emptyList(),
                )
            _rows.value = listOf(row) + _rows.value
            row.id
        }

    suspend fun finish(
        id: RowId,
        outcome: RowOutcome,
    ) = update(id) {
        it.copy(
            status = outcome.status,
            effects = outcome.effects,
            label = outcome.label,
            itemId = outcome.itemId,
            thumbUrl = outcome.thumbUrl,
        )
    }

    /** `Failed | UndoFailed` to `Pending`, for Retry; effects and label are kept until the next `finish`. */
    suspend fun restart(id: RowId) =
        update(id) {
            if (it.status is RowStatus.Failed || it.status is RowStatus.UndoFailed) {
                it.copy(status = RowStatus.Pending)
            } else {
                it
            }
        }

    suspend fun beginUndo(id: RowId) =
        update(id) {
            val undoable =
                it.status == RowStatus.Done ||
                    (it.status as? RowStatus.UndoFailed)?.retryable == true
            if (undoable) it.copy(status = RowStatus.Undoing) else it
        }

    suspend fun finishUndo(
        id: RowId,
        status: RowStatus,
    ) = update(id) { it.copy(status = status) }

    suspend fun rename(
        id: RowId,
        label: String,
    ) = update(id) { it.copy(label = label) }

    /** On inventory switch and sign-out only (11.4). */
    override suspend fun clear() {
        withContext(dispatcher) {
            _rows.value = emptyList()
            _currentSession.value = SessionId.PENDING
        }
    }

    private suspend fun update(
        id: RowId,
        change: (TapeRow) -> TapeRow,
    ) {
        withContext(dispatcher) {
            _rows.value = _rows.value.map { if (it.id == id) change(it) else it }
        }
    }
}
