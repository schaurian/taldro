package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.Session
import com.taldro.app.auth.isOwner
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.InventoryRepository
import com.taldro.app.repo.TrashRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

/**
 * The inventory hub (redesign spec 3.5). Every count on this screen is a real listing, because the API has no
 * counts endpoint: `list_trash`, `list_members` and — for an owner — `list_invites`. A count that has not landed
 * yet is null and the tile simply carries no number; it is never rendered as a zero it does not know to be true.
 */
data class HubUiState(
    val inventoryName: String = "",
    val role: Role? = null,
    val itemCount: Long = 0,
    /** The inventory row's own `updated_at`. Not drawn: it ignores item edits (app sweep 2, #8, `summaryOf`). */
    val updatedAt: Instant? = null,
    val trashCount: Int? = null,
    val memberCount: Int? = null,
    val inviteCount: Int? = null,
    val inventoryCount: Int = 0,
    val loading: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    /**
     * The one owner-only tile is **Invite codes**. `list_members` takes `Member<Viewer>`
     * (api/src/inventories/members.rs:102-105) and the web offers Members to every role, so **People** is
     * visible to everybody; the API has no "admin" role at all — viewer, editor, owner (3.5).
     */
    val isOwner: Boolean get() = role == Role.OWNER
}

/**
 * Spec 3.5. Read-only: the hub navigates and counts, and every write it points at lives on the screen it opens.
 * `scope` is the test seam, as everywhere else in `vm/`.
 */
class HubViewModel(
    private val session: Session,
    private val inventories: InventoryRepository,
    private val trash: TrashRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(ambient(active.current.value, session.inventories.value))
    val state: StateFlow<HubUiState> = mutable.asStateFlow()

    /** Set by the first [refreshOnResume]; see it for why this is not a local of the screen's effect. */
    private var listedOnce = false

    init {
        work.launch {
            combine(active.current, session.inventories) { current, all -> ambient(current, all) }
                .collect { next ->
                    mutable.update {
                        it.copy(
                            inventoryName = next.inventoryName,
                            role = next.role,
                            itemCount = next.itemCount,
                            updatedAt = next.updatedAt,
                            inventoryCount = next.inventoryCount,
                        )
                    }
                }
        }
        refresh()
    }

    /** The part of the state `InventorySummary` and the session's list answer without a request. */
    private fun ambient(
        current: InventorySummary?,
        all: List<InventorySummary>,
    ): HubUiState =
        HubUiState(
            inventoryName = current?.name.orEmpty(),
            role = current?.role(),
            itemCount = current?.itemCount ?: 0,
            updatedAt = current?.updatedAt,
            inventoryCount = all.size,
        )

    /**
     * `init` has already started the first listing, so the RESUMED that first composes this screen must not start
     * a second one racing it — but every LATER return to this entry has to recount, because the screens the hub
     * opens are exactly the ones that change what it counts.
     *
     * The flag lives here, on the view model, and not in the screen's `LaunchedEffect`. It was a local of that
     * effect, and the effect is cancelled and restarted every time the hub is covered by one of its own
     * destinations: the flag reset to `true` on the way back and swallowed the one RESUMED it existed to act on.
     * `14-trash` caught it — empty the trash, go back, and the tile still read the count it had on the way in.
     * The view model survives that push, so the "already listed once" fact belongs to it.
     */
    fun refreshOnResume() {
        if (listedOnce) refresh() else listedOnce = true
    }

    /**
     * The three listings, in one launch so the tiles settle together. The invites call is made only for an owner:
     * `list_invites` is owner-gated, and asking as an editor would paint a 403 banner over a screen whose only
     * job is to open other screens.
     */
    fun refresh() {
        // The role is read from `ActiveInventory` at the moment of the call, not from this view model's own
        // state: the collector above writes that state in a coroutine of its own, so a refresh launched in the
        // same `init` can run before it and would see whatever role the state was constructed with.
        val owner = active.current.value.isOwner
        work.launch {
            mutable.update { it.copy(loading = true, error = null, errorMessage = null) }
            // The HEADLINE, not just the tiles. "247 items · last changed 2 days ago" comes from
            // `InventorySummary`, which lives in `ActiveInventory` and is only ever rewritten by
            // `Session.refreshInventories()`. Nothing on this screen called it, so the three tile counts
            // recounted on every return while the line above them kept whatever the summary said when the
            // inventory was selected — an item added on another device, or on Home one push away, never moved
            // it. The collector in `init` picks the new summary up as soon as this lands.
            session.refreshInventories()
            when (val result = trash.list()) {
                is ApiResult.Ok -> mutable.update { it.copy(trashCount = result.value.size) }
                is ApiResult.Err -> mutable.update { it.withError(result.error) }
            }
            when (val result = inventories.members()) {
                is ApiResult.Ok -> mutable.update { it.copy(memberCount = result.value.size) }
                is ApiResult.Err -> mutable.update { it.withError(result.error) }
            }
            if (owner) {
                when (val result = inventories.invites()) {
                    is ApiResult.Ok -> mutable.update { it.copy(inviteCount = result.value.size) }
                    is ApiResult.Err -> mutable.update { it.withError(result.error) }
                }
            }
            mutable.update { it.copy(loading = false) }
        }
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    private fun HubUiState.withError(error: TaldroError): HubUiState =
        copy(
            error = error,
            errorMessage =
                when (error) {
                    is TaldroError.Network -> "No connection"
                    is TaldroError.Timeout -> "That took too long"
                    is TaldroError.Forbidden -> "You can only view this inventory"
                    is TaldroError.NotFound -> "That is gone"
                    else -> error.message.ifBlank { "Something went wrong" }
                },
        )
}
