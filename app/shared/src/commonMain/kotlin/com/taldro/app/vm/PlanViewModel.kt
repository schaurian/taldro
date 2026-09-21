package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlanUiState(
    val loading: Boolean = false,
    /** `GET /me/plan`'s answer. Null until the first one lands; kept through a refresh that fails. */
    val plan: PlanDto? = null,
    /** `501 not_implemented`: the contract is published and this server does not answer it yet. */
    val unavailable: Boolean = false,
    /** A read that failed for any other reason. Shown only while there is no plan to show instead. */
    val loadError: TaldroError? = null,
)

/**
 * The plan as Settings' Plan group and the plan screen know it (#186).
 *
 * Nothing loads in `init`: each screen calls [refresh] as it is shown, so returning to Settings after a
 * redemption re-reads the plan, and a view model built for a screen that was never shown asks nothing (plans
 * plan, decided question 13).
 */
class PlanViewModel(
    private val plans: PlanCalls,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(PlanUiState())
    val state: StateFlow<PlanUiState> = mutable.asStateFlow()

    fun refresh() {
        work.launch {
            mutable.update { it.copy(loading = true) }
            when (val result = plans.plan()) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(loading = false, plan = result.value, unavailable = false, loadError = null)
                    }

                is ApiResult.Err ->
                    mutable.update {
                        // The contract's 501 window is an answer, not a fault: said once, never retried (web
                        // plan, decided question 12). Any other failure keeps whatever plan is on screen.
                        if (result.error.code == NOT_IMPLEMENTED) {
                            it.copy(loading = false, unavailable = true, loadError = null)
                        } else {
                            it.copy(loading = false, loadError = result.error)
                        }
                    }
            }
        }
    }

    private companion object {
        const val NOT_IMPLEMENTED = "not_implemented"
    }
}
