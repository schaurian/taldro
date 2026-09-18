package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.SignInLanding
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.AccountRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Spec 4.1: the invite preview is fetched this long after the last keystroke. */
const val PREVIEW_DEBOUNCE_MS = 400L

/** The error line for everything 6.7 gives no wording of its own. */
private const val GENERIC = "Something went wrong"

private const val HTTP_INTERNAL = 500

/** The 422 fields `SignInScreen` renders under their own input; 6.7 puts every other one in the error line. */
private val RENDERED_FIELDS = setOf("email", "password", "display_name")

/** The three things this one screen is (spec 4.1 plus the design's "Password reset"). */
enum class SignInMode { SignIn, Register, Forgot }

data class SignInUiState(
    val baseUrl: String = "",
    val email: String = "",
    val password: String = "",
    val mode: SignInMode = SignInMode.SignIn,
    val inviteCode: String = "",
    val displayName: String = "",
    val invitePreview: InvitePreview? = null,
    /** The line under the code field: the preview, or why the code was refused. */
    val inviteMessage: String? = null,
    val busy: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
    /** API field name → message, from `validation_failed` details and from `email_taken`. */
    val fieldErrors: Map<String, String> = emptyMap(),
    /** What `GET /server` said; [AuthCapability.UNKNOWN] until it has answered (see its KDoc). */
    val capability: AuthCapability = AuthCapability.UNKNOWN,
    /** A `POST /auth/forgot` came back 202. Only ever true in [SignInMode.Forgot]. */
    val forgotSent: Boolean = false,
) {
    /** Kept as a derived value so every existing reader of the old boolean is unchanged. */
    val registering: Boolean get() = mode == SignInMode.Register

    /** `invite` and a blank code: the API would refuse, and the button says so by being off. */
    val registerBlocked: Boolean get() = capability.inviteRequired && inviteCode.isBlank()
}

/**
 * SignIn (spec 4.1): login, register with an optional invite code, the debounced invite preview and the base URL.
 * Login and register are the only screens that write the base URL, and the only calls made without a token.
 */
