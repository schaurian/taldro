package com.taldro.app.net

import com.taldro.app.ai.AiCapability
import com.taldro.app.ai.toCapability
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
 * One seam, two halves. The auth lane landed first and created the file here in `net/`; the AI lane's own
 * ruling 3 sends it to the same neutral package rather than to `ai/`, so neither plan has to move it. Both
 * halves come out of ONE `GET /server`: a second seam would be a second anonymous round trip per origin for
 * a document the first one already holds.
 */
class ServerCapabilities(
    private val client: TaldroClient,
    private val origin: StateFlow<String>,
) {
    private val mutableAuth = MutableStateFlow(AuthCapability.UNKNOWN)
    val auth: StateFlow<AuthCapability> = mutableAuth.asStateFlow()

    private val mutableAi = MutableStateFlow(AiCapability.NONE)
    val ai: StateFlow<AiCapability> = mutableAi.asStateFlow()

    private val mutableRetention = MutableStateFlow<Retention?>(null)

    /** `GET /server`'s `retention`, in days; null until the server has said (or when it is older than the field). */
    val retention: StateFlow<Retention?> = mutableRetention.asStateFlow()

    private val mutableLegal = MutableStateFlow(ServerLegal.HOSTED)

    /** `GET /server`'s `legal`: the operator's privacy policy and help address ([ServerLegal]). */
    val legal: StateFlow<ServerLegal> = mutableLegal.asStateFlow()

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
                mutableAi.value = result.value.ai.toCapability()
                mutableRetention.value = result.value.retention?.let { Retention(it.trashDays, it.askThreadDays) }
                mutableLegal.value = result.value.legal.toServerLegal()
                asked = current
            }
            // Nothing drawn, nothing reported, nothing remembered. There is no screen for "the server did not
            // say whether it sends mail", and the honest rendering of not knowing is the rendering of no.
            is ApiResult.Err -> {
                mutableAuth.value = AuthCapability.UNKNOWN
                mutableAi.value = AiCapability.NONE
                mutableRetention.value = null
                mutableLegal.value = ServerLegal.HOSTED
                asked = null
            }
        }
    }
}

/** How long the server keeps the trash and untouched Ask conversations, in days; `0` is never removed. */
data class Retention(
    val trashDays: Int,
    val askDays: Int,
)
