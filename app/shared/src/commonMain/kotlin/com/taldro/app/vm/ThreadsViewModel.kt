package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiRepository
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.ui.text.formatRelative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One conversation in the list: the API's own title -- the first question, cut -- and one line under it. */
data class ThreadRow(
    val id: String,
    val title: String,
    val lastUsed: String,
)

data class ThreadsUiState(
    val loading: Boolean = true,
    val rows: List<ThreadRow> = emptyList(),
    val error: TaldroError? = null,
    /** A delete is in flight; both controls are held so two taps in one frame cannot both write. */
    val busy: Boolean = false,
) {
    /**
     * Empty, as opposed to not yet arrived and as opposed to failed. All three drew the same blank screen in
     * the first sketch of this list, and one of them is an invitation while the other two are apologies.
     */
    val empty: Boolean get() = !loading && error == null && rows.isEmpty()
}

/**
 * The conversations this person has had about this inventory (spec "Ask taldro"; threads are per user AND per
 * inventory, so another member's are invisible and answer `404` rather than `403`).
 *
 * Nothing here is cached and nothing is optimistic: a row leaves the screen when the server says it left. The
 * alternative -- removing it on the tap -- leaves somebody looking at a list that disagrees with the one their
 * other device is showing, which is exactly the failure a server-side thread store exists to avoid.
 */
class ThreadsViewModel(
    private val ai: AiRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val mutable = MutableStateFlow(ThreadsUiState())
    val state: StateFlow<ThreadsUiState> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.threads()) {
                is ApiResult.Ok ->
                    mutable.update { state ->
                        state.copy(
                            loading = false,
                            rows =
                                result.value.map { summary ->
                                    ThreadRow(
                                        id = summary.id,
                                        title = summary.title,
                                        lastUsed =
                                            AiCopy.threadWhen(formatRelative(summary.updatedAt, clock.now())),
                                    )
                                },
                        )
                    }

                is ApiResult.Err -> mutable.update { it.copy(loading = false, error = result.error) }
            }
        }
    }

    fun delete(id: String) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.deleteThread(id)) {
                is ApiResult.Ok ->
                    mutable.update { state ->
                        state.copy(busy = false, rows = state.rows.filterNot { row -> row.id == id })
                    }

                is ApiResult.Err -> mutable.update { it.copy(busy = false, error = result.error) }
            }
        }
    }

    /**
     * ONE request to the collection. `DELETE …/ai/threads` removes every thread this caller has in this
     * inventory in one statement; a loop of single deletes would be N round trips and a list that empties in
     * pieces when one of them fails.
     */
    fun deleteAll() {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = ai.deleteThreads()) {
                is ApiResult.Ok -> mutable.update { it.copy(busy = false, rows = emptyList()) }
                is ApiResult.Err -> mutable.update { it.copy(busy = false, error = result.error) }
            }
        }
    }
}
