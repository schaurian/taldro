package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.AiWhere
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.Verification
import com.taldro.app.auth.VerificationState
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.FileExporter
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.print.PrinterRepository
import com.taldro.app.repo.AccountRepository
import com.taldro.app.repo.ExportRepository
import com.taldro.app.repo.InventoryRepository
import com.taldro.app.ui.text.COUNTER_EXHAUSTED
import com.taldro.app.ui.text.counterNumber
import com.taldro.app.ui.text.exportFileName
import com.taldro.app.ui.text.formatBytes
import kotlinx.coroutines.CancellationException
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

/** The three `InventoryWrite` fields the numbering block owns, as the API spells them (section 9). */
const val NUMBERING_FIELD: String = "numbering"
const val NEXT_NUMBER_FIELD: String = "next_number"
const val REUSE_NUMBERS_FIELD: String = "reuse_numbers"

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
    val leaveBusy: Boolean = false,
    val signOutBusy: Boolean = false,
    /** 4.8: the inventory name is an inline edit for an owner, with its own Save in the ThumbBar. */
    val inventoryNameDraft: String = "",
    val inventoryNameBusy: Boolean = false,
    /**
     * The three numbering settings (API section 9), owner-only and seeded from the active summary the way the
     * name is. `numbering` and `reuse_numbers` are `required: false` in the document for fixture reasons while
     * the API always sends them, so an absent one is a gap rather than a state and takes the API's own default
     * — `auto`, 0, and "deleted items' numbers stay taken".
     */
    val numberingAuto: Boolean = true,
    val nextNumberDraft: String = "0",
    /**
     * The owner's own words: "every id is only used once. So if something gets deleted, the number is still
     * taken." The switch is therefore phrased as that promise — it is `!reuse_numbers`, and ON is the default.
     */
    val numbersStayTaken: Boolean = true,
    /**
     * What the server last said, kept beside the drafts so the block can tell CHANGED from merely present.
     * Without them the Save button was always live and always sent all three fields, and `next_number` was
     * whatever this screen was seeded with — older than the counter after any create, so saving a switch
     * rewound it.
     */
    val seededNumberingAuto: Boolean = true,
    val seededNextNumber: Int = 0,
    val seededNumbersStayTaken: Boolean = true,
    val numberingBusy: Boolean = false,
    /** #377: the inventory's default warranty in months (owners), seeded from the summary like numbering. */
    val warrantyMonths: Int = ReceiptViewModel.DEFAULT_WARRANTY_MONTHS,
    val seededWarrantyMonths: Int = ReceiptViewModel.DEFAULT_WARRANTY_MONTHS,
    val warrantyBusy: Boolean = false,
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
    /** The export is running: the button says so and cannot be pressed twice. */
    val exportBusy: Boolean = false,
    /**
     * The last thing the export said -- "Saving… 12.4 MB", "Saved kitchen-2026-09-16.zip" -- and
     * null before the first one. It STAYS on screen rather than fading: a message that disappears
     * cannot be read by someone who looked away, and cannot be asserted by a Maestro flow either.
     */
    val exportStatus: String? = null,
    /** `UserDto.email_verified_at != null`. Null means the link has not been opened yet. */
    val emailVerified: Boolean = true,
    val newEmail: String = "",
    val emailPassword: String = "",
    val emailBusy: Boolean = false,
    /** What the last change-email or resend said; it STAYS, because a line that fades cannot be read twice. */
    val emailNotice: String? = null,
    /** The shared banner state, so the block and Home cannot disagree (see `Verification`). */
    val verification: VerificationState = VerificationState.HIDDEN,
    /** `GET /server`'s `ai.drafts`. False composes NOTHING of the AI block -- not even its heading. */
    val aiDrafts: Boolean = false,
    /** `GET /server`'s `ai.ask`. The AI block is composed for a server that has EITHER drafts or ask. */
    val aiAsk: Boolean = false,
    /** `ai.generic`: the operator configured something other than Anthropic, and the copy has to say so. */
    val aiGeneric: Boolean = false,
    /** The switch, already resolved against the capability by `autoDraftEnabled`. */
    val autoDraft: Boolean = false,
    /** `Speak answers` (slice 2). Off until turned on, independent of every capability: the phone speaks. */
    val speakAnswers: Boolean = false,
    /** `GET /me/ai`, whole (#186): the counter is decided from all of it, not from the taste alone. */
    val myAi: MyAi? = null,
    /** **Allow AI features** (App Store 5.1.2(i)); null until `GET /me/ai` has said, and then no switch is drawn. */
    val aiConsent: Boolean? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val displayNameDirty: Boolean get() = displayName.trim() != savedDisplayName

    /** Both boxes filled: the API needs the password on every change, so one without the other sends nothing. */
    val emailDirty: Boolean get() = newEmail.isNotBlank() && emailPassword.isNotEmpty()

    /** The account's strongest plan, not this inventory's (#186). Null renders no line at all. */
    val aiCounter: String? get() = AiCopy.aiCounter(myAi, AiWhere.ACCOUNT).text

    val aiPrivacy: String get() = AiCopy.privacy(aiGeneric)
    val passwordDirty: Boolean get() = currentPassword.isNotEmpty() || newPassword.isNotEmpty()

    /** 4.8: renaming and deleting the inventory are owner-only, hidden — not disabled — for anyone else (3.2). */
    val isOwner: Boolean get() = role == Role.OWNER
    val inventoryNameDirty: Boolean
        get() = isOwner && inventoryNameDraft.isNotBlank() && inventoryNameDraft.trim() != inventoryName

    /** The counter's integer, or null while the box does not hold one the API would take (0…1 000 000). */
    val nextNumber: Int?
        get() = nextNumberDraft.trim().toIntOrNull()?.takeIf { it in 0..COUNTER_EXHAUSTED }

    /**
     * `000-042` under the box, so the owner sets a counter position and reads back the number it will produce.
     * Null at [COUNTER_EXHAUSTED] and above, which is the counter's END and not a number — the screen says so
     * in words there instead.
     */
    val nextNumberPreview: String? get() = nextNumber?.let { counterNumber(it) }

    /** The fields the owner actually changed; empty means there is nothing to save. */
    val numberingChanges: Set<String>
        get() =
            buildSet {
                if (numberingAuto != seededNumberingAuto) add(NUMBERING_FIELD)
                if (nextNumber != null && nextNumber != seededNextNumber) add(NEXT_NUMBER_FIELD)
                if (numbersStayTaken != seededNumbersStayTaken) add(REUSE_NUMBERS_FIELD)
            }

    val numberingDirty: Boolean get() = numberingChanges.isNotEmpty()

    val canSaveNumbering: Boolean get() = isOwner && !numberingBusy && nextNumber != null && numberingDirty

    /** #377: **Save default warranty** is live once the owner picked another term. */
    val canSaveWarranty: Boolean get() = isOwner && !warrantyBusy && warrantyMonths != seededWarrantyMonths

    val busy: Boolean
        get() =
            displayNameBusy || passwordBusy || leaveBusy || signOutBusy ||
                inventoryNameBusy || deleteInventoryBusy || deleteAccountBusy || numberingBusy ||
                exportBusy || emailBusy
}

