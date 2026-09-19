package com.taldro.app.repo

import com.taldro.app.api.generated.models.AuthResponse
import com.taldro.app.api.generated.models.ChangeEmailRequest
import com.taldro.app.api.generated.models.ChangePasswordRequest
import com.taldro.app.api.generated.models.CreateTokenRequest
import com.taldro.app.api.generated.models.CreatedTokenDto
import com.taldro.app.api.generated.models.DeleteMeRequest
import com.taldro.app.api.generated.models.ForgotRequest
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.LoginRequest
import com.taldro.app.api.generated.models.RegisterRequest
import com.taldro.app.api.generated.models.RegisterResponse
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.UpdateMeRequest
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import io.ktor.client.request.delete
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.builtins.serializer

/**
 * The account half of spec 6.6. `previewInvite` lives here because SignIn needs it before an InventoryRepository
 * exists (task 4); display name, password, tokens and the account delete are task 13's.
 */
class AccountRepository(
    private val client: TaldroClient,
) {
    suspend fun login(
        email: String,
        password: String,
        tokenName: String,
    ): ApiResult<AuthResponse> =
        client.call(auth = false) {
            auth.login(LoginRequest(email = email, password = password, tokenName = tokenName))
        }

    /** `inviteCode == null` omits the field: the API ignores it when bootstrapping the first user (API section 5). */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        inviteCode: String?,
        tokenName: String,
    ): ApiResult<RegisterResponse> =
        client.call(auth = false) {
            auth.register(
                RegisterRequest(
                    email = email,
                    password = password,
                    displayName = displayName,
                    inviteCode = inviteCode,
                    tokenName = tokenName,
                ),
            )
        }

    /**
     * `POST /auth/forgot` (design, "Password reset"). Anonymous, and answered 202 whatever the address is --
     * so an `Ok` here means "the request was accepted", never "a mail was sent" and never "that account
     * exists". The caller has exactly one sentence for it.
     */
    suspend fun forgot(email: String): ApiResult<Unit> =
        client.call(auth = false) { auth.forgot(ForgotRequest(email = email)) }

    /**
     * `POST /me/verification/resend`. Answered 202 whether a mail went out or the address was already
     * verified, so an `Ok` is "accepted", never "sent". Subject to the per-address cooldown and the per-IP
     * limit, both of which answer 429 with `details.retry_after_seconds`.
     */
    suspend fun resendVerification(): ApiResult<Unit> = client.call { account.resendVerification() }

    /**
     * `POST /me/email`. The login address changes only when the link in the mail to the NEW address is used,
     * so a 202 here is a mail, not a move. The current password is required so that a stolen session cannot
     * re-home the account (design, "Security notes").
     */
    suspend fun changeEmail(
        newEmail: String,
        currentPassword: String,
    ): ApiResult<Unit> =
        client.call {
            account.changeEmail(ChangeEmailRequest(currentPassword = currentPassword, newEmail = newEmail))
        }

    /**
     * `POST /me/tokens`. The 201 carries the secret and nothing else ever will -- `GET /me/tokens` has no such
     * field and the API stores only a hash. Only a SESSION may call this (403 `session_required` otherwise):
     * a token that could mint tokens would be a token that cannot be revoked.
     */
    suspend fun createToken(
        name: String,
        expiresInDays: Long?,
        readOnly: Boolean,
    ): ApiResult<CreatedTokenDto> =
        client.call {
            account.createToken(
                CreateTokenRequest(name = name, expiresInDays = expiresInDays, readOnly = readOnly),
            )
        }

    /** Best effort: the caller wipes whatever this answers (11.4). */
    suspend fun logout(): ApiResult<Unit> = client.call { auth.logout() }

    suspend fun me(): ApiResult<UserDto> = client.call { account.me() }

    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = false) { invites.previewInvite(code) }

    /** `PATCH /me` (spec 4.8). 422 lands on `settings.fieldError.display_name`. */
    suspend fun setDisplayName(name: String): ApiResult<UserDto> =
        client.call { account.updateMe(UpdateMeRequest(displayName = name.trim())) }

    /** `POST /me/password`; on success the server revoked every other token, so the caller refetches. */
    suspend fun changePassword(
        current: String,
        new: String,
    ): ApiResult<Unit> =
        client.call {
            account.changePassword(ChangePasswordRequest(currentPassword = current, newPassword = new))
        }

    /** `GET /me/tokens`; exactly one entry carries `current = true`. */
    suspend fun tokens(): ApiResult<List<TokenDto>> = client.call { account.listTokens() }

    /** `DELETE /me/tokens/{id}`. Revoking the current token is a sign-out and never comes here. */
    suspend fun revokeToken(id: String): ApiResult<Unit> = client.call { account.revokeToken(id) }

    /**
     * `DELETE /me` (4.8). The body carries the current password (`DeleteMeRequest`, required); a wrong one is
     * 401 `invalid_credentials` and a 409 `last_owner` lists the inventories that would be left ownerless.
     * On 204 the caller wipes the session — the token is gone with the account.
     *
     * `raw {}` and not `call {}`: the generated `ApiClient.request` sets a body only for PUT, POST and PATCH
     * (`if (requestConfig.method in listOf(PUT, POST, PATCH))`), so `account.deleteMe(...)` builds the
     * `DeleteMeRequest` and then sends the request without it — the password would never leave the device and
     * the API would answer 422. Generated files are never edited (Global Constraints), and this is what
     * `raw {}` is for: "whatever the generator cannot say".
     */
    suspend fun deleteAccount(password: String): ApiResult<Unit> =
        client.raw(
            {
                delete("me") {
                    contentType(ContentType.Application.Json)
                    setBody(DeleteMeRequest(password = password))
                }
            },
            Unit.serializer(),
        )
}
