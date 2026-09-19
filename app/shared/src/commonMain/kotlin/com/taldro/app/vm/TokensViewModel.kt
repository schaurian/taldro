package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.Session
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.TokenSecret
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.AccountRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The four expiries the app offers. `expires_in_days` is bounded 1…3650 by the schema, so none of these can
 * reach the bound; [Never] sends NOTHING, because the field is optional and 0 is not "never" to the API.
 */
enum class TokenExpiry(
    val days: Long?,
    val label: String,
    /** The test-tag qualifier. Lower camel, because `Tags` requires it of every qualifier (spec section 4). */
    val wire: String,
) {
    Never(null, AuthCopy.EXPIRY_NEVER, "never"),
    Days30(30, AuthCopy.EXPIRY_30, "days30"),
    Days90(90, AuthCopy.EXPIRY_90, "days90"),
    Year(365, AuthCopy.EXPIRY_365, "year"),
}

data class TokensUiState(
    val tokens: List<TokenDto> = emptyList(),
    val loading: Boolean = false,
    val busyTokenId: String? = null,
    /** The create panel is open. It stays open on a refusal the name can fix. */
    val creating: Boolean = false,
    val name: String = "",
    val expiry: TokenExpiry = TokenExpiry.Never,
    val readOnly: Boolean = false,
    val createBusy: Boolean = false,
    /**
     * The secret, for exactly as long as its panel is on screen. A value class, so this `data class`'s
     * generated `toString()` cannot print it -- see [TokenSecret].
     */
    val secret: TokenSecret? = null,
    val secretName: String = "",
    val copied: Boolean = false,
    /** A refusal the NAME can fix, rendered under the name box rather than on the screen's error line. */
    val nameError: String? = null,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val canCreate: Boolean get() = name.isNotBlank() && !createBusy
}

/**
 * Settings › *Devices and tokens*: the list, the revoke, and the create.
 *
 * Its own view model rather than three more fields on `SettingsViewModel`, which was 677 lines against
 * detekt's `LargeClass` threshold of 600. The one call that used to cross the boundary -- `savePassword`
 * refetching the list, because the server revoked every other token -- is now `SettingsEvent.TokensStale`,
 * forwarded by the screen: a visible seam where a cross-view-model call was an invisible one.
 */
class TokensViewModel(
    private val account: AccountRepository,
    private val session: Session,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(TokensUiState())
    val state: StateFlow<TokensUiState> = mutable.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        work.launch {
            mutable.update { it.copy(loading = true) }
            when (val result = account.tokens()) {
                is ApiResult.Ok -> mutable.update { it.copy(tokens = result.value, loading = false) }
                is ApiResult.Err ->
                    mutable.update {
                        it.copy(
                            loading = false,
                            error = result.error,
                            errorMessage = AuthCopy.mailFailure(result.error),
                        )
                    }
            }
        }
    }

    /** The row marked `current` is labelled **Sign out** and behaves as the sign-out does (spec 4.8). */
    fun revoke(id: String) {
        val token = mutable.value.tokens.firstOrNull { it.id == id } ?: return
        if (token.current) {
            work.launch { session.signOut(SignOutReason.UserRequested) }
            return
        }
        if (mutable.value.busyTokenId != null) return
        work.launch {
            mutable.update { it.copy(busyTokenId = id, error = null, errorMessage = null) }
            when (val result = account.revokeToken(id)) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(busyTokenId = null) }
                    refresh()
                }

                is ApiResult.Err ->
                    mutable.update {
                        it.copy(
                            busyTokenId = null,
                            error = result.error,
                            errorMessage = AuthCopy.mailFailure(result.error),
                        )
                    }
            }
        }
    }

    fun openCreate() {
        mutable.update {
            it.copy(
                creating = true,
                name = "",
                expiry = TokenExpiry.Never,
                readOnly = false,
                nameError = null,
                error = null,
                errorMessage = null,
            )
        }
    }

    fun cancelCreate() {
        mutable.update { it.copy(creating = false, name = "", nameError = null) }
    }

    fun setName(value: String) {
        mutable.update { it.copy(name = value, nameError = null) }
    }

    fun setExpiry(value: TokenExpiry) {
        mutable.update { it.copy(expiry = value) }
    }

    fun setReadOnly(value: Boolean) {
        mutable.update { it.copy(readOnly = value) }
    }

    /**
     * `POST /me/tokens`, and then the only moment the secret exists.
     *
     * A blank name is refused HERE: the API answers 422 on `name`, and a round trip for an answer an
     * `isBlank()` already holds is a round trip that can fail for a second, confusing reason. A
     * `token_name_taken` leaves the panel OPEN with the name as typed, because correcting it in place is the
     * whole of what the reader has to do.
     */
    fun create() {
        val snapshot = mutable.value
        if (snapshot.createBusy) return
        val name = snapshot.name.trim()
        if (name.isEmpty()) {
            mutable.update { it.copy(nameError = AuthCopy.TOKEN_NAME_REQUIRED) }
            return
        }
        work.launch {
            mutable.update { it.copy(createBusy = true, nameError = null, error = null, errorMessage = null) }
            val result = account.createToken(name, snapshot.expiry.days, snapshot.readOnly)
            when (result) {
                is ApiResult.Ok -> {
                    val created = result.value
                    mutable.update {
                        it.copy(
                            createBusy = false,
                            creating = false,
                            name = "",
                            secret = TokenSecret(created.token),
                            secretName = created.name,
                            copied = false,
                        )
                    }
                    refresh()
                }

                is ApiResult.Err -> {
                    val sentence = AuthCopy.createTokenFailure(result.error)
                    mutable.update {
                        if (result.error is TaldroError.TokenNameTaken) {
                            it.copy(createBusy = false, nameError = sentence)
                        } else {
                            it.copy(createBusy = false, error = result.error, errorMessage = sentence)
                        }
                    }
                }
            }
        }
    }

    fun markCopied() {
        mutable.update { it.copy(copied = true) }
    }

    /**
     * The secret is gone. Not hidden, not remembered for a back-stack restore: dropped. `GET /me/tokens` has
     * no such field and the API stores only a hash, so nothing can bring it back -- which is the property the
     * panel's "This is the only time it is shown" promises.
     */
    fun dismissSecret() {
        mutable.update { it.copy(secret = null, secretName = "", copied = false) }
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }
}
