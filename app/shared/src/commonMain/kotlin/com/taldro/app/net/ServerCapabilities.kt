package com.taldro.app.net

import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.toAuthCapability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * `GET /api/v1/server`, and what the app draws from it.
 *
 * The route is anonymous, so it works before a session exists as well as after, and it is asked EXPLICITLY --
 * by `SignInViewModel` when the server field settles, by `MainNavHost` once a session is composed, by
 * `SettingsViewModel` when Settings opens -- and never from `AppGraph.init`. `LastBaseUrlTest` asserts that a
 * boot with no session sends no request at all, and one fired at construction would break that for every test
 * in the suite as well as for every cold start of the app.
 *
 * [asked] is the ORIGIN the published answer is about, not a boolean: a sign-in against another server, or a
 * debug build pointed somewhere new, makes the answer stale without any caller noticing.
 *
 * [origin] is the `StateFlow` behind `BaseUrl`, not `BaseUrl` itself, for the same reason [TaldroClient] takes
 * it that way: `BaseUrl.normalize` refuses the empty string, so a `BaseUrl` can never BE empty and the guard
 * below could never be exercised by a test if this class insisted on one. A caller that has no origin yet --
 * a host embedding the shared code, a future boot path that defers the stored origin -- hands over an empty
 * flow and gets silence rather than a request to a relative URL.
 *
 * This class is shared with the AI Android lane, which adds `ai: StateFlow<AiCapability>` beside [auth] and
 * one line to [refresh]. Whichever lane lands first owns the file and the second extends it in place; it is
 * never moved, because moving it would rewrite the other lane's plan text for no gain.
 */
class ServerCapabilities(
    private val client: TaldroClient,
    private val origin: StateFlow<String>,
) {
    private val mutableAuth = MutableStateFlow(AuthCapability.UNKNOWN)
    val auth: StateFlow<AuthCapability> = mutableAuth.asStateFlow()

    private var asked: String? = null

    /** [force] re-asks whatever was asked before: the sign-in server field is where a person points elsewhere. */
    suspend fun refresh(force: Boolean = false) {
        val current = origin.value
        // Nothing to ask. There is no server here, and a request to a relative URL is the one request
        // `LastBaseUrlTest` asserts a session-less boot never makes.
        if (current.isEmpty()) return
        if (!force && current == asked) return
        when (val result = client.call(auth = false) { server.serverInfo() }) {
            is ApiResult.Ok -> {
                mutableAuth.value = result.value.toAuthCapability()
                asked = current
            }
            // Nothing drawn, nothing reported, nothing remembered. There is no screen for "the server did not
            // say whether it sends mail", and the honest rendering of not knowing is the rendering of no.
            is ApiResult.Err -> {
                mutableAuth.value = AuthCapability.UNKNOWN
                asked = null
            }
        }
    }
}
