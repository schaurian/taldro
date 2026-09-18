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
) {
    /** True only where the server SAID it is invite-only; an unanswered server never makes a field required. */
    val inviteRequired: Boolean get() = registration == Registration.INVITE

    companion object {
        val UNKNOWN: AuthCapability = AuthCapability(email = false, registration = null)
    }
}

fun ServerInfo.toAuthCapability(): AuthCapability = AuthCapability(email = email, registration = registration)
