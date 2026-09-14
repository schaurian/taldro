package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.TrashRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrashUiState(
    val entries: List<TrashEntry> = emptyList(),
    val loading: Boolean = false,
    /** A write is in flight: restore, purge or empty. One at a time, as on Browse before this screen existed. */
    val busy: Boolean = false,
    val canEdit: Boolean = false,
    /** The listing came back at [TrashViewModel.TRASH_CAP]: the server sends no more for one inventory. */
    val capped: Boolean = false,
    /** False until the first listing answers, so the empty state never flashes over a list that is on its way. */
    val loaded: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val isEmpty: Boolean get() = loaded && entries.isEmpty()
}

/**
 * Trash as its own destination (redesign spec 3.6). Lifted out of `BrowseViewModel`'s trash tab unchanged in
 * behaviour — the listing, `restore_item`, `purge_item` and `purge_all`, each write followed by a refetch:
 *
 *  - a restore refetches because `restore_item` may re-parent to the nearest live ancestor and its response
 *    carries no path, so the row that comes back is not necessarily the row that left;
 *  - a purge refetches because it takes the subtree with it, and the descendants' own entries are on screen;
 *  - `409 not_trashed` is swallowed: someone restored or purged it first, and the refetch below is the whole
 *    answer (spec 6.7).
 *
 * `purge_item` exists on these rows and nowhere else in the app (redesign spec 3.10, operation 31).
 */
class TrashViewModel(
    private val items: ItemRepository,
    private val trash: TrashRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(TrashUiState(canEdit = active.current.value.canEdit))
    val state: StateFlow<TrashUiState> = mutable.asStateFlow()

    init {
        work.launch {
            active.current.collect { inventory ->
                mutable.update { it.copy(canEdit = inventory.canEdit) }
            }
        }
        work.launch { fetch() }
    }

    fun refresh() {
        work.launch { fetch() }
    }

    fun restore(id: String) = write { items.restore(id) }

    fun purge(id: String) = write { trash.purge(id) }

    fun emptyTrash() = write { trash.purgeAll() }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    /**
     * The listing, suspending in the caller's coroutine so that [write] can order it against the write it
     * answers rather than queue it behind whatever a refused write sent the caches off to rebuild.
     */
    private suspend fun fetch() {
        mutable.update { it.copy(loading = true) }
        when (val result = trash.list()) {
            is ApiResult.Ok ->
                mutable.update {
                    it.copy(
                        entries = result.value,
                        capped = result.value.size >= TRASH_CAP,
                        loading = false,
                        loaded = true,
                        error = null,
                        errorMessage = null,
                    )
                }

            is ApiResult.Err ->
                mutable.update { it.copy(loading = false, loaded = true).withError(result.error) }
        }
    }

    /**
     * The guard is taken before the launch, as `BrowseViewModel.trashWrite` took it: two taps in one frame must
     * not both write, and `canEdit` is recomputed continuously from `active.current`, so a role downgrade with
     * the screen open must not be able to purge.
     */
    private fun write(call: suspend () -> ApiResult<*>) {
        if (mutable.value.busy || !mutable.value.canEdit) return
        mutable.update { it.copy(busy = true, error = null, errorMessage = null) }
        work.launch {
            val refused = (call() as? ApiResult.Err)?.error?.takeUnless { it is TaldroError.NotTrashed }
            // The refetch clears the banner on its way through, so a real refusal is re-applied after it: the
            // user sees the listing the server actually holds AND the reason their write did not land.
            fetch()
            mutable.update { state ->
                (if (refused == null) state else state.withError(refused)).copy(busy = false)
            }
        }
    }

    private fun TrashUiState.withError(error: TaldroError): TrashUiState =
        copy(
            error = error,
            errorMessage =
                when (error) {
                    is TaldroError.Network -> "No connection"
                    is TaldroError.Timeout -> "That took too long"
                    is TaldroError.Forbidden -> "You can only view this inventory"
                    is TaldroError.NotFound -> "That is gone"
                    else -> error.message.ifBlank { "Something went wrong" }
                },
        )

    companion object {
        /** What `GET /trash` sends at most for one inventory; the count line says so (3.6). */
        const val TRASH_CAP = 1000
    }
}
