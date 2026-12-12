package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.isOwner
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanContext
import com.taldro.app.plan.PlanCopy
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What a new invite starts as, the web's defaults (`InvitesPage.tsx`): a week and one use. An invite
 * that never expires and admits anybody any number of times is a standing key to the inventory, and
 * it should take a deliberate blank field to make one (security audit M3).
 */
private const val DEFAULT_INVITE_EXPIRY_HOURS = "168"
private const val DEFAULT_INVITE_MAX_USES = "1"

data class MembersUiState(
    val inventoryName: String = "",
    val isOwner: Boolean = false,
    val meUserId: String? = null,
    val members: List<MemberDto> = emptyList(),
    val invites: List<InviteDto> = emptyList(),
    val loading: Boolean = false,
    val busyUserId: String? = null,
    val busyInviteId: String? = null,
    val composing: Boolean = false,
    val inviteRole: Role = Role.EDITOR,
    val expiryHours: String = DEFAULT_INVITE_EXPIRY_HOURS,
    val maxUses: String = DEFAULT_INVITE_MAX_USES,
    val creating: Boolean = false,
    val newInvite: InviteDto? = null,
    val leaveBusy: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    /**
     * The reader is the only owner: they can neither leave nor change their own role until somebody else is one
     * (the API's `last_owner`), so **Leave** is shown disabled with the reason, as on the web's People page.
     */
    val soleOwner: Boolean
        get() = isOwner && members.count { Role.fromWire(it.role.value) == Role.OWNER } == 1
}

sealed interface MembersEvent {
    /** The leave call succeeded; the screen pops to Scan and 6.8 takes over from there. */
    data object Left : MembersEvent
}

