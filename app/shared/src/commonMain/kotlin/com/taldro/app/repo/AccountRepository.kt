package com.taldro.app.repo

import com.taldro.app.api.generated.models.AuthResponse
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.LoginRequest
import com.taldro.app.api.generated.models.RegisterRequest
import com.taldro.app.api.generated.models.RegisterResponse
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient

/**
 * The account half of spec 6.6. `previewInvite` lives here because SignIn needs it before an InventoryRepository
 * exists (task 4); display name, password and tokens arrive in task 13.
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

    /** Best effort: the caller wipes whatever this answers (11.4). */
    suspend fun logout(): ApiResult<Unit> = client.call { auth.logout() }

    suspend fun me(): ApiResult<UserDto> = client.call { account.me() }

    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = false) { invites.previewInvite(code) }
}
