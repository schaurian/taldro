package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.SignInLanding
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.OriginKind
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanContext
import com.taldro.app.plan.PlanCopy
import com.taldro.app.repo.AccountRepository
import com.taldro.app.scan.LaunchInviteGate
import com.taldro.app.ui.screens.roleWord
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Spec 4.1: the invite preview is fetched this long after the last keystroke. */
const val PREVIEW_DEBOUNCE_MS = 400L

/** The error line for everything 6.7 gives no wording of its own. */
private const val GENERIC = "Something went wrong"

/** An origin `BaseUrl.normalize` refuses outright: a path, no scheme, an empty field. */
private const val BAD_BASE_URL = "That server address isn't valid"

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
    /** The person has said they mean to use a server on their own network without encryption. */
    val plainHttpAccepted: Boolean = false,
) {
    /** Kept as a derived value so every existing reader of the old boolean is unchanged. */
    val registering: Boolean get() = mode == SignInMode.Register

    /**
     * What the typed Server address is, or null while it does not parse at all. There is no `registerBlocked`
     * beside it any more: an `invite` server with an empty code was the one state this screen refused to
     * submit, and it is exactly the first account of a fresh self-hosted instance, which the API accepts
     * (`api/src/auth/handlers.rs`). The web never blocked it either (`RegisterPage.tsx`: `noValidate`, and the
     * submit button is disabled on nothing but the request in flight), and the 403 answers every later one.
     */
    val originKind: OriginKind?
        get() = BaseUrl.normalize(baseUrl).getOrNull()?.let { BaseUrl.kindOf(it) }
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
    private val invites: LaunchInviteGate = LaunchInviteGate(),
) : ViewModel() {
    private val _state = MutableStateFlow(SignInUiState(baseUrl = baseUrl.value.value))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    /** "Signed out — your token was revoked" (11.4) and the other session notices. */
    val notice: StateFlow<SessionNotice?> = session.notice

    private var previewJob: Job? = null
    private var capabilityJob: Job? = null

    init {
        // An invite link (`/invite/<code>`) opened while signed out: Register, with the code filled in and its
        // preview on the way. Nothing else is sent; the person still presses Register. Taken, not read, so the
        // code is used once. Collecting sends nothing: with no link there is no request, which is the rule
        // `refreshCapability` below is about.
        viewModelScope.launch {
            invites.pending.filterNotNull().collect { invites.take()?.let(::openInvite) }
        }
    }

    private fun openInvite(code: String) {
        _state.update {
            it.copy(
                mode = SignInMode.Register,
                error = null,
                errorMessage = null,
                fieldErrors = emptyMap(),
                forgotSent = false,
            )
        }
        setInviteCode(code)
    }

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
     * The switch under the Server field. It clears the error line, so a refused **Sign in** does not keep
     * saying "turn this on" once it has been turned on.
     */
    fun setPlainHttpAccepted(value: Boolean) {
        _state.update { it.copy(plainHttpAccepted = value, error = null, errorMessage = null) }
    }

    /**
     * Writes the typed origin into [BaseUrl] and asks. SILENTLY: [applyBaseUrl] raises "That server address
     * isn't valid" on the screen, which is right for a tapped **Sign in** and wrong for a pause halfway
     * through typing "https://". An origin that does not parse simply is not asked about.
     */
    private suspend fun askServer(force: Boolean = false) {
        val origin = BaseUrl.normalize(_state.value.baseUrl.trim()).getOrNull() ?: return
        // The anonymous probe carries nothing worth protecting, so a private address is asked about before the
        // switch is touched -- a Server field that said nothing about the server until you agreed to something
        // would be a worse screen. An unencrypted host on the INTERNET is a different matter: that one is
        // refused outright (see [applyBaseUrl]), so there is nothing to ask it about, and this app does not put
        // cleartext on the wire towards a host it has already decided never to use.
        if (BaseUrl.kindOf(origin) == OriginKind.PlainOnThePublicInternet) return
        if (baseUrl.set(origin).isFailure) return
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

    /**
     * Writes the origin into [BaseUrl] before any call; an unusable origin renders as `bad_request` (6.7), and
     * an unencrypted one is judged here rather than by the platform (see [OriginKind]).
     *
     * Every credentialed call goes through this. The anonymous `GET /server` probe in [askServer] does not,
     * because it carries nothing worth protecting on a private network.
     */
    private fun applyBaseUrl(): Boolean {
        val origin = _state.value.baseUrl.trim()
        val normalized = BaseUrl.normalize(origin).getOrElse { return refuseBaseUrl(BAD_BASE_URL) }
        when (BaseUrl.kindOf(normalized)) {
            OriginKind.Encrypted -> Unit
            OriginKind.PlainOnThePublicInternet -> return refuseBaseUrl(AuthCopy.PLAIN_HTTP_REFUSED)
            OriginKind.PlainOnAPrivateNetwork ->
                if (!_state.value.plainHttpAccepted) return refuseBaseUrl(AuthCopy.PLAIN_HTTP_NOT_CONFIRMED)
        }
        if (baseUrl.set(origin).isSuccess) return true
        return refuseBaseUrl(BAD_BASE_URL)
    }

    /** One refusal shape for all three: `bad_request` in the code line, the reason in the error line. */
    private fun refuseBaseUrl(message: String): Boolean {
        val error = TaldroError.BadRequest(status = null, message = "invalid base url", requestId = null)
        _state.update { it.copy(busy = false, error = error, errorMessage = message) }
        return false
    }

    private fun updatePreview(
        code: String,
        change: (SignInUiState) -> SignInUiState,
    ) {
        // A keystroke during the request wins: the answer to an older code is dropped.
        _state.update { if (it.inviteCode.trim() == code) change(it) else it }
    }

    /**
     * "Home · Can edit": the role in the words People, the hub and every inventory card use (`roleWord`), never
     * the wire value -- review r2 found "editor" here and "Can edit" one screen later.
     */
    private fun InvitePreview.line(): String = "$inventoryName · ${roleWord(Role.fromWire(role.value))}"

    /** The SignIn rows of the error table in 6.7. */
    private fun message(
        error: TaldroError,
        code: String,
    ): String =
        inviteMessage(error, code) ?: openServerMessage(error) ?: when {
            // #186: the invite would take a seat that does not exist, so no account was created. Only a
            // registration can meet this here; a login never does.
            error is TaldroError.PlanRefused -> PlanCopy.refusalSentence(error.refusal, PlanContext.REGISTER)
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

    /**
     * An open server's two guards (`api/src/auth/handlers.rs`): the disposable-email blocklist and the day's cap
     * on new accounts. Without these they read "Something went wrong".
     */
    private fun openServerMessage(error: TaldroError): String? =
        when {
            error is TaldroError.Forbidden && error.reason == AuthCopy.REASON_EMAIL_DISPOSABLE ->
                AuthCopy.EMAIL_DISPOSABLE
            error is TaldroError.Server && error.reason == AuthCopy.REASON_SIGNUPS_PAUSED -> AuthCopy.SIGNUPS_PAUSED
            else -> null
        }

    private fun inviteMessage(
        error: TaldroError,
        code: String,
    ): String? =
        when (error) {
            is TaldroError.InviteExpired -> InviteCopy.EXPIRED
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
            is TaldroError.Forbidden ->
                if (error.reason ==
                    AuthCopy.REASON_EMAIL_DISPOSABLE
                ) {
                    mapOf("email" to AuthCopy.EMAIL_DISPOSABLE)
                } else {
                    emptyMap()
                }
            else -> emptyMap()
        }
}
