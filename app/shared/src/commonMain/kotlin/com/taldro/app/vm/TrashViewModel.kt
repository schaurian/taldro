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
import com.taldro.app.ui.text.TrashCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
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
    /**
     * What a write that LANDED has to say, keyed by the item id of the row it changed (#169). The row renders
     * this instead of its name and its two actions until the listing that answers it comes back, which is the
     * app's version of the web's toast: it answers where the press was rather than in a floating region this
     * app has never had.
     *
     * A map and not one answer, because [TrashViewModel.write] releases `busy` as soon as the call lands: a
     * second row can be pressed while the first is still saying what happened, and both say it.
     */
    val answers: Map<String, String> = emptyMap(),
    /**
     * **Empty the trash** landed on this screen. The empty state then says what happened rather than reading
     * as "nothing was ever in here" -- the one answer with no row left to put it in.
     */
    val emptied: Boolean = false,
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

    /**
     * The restored `ItemDto` is the ONLY place the destination exists: the API reattaches the subtree to its
     * nearest live ancestor, so `parentId` in the response is where the item actually landed, and the row's own
     * path is where it used to be. That is what the row says back before it leaves.
     */
    fun restore(id: String) =
        write {
            when (val result = items.restore(id)) {
                is ApiResult.Ok -> Landed(result, id to TrashCopy.restored(result.value.name, result.value.parentId))
                is ApiResult.Err -> Landed(result)
            }
        }

    /** `purge_item` answers `204`, so the name is the row's -- which is the one the press was on. */
    fun purge(id: String) =
        write {
            when (val result = trash.purge(id)) {
                is ApiResult.Ok -> Landed(result, id to TrashCopy.purged(nameOf(id)))
                is ApiResult.Err -> Landed(result)
            }
        }

    /** `purge_all` empties the list itself, so there is no row left to answer in: the empty state says it. */
    fun emptyTrash() =
        write {
            val result = trash.purgeAll()
            if (result is ApiResult.Ok) mutable.update { it.copy(emptied = true) }
            Landed(result)
        }

    /** The row's own name, or the empty string when the listing has already moved on without it. */
    private fun nameOf(id: String): String =
        mutable.value.entries
            .firstOrNull { it.item.id == id }
            ?.item
            ?.name
            .orEmpty()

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
                        // The listing that answers the write is also what ENDS the answer: the row it belongs
                        // to is not in it any more, and a sentence about a row that has gone is a ghost.
                        answers = emptyMap(),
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
    private fun write(call: suspend () -> Landed) {
        if (mutable.value.busy || !mutable.value.canEdit) return
        mutable.update { it.copy(busy = true, error = null, errorMessage = null) }
        work.launch {
            val landed = call()
            val refused = (landed.result as? ApiResult.Err)?.error?.takeUnless { it is TaldroError.NotTrashed }
            landed.answer?.let { (id, line) -> mutable.update { it.copy(answers = it.answers + (id to line)) } }
            // Released BEFORE the pause below, not after the refetch. The pause is the row saying what
            // happened, not a write still running: with `busy` held through it, **Empty the trash** and every
            // other row would sit disabled for six seconds over a screen that is doing nothing at all.
            mutable.update { it.copy(busy = false) }
            // A write that landed says so in the row it changed, and the row stays long enough to be read --
            // the same dwell the web gives the very same sentence (`Toasts.tsx`, 6000 ms). Then the listing
            // that answers it arrives and takes the row with it. A refusal waits for nothing: there is no
            // answer to read, the banner IS the answer, and the listing should be true again at once.
            if (refused == null && landed.answer != null) delay(ANSWER_MS)
            // The refetch clears the banner on its way through, so a real refusal is re-applied after it: the
            // user sees the listing the server actually holds AND the reason their write did not land.
            fetch()
            mutable.update { state -> if (refused == null) state else state.withError(refused) }
        }
    }

    /**
     * One write's outcome: what the server said, and what the row it changed says back. The answer travels WITH
     * the result rather than being written into the state by the caller, so `write` can tell "this call
     * answered" from "some other row is still showing an answer" -- two presses in six seconds overlap.
     */
    private data class Landed(
        val result: ApiResult<*>,
        val answer: Pair<String, String>? = null,
    )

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

        /**
         * How long the row that changed keeps its answer before the listing takes it away. 6000 ms is what the
         * web's toast region gives the very same sentence (`ui/web/src/components/Toasts.tsx`), and the
         * sentence a restore has to say is a long one.
         */
        const val ANSWER_MS = 6000L
    }
}