sealed interface SettingsEvent {
    /** The leave call succeeded; the screen pops to Scan and 6.8 takes over from there. */
    data object Left : SettingsEvent

    /**
     * `POST /me/password` revoked every other token, so the list on the screen below is stale. An EVENT and
     * not a call: the list lives in `TokensViewModel` now (`SettingsViewModel` was 677 lines and detekt's
     * `LargeClass` threshold is 600), and one screen forwarding one event is a visible seam where a
     * cross-view-model call would have been an invisible one.
     */
    data object TokensStale : SettingsEvent
}

/** Spec 4.8. Every mutating control is hidden for a role that may not use it; the view model refuses anyway. */
@Suppress("LongParameterList")
class SettingsViewModel(
    private val session: Session,
    private val account: AccountRepository,
    private val inventories: InventoryRepository,
    private val exports: ExportRepository,
    private val active: ActiveInventory,
    private val preferences: ScannerPreferences,
    private val ai: AiRepository,
    private val verification: Verification,
    capabilities: ServerCapabilities,
    baseUrl: BaseUrl,
    version: String,
    scope: CoroutineScope? = null,
    private val clock: AppClock = SystemClock,
    /** Null in hand-built test fixtures: no link to the web's printer settings. */
    private val printers: PrinterRepository? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val printersSetup = MutableStateFlow<String?>(null)

    /** The web page where this inventory's printers are set up (#420, decided question 17), or null. */
    val printersSetupUrl: StateFlow<String?> = printersSetup.asStateFlow()
    private var displayNameTouched = false
    private var numberingTouched = false
    private var warrantyTouched = false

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
        val numbering: Numbering,
        val nextNumber: Int,
        val reuseNumbers: Boolean,
        val warranty: Int,
        val email: String,
        val verified: Boolean,
        val displayName: String,
        val haptics: Boolean,
        val keepAwake: Boolean,
        val theme: ThemeChoice,
    )

    init {
        val repo = printers
        if (repo != null) {
            work.launch { printersSetup.value = (repo.list() as? ApiResult.Ok)?.value?.setupUrl }
        }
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
                    numbering = inventory?.numbering ?: Numbering.AUTO,
                    nextNumber = inventory?.nextNumber ?: 0,
                    reuseNumbers = inventory?.reuseNumbers ?: false,
                    warranty = inventory?.defaultWarrantyMonths ?: ReceiptViewModel.DEFAULT_WARRANTY_MONTHS,
                    email = user?.email.orEmpty(),
                    // Absent reads as verified: the API always sends the field, and nagging because a
                    // response was missing one is worse than not nagging at all.
                    verified = user?.emailVerifiedAt != null,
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
                        emailVerified = ambient.verified,
                        savedDisplayName = ambient.displayName,
                        displayName = if (displayNameTouched) it.displayName else ambient.displayName,
                        hapticsEnabled = ambient.haptics,
                        keepAwake = ambient.keepAwake,
                        theme = ambient.theme,
                        // Seeded from the server until the owner touches the block, exactly as the display
                        // name is: a refetch after a save has to be able to correct what is on screen, and a
                        // switched inventory brings its OWN settings with it.
                        numberingAuto = if (numberingTouched) it.numberingAuto else ambient.numbering == Numbering.AUTO,
                        nextNumberDraft = if (numberingTouched) it.nextNumberDraft else ambient.nextNumber.toString(),
                        numbersStayTaken = if (numberingTouched) it.numbersStayTaken else !ambient.reuseNumbers,
                        // The seeds always follow the server, touched or not: they are what "changed" is
                        // measured against, and a refresh that corrected the counter while the owner had the
                        // block open must correct what Save compares to as well.
                        seededNumberingAuto = ambient.numbering == Numbering.AUTO,
                        seededNextNumber = ambient.nextNumber,
                        seededNumbersStayTaken = !ambient.reuseNumbers,
                        warrantyMonths = if (warrantyTouched) it.warrantyMonths else ambient.warranty,
                        seededWarrantyMonths = ambient.warranty,
                    )
                }
            }
        }
        // Settings is where a person goes after the operator has changed something, and it is the one screen
        // that renders both halves of the capability. `refresh()` is a no-op for an origin already asked.
        // Its OWN collector rather than a sixth flow in the ambient `combine`: `combine` tops out at five
        // typed arguments, and folding these two in would cost the whole block its types for nothing.
        work.launch {
            combine(capabilities.ai, preferences.autoDraftChoice) { capability, choice ->
                capability to autoDraftEnabled(choice, capability)
            }.collect { (capability, on) ->
                mutable.update {
                    it.copy(
                        aiDrafts = capability.drafts,
                        aiAsk = capability.ask,
                        aiGeneric = capability.generic,
                        autoDraft = on,
                    )
                }
            }
        }
        // Its own collector and not a third flow in the `combine` above: speaking is the PHONE's setting and
        // is gated on no capability at all, so pairing it with one would read as though it were.
        work.launch {
            preferences.speakAnswers.collect { on -> mutable.update { it.copy(speakAnswers = on) } }
        }
        // The permission's one source is `AiConsent`, which every `GET /me/ai` and every consent call writes.
        work.launch { ai.consentGranted.collect { on -> mutable.update { it.copy(aiConsent = on) } } }
        // `force`: Settings is exactly where a person goes after the operator has turned something on, and a
        // cached "this server has no AI" from the moment the app started would make that trip pointless.
        work.launch {
            capabilities.refresh(force = true)
            refreshAllowance()
        }
        work.launch { verification.state.collect { v -> mutable.update { it.copy(verification = v) } } }
        // The numbering block reads `next_number`, which every create moves, and `ActiveInventory`'s summary is
        // only ever rewritten by `Session.refreshInventories()` — which nothing on the way to this screen calls.
        // The block therefore opened on the counter as it stood when the inventory was SELECTED, and saving it
        // wound the real counter back to that. `HubViewModel.refresh` refreshes for the same reason.
        work.launch { session.refreshInventories() }
    }

    fun setAutoDraft(on: Boolean) = preferences.setAutoDraft(on)

    fun setSpeakAnswers(on: Boolean) = preferences.setSpeakAnswers(on)

    /** A failure leaves the switch where the server has it: the state is `AiConsent`'s, not this press's. */
    fun setAiConsent(on: Boolean) {
        work.launch { ai.setConsent(on) }
    }

    /**
     * `GET /me/ai`. A failure is SILENT on purpose: the counter is a nicety beside the switch, and a screen
     * that raised an error banner because it could not learn how many free drafts were left would make a
     * failure of something the person did not ask for.
     */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowance()) {
            is ApiResult.Ok -> mutable.update { it.copy(myAi = result.value) }
            is ApiResult.Err -> Unit
        }
    }

    fun setNewEmail(value: String) {
        mutable.update { it.copy(newEmail = value, emailNotice = null, fieldErrors = it.fieldErrors - "new_email") }
    }

    fun setEmailPassword(value: String) {
        mutable.update {
            it.copy(emailPassword = value, emailNotice = null, fieldErrors = it.fieldErrors - "current_password")
        }
    }

    /** The banner's Resend and the block's Resend are the same call on the same object (see `Verification`). */
    fun resendVerification() = verification.resend()

    /**
     * `POST /me/email`. The address does not move here -- it moves when the link in the mail to the new
     * address is opened, in a browser -- so the sentence says so and the block stays where it is.
     *
     * The local equality check is the one refusal this app makes itself. The API answers the same case with a
     * 422, but getting there costs the server an argon2 verify and the caller one of their per-IP mail slots,
     * for an answer a string comparison already holds.
     */
    fun changeEmail() {
        val snapshot = mutable.value
        if (snapshot.emailBusy || !snapshot.emailDirty) return
        val target = snapshot.newEmail.trim().lowercase()
        if (target == snapshot.email.trim().lowercase()) {
            mutable.update { it.copy(fieldErrors = it.fieldErrors + ("new_email" to AuthCopy.EMAIL_SAME)) }
            return
        }
        work.launch {
            mutable.update {
                it.copy(
                    emailBusy = true,
                    emailNotice = null,
                    error = null,
                    errorMessage = null,
                    fieldErrors = it.fieldErrors - "new_email" - "current_password",
                )
            }
            when (val result = account.changeEmail(target, snapshot.emailPassword)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(
                            emailBusy = false,
                            // Both boxes are cleared, and the password box above all: it is a field of a data
                            // class that a crash dump or a Compose inspector prints in full.
                            newEmail = "",
                            emailPassword = "",
                            emailNotice = AuthCopy.changeEmailSent(target),
                        )
                    }
                is ApiResult.Err -> mutable.update { it.withEmailError(result.error) }
            }
        }
    }

    /**
     * `POST /me/email`'s refusals, each on the box that can fix it. A screen-level error line would put
     * "that is not your current password" as far from the password box as the layout allows.
     */
    private fun SettingsUiState.withEmailError(error: TaldroError): SettingsUiState {
        val sentence = AuthCopy.changeEmailFailure(error)
        val field =
            when {
                error is TaldroError.InvalidCredentials -> "current_password"
                error is TaldroError.EmailTaken -> "new_email"
                error is TaldroError.Validation && error.fields.any { it.field == "new_email" } -> "new_email"
                else -> null
            }
        return if (field != null) {
            copy(emailBusy = false, error = error, fieldErrors = fieldErrors + (field to sentence))
        } else {
            // A 429 or a 503 is about the server, not about either box; it goes on the block's own line.
            copy(emailBusy = false, error = error, emailNotice = sentence)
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
                    // The server revoked every other token, so the list on screen is stale (4.8). The list
                    // is `TokensViewModel`'s now, so this says so instead of reaching across.
                    eventChannel.emit(SettingsEvent.TokensStale)
                }

                is ApiResult.Err -> mutable.update { it.copy(passwordBusy = false).withError(result.error) }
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

    // --- API section 9: the inventory's numbering, owner only ---

    fun setNumberingAuto(on: Boolean) {
        numberingTouched = true
        mutable.update { it.copy(numberingAuto = on, fieldErrors = it.fieldErrors - "numbering") }
    }

    fun setNextNumber(value: String) {
        numberingTouched = true
        mutable.update { it.copy(nextNumberDraft = value, fieldErrors = it.fieldErrors - "next_number") }
    }

    fun setNumbersStayTaken(on: Boolean) {
        numberingTouched = true
        mutable.update { it.copy(numbersStayTaken = on, fieldErrors = it.fieldErrors - "reuse_numbers") }
    }

    /**
     * One `PATCH /inventories/{inv}` carrying all three, then a refetch: the server's answer is what the block
     * shows next, because the counter may already be past the value that was set (it skips whatever is held).
     *
     * The role is recomputed continuously from `active.current`, so the guard here is the other half of the
     * screen's hiding rule: a downgrade with the block open must not be able to write.
     */
    fun saveNumbering() {
        val state = mutable.value
        val name = state.inventoryName ?: return
        if (!state.canSaveNumbering) return
        val changed = state.numberingChanges
        work.launch {
            mutable.update { it.copy(numberingBusy = true, error = null, errorMessage = null) }
            // Only what changed. An unchanged field is ABSENT, which this endpoint reads as "leave it alone":
            // sending all three would carry a `next_number` this screen may have been holding since before the
            // last create, and the counter would go backwards for a switch nobody touched.
            val result =
                inventories.setNumbering(
                    name = name,
                    numbering =
                        if (NUMBERING_FIELD in changed) {
                            if (state.numberingAuto) Numbering.AUTO else Numbering.OFF
                        } else {
                            null
                        },
                    nextNumber = if (NEXT_NUMBER_FIELD in changed) state.nextNumber else null,
                    reuseNumbers = if (REUSE_NUMBERS_FIELD in changed) !state.numbersStayTaken else null,
                )
            when (result) {
                is ApiResult.Ok -> {
                    numberingTouched = false
                    session.refreshInventories()
                    mutable.update { it.copy(numberingBusy = false) }
                }

                is ApiResult.Err -> mutable.update { it.copy(numberingBusy = false).withError(result.error) }
            }
        }
    }

    /** #377: one of `PurchaseCopy.TERMS`, owners only. */
    fun setWarrantyMonths(months: Int) {
        warrantyTouched = true
        mutable.update { it.copy(warrantyMonths = months.coerceIn(0, MAX_WARRANTY_MONTHS)) }
    }

    /** #377: `PATCH /inventories/{inv}` with `default_warranty_months` alone (and the name it requires). */
    fun saveWarranty() {
        val state = mutable.value
        val name = state.inventoryName ?: return
        if (!state.canSaveWarranty) return
        work.launch {
            mutable.update { it.copy(warrantyBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.setDefaultWarranty(name, state.warrantyMonths)) {
                is ApiResult.Ok -> {
                    warrantyTouched = false
                    session.refreshInventories()
                    mutable.update { it.copy(warrantyBusy = false) }
                }
                is ApiResult.Err -> mutable.update { it.copy(warrantyBusy = false).withError(result.error) }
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

    /**
     * Spec "Clients": Settings -> **Export inventory** -> the system file picker with the suggested
     * name, streamed to whatever the person chose. Any member may; there is no role gate here,
     * because a viewer already reads everything this file holds.
     *
     * The picker is opened first and the request second, in that order and not the other way: the
     * cooldown is spent by the request, and a person who opens the picker and changes their mind
     * must not have locked their own inventory out for a minute.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun exportInventory(exporter: FileExporter) {
        val name = mutable.value.inventoryName ?: return
        if (mutable.value.exportBusy) return
        work.launch {
            mutable.update {
                it.copy(exportBusy = true, exportStatus = null, error = null, errorMessage = null)
            }
            val fileName = exportFileName(name, clock.now())
            val sink =
                try {
                    exporter.create(fileName, ZIP_MIME)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // The provider the person picked would not open the document for writing; its message is
                    // a platform's wording about a URI, so the sentence replaces it. On
                    // `viewModelScope` an uncaught throw here is the app dying; it is a failed save.
                    mutable.update {
                        it
                            .copy(exportBusy = false)
                            .withError(TaldroError.Refused(ExportRepository.SAVE_FAILED))
                    }
                    return@launch
                }
            if (sink == null) {
                // Cancelled. Not an error, and not a message either: the person already knows.
                mutable.update { it.copy(exportBusy = false) }
                return@launch
            }
            val result =
                exports.export(sink) { written ->
                    mutable.update { it.copy(exportStatus = "Saving… ${formatBytes(written)}") }
                }
            mutable.update { state ->
                when (result) {
                    is ApiResult.Ok ->
                        state.copy(exportBusy = false, exportStatus = "Saved $fileName")
                    is ApiResult.Err ->
                        state.copy(exportBusy = false, exportStatus = null).withError(result.error)
                }
            }
        }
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
                    // `DELETE /me` and `POST /me/password` are the only two senders of a password that come
                    // through HERE: `changeEmail` has its own mapper, `withEmailError`, because its 401 has a
                    // different sentence and a different box. A third arm on this `when` was written and then
                    // removed -- it could never be reached, and a mutation of it stayed green, which is what
                    // an unreachable rule looks like.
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
        /** #377: the API's `default_warranty_months` ceiling. */
        const val MAX_WARRANTY_MONTHS = 120

        /** The `details[].field` values Settings renders on a `settings.fieldError.<field>` node. */
        val MAPPED_FIELDS =
            setOf(
                "display_name",
                "current_password",
                "new_email",
                "new_password",
                "name",
                "password",
                NUMBERING_FIELD,
                NEXT_NUMBER_FIELD,
                REUSE_NUMBERS_FIELD,
            )
    }
}