/** Spec 4.9. Editors and viewers see the member list only, so 403 forbidden is unreachable by design. */
class MembersViewModel(
    private val session: Session,
    private val inventories: InventoryRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(MembersUiState())
    val state: StateFlow<MembersUiState> = mutable.asStateFlow()

    private val eventChannel = MutableSharedFlow<MembersEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<MembersEvent> = eventChannel.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        work.launch {
            val owner = active.current.value.isOwner
            mutable.update {
                it.copy(
                    loading = true,
                    isOwner = owner,
                    inventoryName =
                        active.current.value
                            ?.name
                            .orEmpty(),
                    meUserId = session.current.value?.userId,
                    error = null,
                    errorMessage = null,
                )
            }
            when (val result = inventories.members()) {
                is ApiResult.Ok -> mutable.update { it.copy(members = result.value) }
                is ApiResult.Err -> mutable.update { it.withError(result.error) }
            }
            if (owner) {
                when (val result = inventories.invites()) {
                    is ApiResult.Ok -> mutable.update { it.copy(invites = result.value) }
                    is ApiResult.Err -> mutable.update { it.withError(result.error) }
                }
            }
            mutable.update { it.copy(loading = false) }
        }
    }

    /** The row carries exactly one testTag, so the chooser is a chip that advances viewer → editor → owner. */
    fun cycleRole(userId: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyUserId != null) return
        if (userId == snapshot.meUserId) return
        val member = snapshot.members.firstOrNull { it.userId == userId } ?: return
        val next = nextRole(Role.fromWire(member.role.value))
        work.launch {
            mutable.update { it.copy(busyUserId = userId, error = null, errorMessage = null) }
            when (val result = inventories.setRole(userId, next)) {
                is ApiResult.Ok ->
                    mutable.update { current ->
                        current.copy(
                            busyUserId = null,
                            members = current.members.map { if (it.userId == userId) result.value else it },
                        )
                    }

                is ApiResult.Err -> mutable.update { it.copy(busyUserId = null).withError(result.error) }
            }
        }
    }

    /**
     * Never the caller's own row: `DELETE …/members/{me}` must run the inventory-gone rule of 6.8, and
     * [leave] is the one place that does. `MembersScreen` renders neither control on that row.
     */
    fun remove(userId: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyUserId != null) return
        if (userId == snapshot.meUserId) return
        work.launch {
            mutable.update { it.copy(busyUserId = userId, error = null, errorMessage = null) }
            when (val result = inventories.remove(userId)) {
                is ApiResult.Ok ->
                    mutable.update { current ->
                        current.copy(busyUserId = null, members = current.members.filterNot { it.userId == userId })
                    }

                is ApiResult.Err -> mutable.update { it.copy(busyUserId = null).withError(result.error) }
            }
        }
    }

    fun toggleCompose() {
        mutable.update { it.copy(composing = !it.composing, newInvite = null, error = null, errorMessage = null) }
    }

    fun cycleInviteRole() {
        mutable.update { it.copy(inviteRole = nextRole(it.inviteRole)) }
    }

    fun setExpiryHours(value: String) {
        mutable.update { it.copy(expiryHours = value, errorMessage = null) }
    }

    fun setMaxUses(value: String) {
        mutable.update { it.copy(maxUses = value, errorMessage = null) }
    }

    fun createInvite() {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.creating) return
        val hours = snapshot.expiryHours.trim()
        val cap = snapshot.maxUses.trim()
        val expires = if (hours.isEmpty()) null else hours.toIntOrNull()
        val uses = if (cap.isEmpty()) null else cap.toIntOrNull()
        if (hours.isNotEmpty() && expires == null) {
            mutable.update { it.copy(errorMessage = "Hours must be a whole number") }
            return
        }
        if (cap.isNotEmpty() && uses == null) {
            mutable.update { it.copy(errorMessage = "Max uses must be a whole number") }
            return
        }
        work.launch {
            mutable.update { it.copy(creating = true, error = null, errorMessage = null) }
            when (val result = inventories.createInvite(snapshot.inviteRole, expires, uses)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(
                            creating = false,
                            composing = false,
                            expiryHours = DEFAULT_INVITE_EXPIRY_HOURS,
                            maxUses = DEFAULT_INVITE_MAX_USES,
                            newInvite = result.value,
                            invites = it.invites + result.value,
                        )
                    }

                is ApiResult.Err -> mutable.update { it.copy(creating = false).withError(result.error) }
            }
        }
    }

    fun revokeInvite(id: String) {
        val snapshot = mutable.value
        if (!snapshot.isOwner || snapshot.busyInviteId != null) return
        work.launch {
            mutable.update { it.copy(busyInviteId = id, error = null, errorMessage = null) }
            when (val result = inventories.revokeInvite(id)) {
                is ApiResult.Ok ->
                    mutable.update { current ->
                        current.copy(
                            busyInviteId = null,
                            invites = current.invites.filterNot { it.id == id },
                            newInvite = current.newInvite?.takeIf { it.id != id },
                        )
                    }

                is ApiResult.Err -> mutable.update { it.copy(busyInviteId = null).withError(result.error) }
            }
        }
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    /**
     * `DELETE /inventories/{inv}/members/{me}`, then the inventory-gone rule (6.8). Leave lives on People on every
     * platform now (design review r2: it was on People on the web and under Inventory settings in the app), and
     * this is the one path that runs it -- [remove] still refuses the caller's own row.
     */
    fun leave() {
        val inventoryId = active.id ?: return
        val userId = session.current.value?.userId ?: return
        if (mutable.value.leaveBusy) return
        work.launch {
            mutable.update { it.copy(leaveBusy = true, error = null, errorMessage = null) }
            when (val result = inventories.leave(userId)) {
                is ApiResult.Ok -> {
                    eventChannel.tryEmit(MembersEvent.Left)
                    session.onInventoryGone(inventoryId)
                    mutable.update { it.copy(leaveBusy = false) }
                }

                is ApiResult.Err -> mutable.update { it.copy(leaveBusy = false).withError(result.error) }
            }
        }
    }

    private fun nextRole(role: Role): Role =
        when (role) {
            Role.VIEWER -> Role.EDITOR
            Role.EDITOR -> Role.OWNER
            Role.OWNER -> Role.VIEWER
        }

    private fun MembersUiState.withError(error: TaldroError): MembersUiState =
        copy(
            error = error,
            errorMessage =
                when (error) {
                    // #186: a promotion past the plan's seats. With its numbers, because the owner reading it is
                    // the one person who can free a seat (web plan, decided question 5).
                    is TaldroError.PlanRefused -> PlanCopy.refusalSentence(error.refusal, PlanContext.PROMOTE)
                    is TaldroError.LastOwner -> "Make someone else an owner first"
                    is TaldroError.Validation -> error.fields.joinToString("; ") { "${it.field}: ${it.message}" }
                    is TaldroError.Network -> "No connection"
                    is TaldroError.Timeout -> "That took too long"
                    is TaldroError.Forbidden -> "Only an owner can do that"
                    is TaldroError.NotFound -> "That is gone"
                    else -> error.message.ifBlank { "Something went wrong" }
                },
        )
}
