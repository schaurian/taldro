package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCalls
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanKey
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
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
    /** The key being typed. A `PlanKey`, so this state's `toString()` prints `PlanKey(hidden)`, never the key. */
    val key: PlanKey = PlanKey.EMPTY,
    val redeeming: Boolean = false,
    /** One line in the words of the refusal's reason (`PlanCopy.keyRefusalLine`), and the API code beside it. */
    val keyRefusal: String? = null,
    val keyRefusalCode: String? = null,
    /** The one line after a redemption or a removal: this app's version of the web's toast (decided question 5). */
    val result: String? = null,
    /** The held key whose inline confirmation is open; at most one (plans plan, decided question 4). */
    val confirmingKeyId: String? = null,
    val removingKeyId: String? = null,
    /** `PlanCopy.releaseFailureLine`, inside the open confirmation. */
    val removeFailure: String? = null,
) {
    val canRedeem: Boolean get() = !redeeming && !key.isBlank()
}

/**
 * The plan as Settings' Plan group and the plan screen know it (#186).
 *
 * Nothing loads in `init`: each screen calls [refresh] as it is shown, so returning to Settings after a
 * redemption re-reads the plan, and a view model built for a screen that was never shown asks nothing (plans
 * plan, decided question 13).
 */
class PlanViewModel(
    private val plans: PlanCalls,
    private val clock: AppClock = SystemClock,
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

    /** What was pasted, without a space or a line break: the field shows exactly what will be sent. */
    fun setKey(raw: String) {
        mutable.update { it.copy(key = PlanKey.of(raw)) }
    }

    /**
     * `POST /me/plan/redeem`, once per tap. On 200 the key LEAVES the state at once (plans plan, decided question
     * 8) and the plan on screen becomes the answer -- the account's strongest plan, which is why the result line
     * does not name one. On a refusal the key stays, so a truncated paste is one edit away from fixed.
     */
    fun redeem() {
        val snapshot = mutable.value
        if (!snapshot.canRedeem) return
        mutable.update { it.copy(redeeming = true, keyRefusal = null, keyRefusalCode = null, result = null) }
        work.launch {
            when (val result = plans.redeem(snapshot.key)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(
                            redeeming = false,
                            key = PlanKey.EMPTY,
                            plan = result.value,
                            unavailable = false,
                            loadError = null,
                            result = PlanCopy.keyAccepted(result.value, clock.now()),
                        )
                    }

                is ApiResult.Err ->
                    mutable.update {
                        it.copy(
                            redeeming = false,
                            keyRefusal = PlanCopy.keyRefusalLine(result.error),
                            keyRefusalCode = result.error.code,
                        )
                    }
            }
        }
    }

    /** **Remove key…**: opens that row's confirmation, and closes any other. Releases nothing. */
    fun askRemove(keyId: String) {
        mutable.update { it.copy(confirmingKeyId = keyId, removeFailure = null) }
    }

    fun cancelRemove() {
        mutable.update { it.copy(confirmingKeyId = null, removeFailure = null) }
    }

    /**
     * The hold's confirm. `DELETE /me/plan?key_id=` for [keyId] -- the ROW's key, never the one the page shows at
     * the top -- and only while that row's confirmation is open, once. A 404 means another device removed it
     * already: the reader's intent is true (web plan, decided question 10). The keys held are read again after
     * either, because the strongest plan may have changed.
     */
    fun remove(keyId: String) {
        val snapshot = mutable.value
        if (snapshot.confirmingKeyId != keyId || snapshot.removingKeyId != null) return
        mutable.update {
            it.copy(
                removingKeyId = keyId,
                removeFailure = null,
                result = null,
                keyRefusal = null,
                keyRefusalCode = null,
            )
        }
        work.launch {
            val answer = plans.release(keyId)
            val error = (answer as? ApiResult.Err)?.error
            if (error == null || error is TaldroError.NotFound) {
                val line = if (error == null) PlanCopy.KEY_REMOVED else PlanCopy.KEY_ALREADY_REMOVED
                mutable.update { it.copy(removingKeyId = null, confirmingKeyId = null, result = line) }
                refresh()
            } else {
                mutable.update { it.copy(removingKeyId = null, removeFailure = PlanCopy.releaseFailureLine(error)) }
            }
        }
    }

    private companion object {
        const val NOT_IMPLEMENTED = "not_implemented"
    }
}
