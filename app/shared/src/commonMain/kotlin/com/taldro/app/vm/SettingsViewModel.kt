package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.repo.AccountRepository
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val inventoryName: String? = null,
    val role: Role? = null,
    /**
     * The signed-in address, from `GET /me` through `Session.user`. It has been fetched on every restore since
     * task 4 and rendered on no screen at all; redesign spec 3.7 puts it at the head of "Your account", because
     * "which account am I signed in as" is the one question that section could not answer.
     */
    val email: String = "",
    val displayName: String = "",
    val savedDisplayName: String = "",
    val displayNameBusy: Boolean = false,
    val currentPassword: String = "",
    val newPassword: String = "",
    val passwordBusy: Boolean = false,
    val passwordChanged: Boolean = false,
    val tokens: List<TokenDto> = emptyList(),
    val tokensLoading: Boolean = false,
    val busyTokenId: String? = null,
    val leaveBusy: Boolean = false,
    val signOutBusy: Boolean = false,
    /** 4.8: the inventory name is an inline edit for an owner, with its own Save in the ThumbBar. */
    val inventoryNameDraft: String = "",
    val inventoryNameBusy: Boolean = false,
    val deleteInventoryBusy: Boolean = false,
    /** 4.8: `DELETE /me` carries the current password, so the account section holds one of its own. */
    val deleteAccountPassword: String = "",
    val deleteAccountBusy: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val keepAwake: Boolean = true,
    /** System / Light / Dark; `TaldroApp` resolves System through `isSystemInDarkTheme()`. */
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val baseUrl: String = "",
    val version: String = "",
    val fieldErrors: Map<String, String> = emptyMap(),
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val displayNameDirty: Boolean get() = displayName.trim() != savedDisplayName
    val passwordDirty: Boolean get() = currentPassword.isNotEmpty() || newPassword.isNotEmpty()

    /** 4.8: renaming and deleting the inventory are owner-only, hidden — not disabled — for anyone else (3.2). */
    val isOwner: Boolean get() = role == Role.OWNER
    val inventoryNameDirty: Boolean
        get() = isOwner && inventoryNameDraft.isNotBlank() && inventoryNameDraft.trim() != inventoryName

    val busy: Boolean
        get() =
            displayNameBusy || passwordBusy || tokensLoading || leaveBusy || signOutBusy ||
                inventoryNameBusy || deleteInventoryBusy || deleteAccountBusy || busyTokenId != null
}

sealed interface SettingsEvent {
    /** The leave call succeeded; the screen pops to Scan and 6.8 takes over from there. */
    data object Left : SettingsEvent
}

