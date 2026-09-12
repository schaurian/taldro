package com.taldro.app.auth

/** The one-line message the next screen shows once (spec 6.2, 6.8); the screen calls `Session.clearNotice()`. */
sealed interface SessionNotice {
    /** "Signed out — your token was revoked", on SignIn. */
    data class SignedOut(
        val reason: SignOutReason,
    ) : SessionNotice

    /** "You no longer have access to <name>", on Inventories or Scan (task 4 raises it). */
    data class AccessLost(
        val inventoryName: String,
    ) : SessionNotice

    /** restore() could not reach the server: the "No connection" banner on Scan. */
    data object Offline : SessionNotice
}
