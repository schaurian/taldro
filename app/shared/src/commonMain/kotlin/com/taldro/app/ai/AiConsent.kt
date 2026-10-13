package com.taldro.app.ai

import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.auth.ClearablePart
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the person was about to do when they were asked: it decides what the dialog says is sent. */
enum class AiConsentFor { DRAFT, FIND, ASK, RECEIPT }

/**
 * The permission to send a photo, a question or a receipt to the AI provider, asked the first time any AI
 * feature is used (App Store guideline 5.1.2(i)). Web's `ui/web/src/ai/consent.tsx` is the same rule.
 *
 * The SERVER enforces it -- every AI route answers `403 ai_consent_required` without `ai_consent_at` -- so this
 * class is the asking, not the rule. The AI repositories call [ensure] before every AI request; it answers at
 * once for an account that has said yes, and otherwise puts [asking] up for the root composable's dialog and
 * suspends until **Allow** ([allow]) or **Not now** ([notNow]). A `false` means: send nothing.
 *
 * One per signed-in graph, cleared on every sign-out: the permission is the account's.
 */
class AiConsent(
    private val client: TaldroClient,
) : ClearablePart {
    private val _granted = MutableStateFlow<Boolean?>(null)

    /** `GET /me/ai`'s `ai_consent_at != null`; null until something has read it. */
    val granted: StateFlow<Boolean?> = _granted.asStateFlow()

    private val _asking = MutableStateFlow<AiConsentFor?>(null)

    /** Non-null while the dialog is up: what the person was about to do. */
    val asking: StateFlow<AiConsentFor?> = _asking.asStateFlow()

    private val _error = MutableStateFlow<TaldroError?>(null)

    /** A failed **Allow**: the dialog stays and says so. */
    val error: StateFlow<TaldroError?> = _error.asStateFlow()

    private var answer: CompletableDeferred<Boolean>? = null
    private var askingAuto = false

    /** The automatic draft was declined: it does nothing until the person says yes somewhere. */
    private var declinedAuto = false

    /** Every `GET /me/ai` read anywhere in the app tells this class where the account stands. */
    fun observe(mine: MyAi) {
        _granted.value = mine.aiConsentAt != null
    }

    /** A `403 ai_consent_required`: taken back elsewhere since it was read. The next action asks. */
    fun observe(error: TaldroError) {
        if (error is TaldroError.Forbidden && error.reason == REASON_REQUIRED) _granted.value = false
    }

    /**
     * `true` when the AI action may go ahead. A read of `GET /me/ai` that fails does not block: the request
     * goes and the server decides. [auto] is the automatic draft, which after one **Not now** is not asked
     * about again for every photograph -- it simply does nothing.
     */
    suspend fun ensure(
        what: AiConsentFor,
        auto: Boolean = false,
    ): Boolean {
        if (_granted.value == null) {
            when (val mine = client.call { ai.myAi() }) {
                is ApiResult.Ok -> observe(mine.value)
                is ApiResult.Err -> return true
            }
        }
        if (_granted.value == true) return true
        if (auto && declinedAuto) return false
        // One question at a time: a second caller waits on the same answer.
        val pending = answer ?: CompletableDeferred<Boolean>().also { answer = it }
        askingAuto = auto
        _error.value = null
        _asking.value = what
        return pending.await()
    }

    /** **Allow**: recorded on the server first; only then does the waiting action go ahead. */
    suspend fun allow() {
        val result = set(true)
        when {
            result is ApiResult.Ok -> finish(true)
            // A server older than the permission has nowhere to record it and gates nothing: the person said
            // yes, and that is all there is to know.
            result is ApiResult.Err && result.error is TaldroError.NotFound -> {
                _granted.value = true
                finish(true)
            }
            result is ApiResult.Err -> _error.value = result.error
        }
    }

    /** **Not now**, or the dialog dismissed: the waiting action sends nothing. */
    fun notNow() {
        if (askingAuto) declinedAuto = true
        finish(false)
    }

    /** Settings' switch: `PUT` or `DELETE /me/ai-consent`. */
    suspend fun set(on: Boolean): ApiResult<Unit> {
        val result = client.call { if (on) ai.grantAiConsent() else ai.revokeAiConsent() }
        if (result is ApiResult.Ok) {
            _granted.value = on
            if (on) declinedAuto = false
        }
        return result
    }

    private fun finish(allowed: Boolean) {
        val pending = answer
        answer = null
        _asking.value = null
        _error.value = null
        pending?.complete(allowed)
    }

    override suspend fun clear() {
        finish(false)
        _granted.value = null
        declinedAuto = false
    }

    companion object {
        /** The server's `details.reason` when the account has not allowed AI. */
        const val REASON_REQUIRED: String = "ai_consent_required"

        /** What an AI repository answers, without a request, when the person said **Not now**. */
        const val REASON_DECLINED: String = "ai_consent_declined"

        val declined: TaldroError =
            TaldroError.Forbidden(
                status = null,
                message = "AI is not allowed",
                requestId = null,
                reason = REASON_DECLINED,
            )

        fun isConsentRefusal(error: TaldroError): Boolean =
            error is TaldroError.Forbidden && (error.reason == REASON_DECLINED || error.reason == REASON_REQUIRED)
    }
}
