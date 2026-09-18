package com.taldro.app.auth

import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.repo.AccountRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Whether the app is asking about an unconfirmed address, and what the last **Resend** answered.
 *
 * [VerificationState.show] is the AND of three facts, and all three matter: a session (there is no address
 * without one), an address the API says is unconfirmed (`email_verified_at == null`), and a server that sends
 * mail -- because **Resend** on a mail-less instance is a button whose only possible answer is 503.
 *
 * One object, two readers: the banner on Home and the block in Settings. Two owners would be two answers, and
 * the banner would outlive the Resend that fixed it on one screen but not on the other.
 */
data class VerificationState(
    val show: Boolean,
    val email: String,
    val busy: Boolean,
    val notice: String?,
) {
    companion object {
        val HIDDEN: VerificationState = VerificationState(show = false, email = "", busy = false, notice = null)
    }
}

class Verification(
    private val session: Session,
    private val account: AccountRepository,
    capabilities: ServerCapabilities,
    private val scope: CoroutineScope,
) {
    private val busy = MutableStateFlow(false)
    private val notice = MutableStateFlow<String?>(null)

    val state: StateFlow<VerificationState> =
        combine(session.user, capabilities.auth, busy, notice) { user, capability, working, line ->
            VerificationState(
                show = capability.email && user != null && user.emailVerifiedAt == null,
                email = user?.email.orEmpty(),
                busy = working,
                notice = line,
            )
        }.stateIn(scope, SharingStarted.Eagerly, VerificationState.HIDDEN)

    /**
     * One `POST /me/verification/resend`, one sentence, then one `GET /me`.
     *
     * The refetch is not housekeeping. The API answers 202 whether it sent a mail or found the address already
     * verified, and the link is opened in a BROWSER -- possibly on another device -- so nothing tells the
     * phone that the banner can come down. Asking afterwards is the only way it ever does.
     *
     * The guard is not housekeeping either: this button rides on every Home, it is the easiest control in the
     * app to hit twice, and each extra hit spends one of the instance's per-IP mail slots.
     */
    fun resend() {
        if (busy.value) return
        scope.launch {
            busy.value = true
            notice.value = null
            val line =
                when (val result = account.resendVerification()) {
                    is ApiResult.Ok -> AuthCopy.RESEND_SENT
                    is ApiResult.Err -> AuthCopy.mailFailure(result.error)
                }
            session.refreshUser()
            busy.value = false
            notice.value = line
        }
    }
}