/** Spec 4.8. Every mutating control is hidden for a role that may not use it; the view model refuses anyway. */
@Suppress("LongParameterList")
class SettingsViewModel(
    private val session: Session,
    private val account: AccountRepository,
    private val inventories: InventoryRepository,
    private val active: ActiveInventory,
    private val preferences: ScannerPreferences,
    baseUrl: BaseUrl,
    version: String,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope
    private var displayNameTouched = false

    private val mutable =
        MutableStateFlow(
            SettingsUiState(
                baseUrl = baseUrl.value.value,
                version = version,
                hapticsEnabled = preferences.hapticsEnabled.value,
                keepAwake = preferences.keepAwake.value,
                theme = preferences.theme.value,
            ),
        )
    val state: StateFlow<SettingsUiState> = mutable.asStateFlow()

    private val eventChannel = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = eventChannel.asSharedFlow()

    private data class Ambient(
        val name: String?,
        val role: Role?,
        val email: String,
        val displayName: String,
        val haptics: Boolean,
        val keepAwake: Boolean,
        val theme: ThemeChoice,
    )

    init {
        work.launch {
            combine(
                active.current,
                session.user,
                preferences.hapticsEnabled,
                preferences.keepAwake,
                preferences.theme,
            ) { inventory, user, haptics, awake, theme ->
                Ambient(
                    name = inventory?.name,
                    role = inventory?.role(),
                    email = user?.email.orEmpty(),
                    displayName = user?.displayName.orEmpty(),
                    haptics = haptics,
                    keepAwake = awake,
                    theme = theme,
                )
            }.collect { ambient ->
                mutable.update {
                    it.copy(
                        inventoryName = ambient.name,
                        role = ambient.role,
                        email = ambient.email,
                        savedDisplayName = ambient.displayName,
                        displayName = if (displayNameTouched) it.displayName else ambient.displayName,
                        hapticsEnabled = ambient.haptics,
                        keepAwake = ambient.keepAwake,
                        theme = ambient.theme,
                    )
                }
            }
        }
        refreshTokens()
    }

    fun refreshTokens() {
        work.launch {
            mutable.update { it.copy(tokensLoading = true) }
            when (val result = account.tokens()) {
                is ApiResult.Ok -> mutable.update { it.copy(tokens = result.value, tokensLoading = false) }
                is ApiResult.Err -> mutable.update { it.copy(tokensLoading = false).withError(result.error) }
            }
        }
    }

    fun setDisplayName(value: String) {
        displayNameTouched = true
        mutable.update { it.copy(displayName = value, fieldErrors = it.fieldErrors - "display_name") }
    }

    fun cancelDisplayName() {
        displayNameTouched = false
        mutable.update {
            it.copy(displayName = it.savedDisplayName, fieldErrors = it.fieldErrors - "display_name")
        }
    }

    fun saveDisplayName() {
        val name = mutable.value.displayName.trim()
        if (mutable.value.displayNameBusy) return
        work.launch {
            mutable.update {
                it.copy(
                    displayNameBusy = true,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "display_name",
                )
            }
            when (val result = account.setDisplayName(name)) {
                is ApiResult.Ok -> {
                    displayNameTouched = false
                    mutable.update {
                        it.copy(
                            displayNameBusy = false,
                            displayName = result.value.displayName,
                            savedDisplayName = result.value.displayName,
                        )
                    }
                }

                is ApiResult.Err -> mutable.update { it.copy(displayNameBusy = false).withError(result.error) }
            }
        }
    }

    fun setCurrentPassword(value: String) {
        mutable.update {
            it.copy(
                currentPassword = value,
                passwordChanged = false,
                fieldErrors = it.fieldErrors - "current_password",
            )
        }
    }

    fun setNewPassword(value: String) {
        mutable.update {
            it.copy(newPassword = value, passwordChanged = false, fieldErrors = it.fieldErrors - "new_password")
        }
    }

    fun cancelPassword() {
        mutable.update {
            it.copy(
                currentPassword = "",
                newPassword = "",
                fieldErrors = it.fieldErrors - "current_password" - "new_password",
            )
        }
    }

    fun savePassword() {
        val snapshot = mutable.value
        if (snapshot.passwordBusy) return
        work.launch {
            mutable.update {
                it.copy(
                    passwordBusy = true,
                    passwordChanged = false,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "current_password" - "new_password",
                )
            }
            when (val result = account.changePassword(snapshot.currentPassword, snapshot.newPassword)) {
                is ApiResult.Ok -> {
                    mutable.update {
                        it.copy(passwordBusy = false, passwordChanged = true, currentPassword = "", newPassword = "")
                    }
                    // The server revoked every other token, so the list on screen is stale (4.8).
                    refreshTokens()
                }

                is ApiResult.Err -> mutable.update { it.copy(passwordBusy = false).withError(result.error) }
            }
        }
    }

    /** The row marked `current` is labelled Sign out and behaves as the sign-out below (4.8). */
    fun revokeToken(id: String) {
        val token = mutable.value.tokens.firstOrNull { it.id == id } ?: return
        if (token.current) {
            signOut()
            return
        }
        if (mutable.value.busyTokenId != null) return
        work.launch {
            mutable.update { it.copy(busyTokenId = id, error = null, errorMessage = null) }
            when (val result = account.revokeToken(id)) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(busyTokenId = null) }
                    refreshTokens()
                }

                is ApiResult.Err -> mutable.update { it.copy(busyTokenId = null).withError(result.error) }
            }
        }
    }

    /** `Session.signOut(UserRequested)` is the whole of 11.4: `POST /auth/logout` best effort, then the wipe. */
    fun signOut() {
        if (mutable.value.signOutBusy) return
        work.launch {
            mutable.update { it.copy(signOutBusy = true) }
            session.signOut(SignOutReason.UserRequested)
            mutable.update { it.copy(signOutBusy = false) }
        }
    }

    /** `DELETE /inventories/{inv}/members/{me}`; on Ok the caller runs the inventory-gone rule (6.8). */
    fun leave() {
        val inventoryId = active.id ?: return
        val userId = session.current.value?.userId ?: return
        if (mutable.value.leaveBusy) return
        work.launch {
            mutable.update { it.copy(leaveBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.leave(userId)) {
                is ApiResult.Ok -> {
                    eventChannel.tryEmit(SettingsEvent.Left)
                    session.onInventoryGone(inventoryId)
                    mutable.update { it.copy(leaveBusy = false) }
                }

                is ApiResult.Err -> mutable.update { it.copy(leaveBusy = false).withError(result.error) }
            }
        }
    }

    // --- 4.8: rename and delete the active inventory (owner only), and delete the account ---

    fun setInventoryName(value: String) {
        mutable.update { it.copy(inventoryNameDraft = value) }
    }

    fun cancelInventoryName() {
        mutable.update { it.copy(inventoryNameDraft = "") }
    }

    /** `PATCH /inventories/{inv}`; the fresh `InventorySummary` reaches the chip on Scan through `Session`. */
    fun saveInventoryName() {
        val state = mutable.value
        // The role is recomputed continuously from `active.current`, so a downgrade with the field open must
        // not be able to write — the guard the screen's hiding rule is the other half of.
        if (!state.isOwner || !state.inventoryNameDirty || state.inventoryNameBusy) return
        work.launch {
            mutable.update { it.copy(inventoryNameBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.rename(state.inventoryNameDraft)) {
                is ApiResult.Ok -> {
                    session.refreshInventories()
                    mutable.update { it.copy(inventoryNameBusy = false, inventoryNameDraft = "") }
                }

                is ApiResult.Err ->
                    mutable.update { it.copy(inventoryNameBusy = false).withError(result.error) }
            }
        }
    }

    /** `DELETE /inventories/{inv}` — everything in it goes too, so the control is a `HoldToConfirm` (4.8). */
    fun deleteInventory() {
        val inventoryId = active.id ?: return
        if (!mutable.value.isOwner || mutable.value.deleteInventoryBusy) return
        work.launch {
            mutable.update { it.copy(deleteInventoryBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.delete()) {
                is ApiResult.Ok -> {
                    // The same tail `leave` takes: the screen pops to Scan and 6.8 picks the next inventory.
                    eventChannel.tryEmit(SettingsEvent.Left)
                    session.onInventoryGone(inventoryId)
                    mutable.update { it.copy(deleteInventoryBusy = false) }
                }

                is ApiResult.Err ->
                    mutable.update { it.copy(deleteInventoryBusy = false).withError(result.error) }
            }
        }
    }

    fun setDeleteAccountPassword(value: String) {
        mutable.update {
            it.copy(deleteAccountPassword = value, fieldErrors = it.fieldErrors - "password")
        }
    }

    /**
     * `DELETE /me`. A wrong password is 401 `invalid_credentials` and a 409 `last_owner` names the inventories
     * that would be left without an owner; on 204 the token is gone with the account, so the app wipes the
     * session the way a sign-out does rather than calling `POST /auth/logout` with a dead token.
     */
    fun deleteAccount() {
        val password = mutable.value.deleteAccountPassword
        if (password.isEmpty() || mutable.value.deleteAccountBusy) return
        work.launch {
            mutable.update { it.copy(deleteAccountBusy = true, error = null, errorMessage = null) }
            when (val result = account.deleteAccount(password)) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(deleteAccountBusy = false, deleteAccountPassword = "") }
                    session.signOut(SignOutReason.UserRequested)
                }
                // `withError` first, then clear the flag: it reads `deleteAccountBusy` to decide which password
                // field a 401 `invalid_credentials` belongs to.
                is ApiResult.Err ->
                    mutable.update { it.withError(result.error).copy(deleteAccountBusy = false) }
            }
        }
    }

    fun setHaptics(on: Boolean) {
        preferences.setHaptics(on)
    }

    fun setKeepAwake(on: Boolean) {
        preferences.setKeepAwake(on)
    }

    /** System / Light / Dark. Written through to the store, so the next launch starts in the same theme. */
    fun setTheme(choice: ThemeChoice) {
        preferences.setTheme(choice)
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    private fun SettingsUiState.withError(error: TaldroError): SettingsUiState =
        when (error) {
            is TaldroError.Validation ->
                copy(
                    error = error,
                    errorMessage =
                        error.fields
                            .filter { it.field !in MAPPED_FIELDS }
                            .joinToString("; ") { it.message }
                            .ifBlank { null },
                    fieldErrors =
                        fieldErrors +
                            error.fields
                                .filter { it.field in MAPPED_FIELDS }
                                .associate { it.field to it.message },
                )

            is TaldroError.InvalidCredentials ->
                copy(
                    error = error,
                    errorMessage = null,
                    // `DELETE /me` and `POST /me/password` are the only two senders of a password, and only one
                    // can be in flight: the busy flag says which field the refusal belongs to.
                    fieldErrors =
                        fieldErrors +
                            if (deleteAccountBusy) {
                                "password" to "That password is wrong"
                            } else {
                                "current_password" to "Current password is wrong"
                            },
                )

            is TaldroError.LastOwner ->
                copy(
                    error = error,
                    errorMessage = "Make someone else an owner first: " + names(error.inventoryIds),
                )

            else -> copy(error = error, errorMessage = plainMessage(error))
        }

    private fun names(ids: List<String>): String =
        ids.joinToString(", ") { id ->
            session.inventories.value
                .firstOrNull { it.id == id }
                ?.name ?: id
        }

    private fun plainMessage(error: TaldroError): String =
        when (error) {
            is TaldroError.Network -> "No connection"
            is TaldroError.Timeout -> "That took too long"
            is TaldroError.Forbidden -> "You can only view this inventory"
            is TaldroError.NotFound -> "That is gone"
            is TaldroError.Server -> "Something went wrong" + (error.requestId?.let { " ($it)" } ?: "")
            else -> error.message.ifBlank { "Something went wrong" }
        }

    private companion object {
        /** The `details[].field` values Settings renders on a `settings.fieldError.<field>` node. */
        val MAPPED_FIELDS = setOf("display_name", "current_password", "new_password", "name", "password")
    }
}