class SignInViewModel(
    private val account: AccountRepository,
    private val session: Session,
    private val baseUrl: BaseUrl,
    private val tokenName: String,
    private val capabilities: ServerCapabilities,
) : ViewModel() {
    private val _state = MutableStateFlow(SignInUiState(baseUrl = baseUrl.value.value))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    /** "Signed out — your token was revoked" (11.4) and the other session notices. */
    val notice: StateFlow<SessionNotice?> = session.notice

    private var previewJob: Job? = null
    private var capabilityJob: Job? = null

    /**
     * What the screen calls once, as it composes. NOT an `init` block, and that is the plan's architecture
     * rule rather than a style choice: `BaseUrl` starts at `BaseUrl.DEFAULT` (its `normalize` refuses the
     * empty string), so an ask fired from the constructor would put an anonymous `GET /server` to
     * `api.taldro.com` in front of every request every SignIn test and every cold start makes -- which is
     * what `SignInViewModelTest` saw when it was tried, as three cases that pin the exact request sequence.
     * The request belongs to the screen appearing, not to the object existing.
     */
    fun refreshCapability() {
        viewModelScope.launch { askServer() }
    }

    fun setBaseUrl(value: String) {
        _state.update { it.copy(baseUrl = value, error = null, errorMessage = null) }
        // Debounced exactly like the invite preview, and for the same reason: one request when the address
        // stops moving, not one per keystroke against whatever half-typed host that spelled.
        capabilityJob?.cancel()
        capabilityJob =
            viewModelScope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                askServer(force = true)
            }
    }

    /**
     * Writes the typed origin into [BaseUrl] and asks. SILENTLY: [applyBaseUrl] raises "That server address
     * isn't valid" on the screen, which is right for a tapped **Sign in** and wrong for a pause halfway
     * through typing "https://". An origin that does not parse simply is not asked about.
     */
    private suspend fun askServer(force: Boolean = false) {
        if (baseUrl.set(_state.value.baseUrl.trim()).isFailure) return
        capabilities.refresh(force = force)
        _state.update { it.copy(capability = capabilities.auth.value) }
    }

    fun setEmail(value: String) {
        _state.update { it.copy(email = value, fieldErrors = it.fieldErrors - "email") }
    }

    fun setPassword(value: String) {
        _state.update { it.copy(password = value, fieldErrors = it.fieldErrors - "password") }
    }

    fun setDisplayName(value: String) {
        _state.update { it.copy(displayName = value, fieldErrors = it.fieldErrors - "display_name") }
    }

    fun setInviteCode(value: String) {
        _state.update { it.copy(inviteCode = value, invitePreview = null, inviteMessage = null) }
        previewJob?.cancel()
        val code = value.trim()
        if (code.isEmpty()) return
        previewJob =
            viewModelScope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                if (!applyBaseUrl()) return@launch
                when (val preview = account.previewInvite(code)) {
                    is ApiResult.Ok ->
                        updatePreview(code) {
                            it.copy(invitePreview = preview.value, inviteMessage = preview.value.line())
                        }
                    is ApiResult.Err ->
                        updatePreview(code) {
                            val message = inviteMessage(preview.error, code) ?: "Could not check that code"
                            it.copy(inviteMessage = message)
                        }
                }
            }
    }

    fun toggleRegister() {
        _state.update {
            it.copy(
                mode = if (it.mode == SignInMode.Register) SignInMode.SignIn else SignInMode.Register,
                error = null,
                errorMessage = null,
                fieldErrors = emptyMap(),
                forgotSent = false,
            )
        }
    }

    /** Reached from the "Forgot password?" link, which is composed only where `capability.email` is true. */
    fun openForgot() {
        _state.update {
            it.copy(
                mode = SignInMode.Forgot,
                error = null,
                errorMessage = null,
                fieldErrors = emptyMap(),
                forgotSent = false,
            )
        }
    }

    fun closeForgot() {
        _state.update {
            it.copy(mode = SignInMode.SignIn, error = null, errorMessage = null, forgotSent = false)
        }
    }

    /**
     * `POST /auth/forgot`, and then one sentence.
     *
     * [SignInUiState.errorMessage] carries the confirmation as well as the refusals, so the screen has one
     * node to render and the flows one id to assert on; [SignInUiState.forgotSent] is what tells them apart,
     * because a screen that styled "a mail is on its way" as an error would be lying about a success. Nothing
     * is navigated and nothing is stored: the link is in a mailbox and opens the web.
     */
    fun sendReset() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            _state.update { it.copy(busy = true, error = null, errorMessage = null, forgotSent = false) }
            when (val result = account.forgot(entered.email.trim())) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(busy = false, forgotSent = true, errorMessage = AuthCopy.FORGOT_SENT)
                    }
                is ApiResult.Err ->
                    _state.update {
                        it.copy(
                            busy = false,
                            forgotSent = false,
                            error = result.error,
                            errorMessage = AuthCopy.forgotFailure(result.error),
                        )
                    }
            }
        }
    }

    /** Login. */
    fun submit() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            begin()
            when (val result = account.login(entered.email.trim(), entered.password, tokenName)) {
                is ApiResult.Ok -> finish(result.value.token, result.value.user, SignInLanding.AfterLogin)
                is ApiResult.Err -> fail(result.error)
            }
        }
    }

    /** Register. An empty code is sent as no code at all: the API bootstraps the first user of an empty instance. */
    fun register() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            begin()
            val result =
                account.register(
                    email = entered.email.trim(),
                    password = entered.password,
                    displayName = entered.displayName.trim(),
                    inviteCode = entered.inviteCode.trim().ifEmpty { null },
                    tokenName = tokenName,
                )
            when (result) {
                is ApiResult.Ok -> {
                    val registered = result.value
                    finish(registered.token, registered.user, SignInLanding.AfterRegister(registered.inventory))
                }
                is ApiResult.Err -> fail(result.error)
            }
        }
    }

    fun clearNotice() = session.clearNotice()

    /**
     * The register response carries the inventory the account landed in, so it is selected without a fetch (4.2); a
     * login picks the only inventory `GET /inventories` lists. [Session.signIn] does both on the application scope:
     * the sign-in swaps this screen out and clears this view model, and the selection must outlive it.
     */
    private suspend fun finish(
        token: String,
        user: UserDto,
        landing: SignInLanding,
    ) {
        session.signIn(baseUrl.value.value, token, user, landing)
        _state.update { it.copy(busy = false, password = "", error = null, errorMessage = null) }
    }

    private fun begin() {
        _state.update { it.copy(busy = true, error = null, errorMessage = null, fieldErrors = emptyMap()) }
    }

    private fun fail(error: TaldroError) {
        val code = _state.value.inviteCode.trim()
        _state.update {
            it.copy(
                busy = false,
                error = error,
                errorMessage = message(error, code),
                fieldErrors = fieldErrors(error),
                inviteMessage = inviteMessage(error, code) ?: it.inviteMessage,
            )
        }
    }

    /** Writes the origin into [BaseUrl] before any call; an unusable origin renders as `bad_request` (6.7). */
    private fun applyBaseUrl(): Boolean {
        val origin = _state.value.baseUrl.trim()
        if (baseUrl.set(origin).isSuccess) return true
        val error = TaldroError.BadRequest(status = null, message = "invalid base url", requestId = null)
        _state.update { it.copy(busy = false, error = error, errorMessage = "That server address isn't valid") }
        return false
    }

    private fun updatePreview(
        code: String,
        change: (SignInUiState) -> SignInUiState,
    ) {
        // A keystroke during the request wins: the answer to an older code is dropped.
        _state.update { if (it.inviteCode.trim() == code) change(it) else it }
    }

    private fun InvitePreview.line(): String = "$inventoryName as ${role.value}"

    /** The SignIn rows of the error table in 6.7. */
    private fun message(
        error: TaldroError,
        code: String,
    ): String =
        inviteMessage(error, code) ?: when {
            // `api/src/auth/handlers.rs`: an invite-only instance that already has users refuses a code-less
            // registration with THIS, not with a 422 on `invite_code`. Before this arm it rendered as the bare
            // word "forbidden", which tells a newcomer nothing they can act on.
            error is TaldroError.Forbidden && error.reason == AuthCopy.REASON_REGISTRATION_CLOSED ->
                AuthCopy.REGISTRATION_CLOSED
            error is TaldroError.InvalidCredentials -> "Email or password is wrong"
            error is TaldroError.EmailTaken -> "That email is already registered"
            error is TaldroError.Validation -> unrenderedFields(error) ?: error.message
            error is TaldroError.Network -> AuthCopy.NO_CONNECTION
            error is TaldroError.Timeout -> AuthCopy.TIMEOUT
            error is TaldroError.Server -> GENERIC + requestIdSuffix(error)
            else -> GENERIC
        }

    /**
     * 6.7: "unmapped fields into the screen's error line". The screen renders a message inline only for the three
     * fields of [RENDERED_FIELDS]; a 422 on any other field — `token_name`, or `invite_code` alongside a code the
     * user did type — would otherwise leave the API's bare "validation failed" as the only thing on screen.
     */
    private fun unrenderedFields(error: TaldroError.Validation): String? =
        error.fields
            .filter { it.field !in RENDERED_FIELDS && it.message.isNotBlank() }
            .joinToString("; ") { it.message }
            .ifEmpty { null }

    /** 6.7: a 500 `internal` shows the request id, so a user can quote it in a bug report. */
    private fun requestIdSuffix(error: TaldroError.Server): String =
        error.requestId
            ?.takeIf { it.isNotBlank() && error.status == HTTP_INTERNAL }
            ?.let { " (request $it)" }
            .orEmpty()

    private fun inviteMessage(
        error: TaldroError,
        code: String,
    ): String? =
        when (error) {
            is TaldroError.InviteExpired -> "That invite is used up"
            is TaldroError.NotFound -> "Unknown code"
            // No code sent, and the instance already has users: 422 with an `invite_code` field error, not a 404.
            is TaldroError.Validation ->
                if (code.isEmpty() && error.fields.any { it.field == "invite_code" }) "Invite code needed" else null
            else -> null
        }

    private fun fieldErrors(error: TaldroError): Map<String, String> =
        when (error) {
            is TaldroError.Validation -> error.fields.associate { it.field to it.message }
            is TaldroError.EmailTaken -> mapOf("email" to "That email is already registered")
            else -> emptyMap()
        }
}
