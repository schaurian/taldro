package com.taldro.app.auth

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.api.generated.models.ServerInfo

/**
 * What `GET /api/v1/server` says this server's accounts can do, as the app uses it. Two values out of the
 * document's three: `version` is dropped because Settings already renders the APP's version, and two version
 * strings on one screen is a question rather than an answer.
 *
 * [UNKNOWN] is what the app holds before it has asked and after an ask that failed. It is deliberately the
 * SHYEST reading, not a neutral one: no mail means no "Forgot password?" and no "Resend", and a null
 * registration mode means the invite field is offered rather than required. That is precisely the sign-in
 * screen this app shipped before this plan, so "we have not asked yet" renders as "nothing new", which is the
 * only honest rendering of not knowing.
 */
data class AuthCapability(
    val email: Boolean,
    val registration: Registration?,
    /** False only for [UNKNOWN]: nothing has been heard from `GET /server` yet, or the last ask failed. */
    val answered: Boolean = true,
) {
    /** True only where the server SAID it is invite-only; an unanswered server never makes a field required. */
    val inviteRequired: Boolean get() = registration == Registration.INVITE

    /**
     * Whether sign-in offers "Forgot password?" -- the ONE place the shy reading is not used (review r2): the
     * link is shown until the server has said it sends no mail. On a cold start the answer can be slow or fail,
     * and a sign-in screen with an empty gap where the reset link belongs was the worse of the two errors; a
     * server without mail answers a reset with a sentence, not a dead end.
     */
    val offersReset: Boolean get() = email || !answered

    companion object {
        val UNKNOWN: AuthCapability = AuthCapability(email = false, registration = null, answered = false)
    }
}

fun ServerInfo.toAuthCapability(): AuthCapability = AuthCapability(email = email, registration = registration)
