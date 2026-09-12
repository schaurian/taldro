package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What `restore()` found (spec 6.2). */
sealed interface RestoreResult {
    /** Nothing stored, or `GET /me` answered 401 and the store was wiped. */
    data object NoSession : RestoreResult

    /** `activeSelected = false` → the Main graph opens on Inventories (task 4). */
    data class Restored(
        val session: StoredSession,
        val activeSelected: Boolean,
    ) : RestoreResult

    /** `GET /me` failed on the network: the session is kept and Scan shows [SessionNotice.Offline]. */
    data class Offline(
        val session: StoredSession,
    ) : RestoreResult
}

/** Where [Session.signIn] leaves the account once the token is stored (spec 4.1, 4.2). */
sealed interface SignInLanding {
    /** The token alone, with no request and no inventory; how tests and fixtures put a session in place. */
    data object None : SignInLanding

    /** A login: `GET /inventories`, then the only inventory is selected; with several, none is. */
    data object AfterLogin : SignInLanding

    /** A register: the response carries the inventory the account landed in (invite or bootstrap), no fetch. */
    data class AfterRegister(
        val inventory: InventorySummary,
    ) : SignInLanding
}

/** Thrown by task 4's `selectInventory(id)` when the id is not listed even after a refresh; 6.8 takes over. */
class InventoryGone(
    val inventoryId: String,
) : Exception("inventory $inventoryId is no longer visible")

/**
 * The session (spec 6.2). Built last by AppGraph over [SessionParts]; everything below it reads [ActiveInventory].
 * One non-reentrant [Mutex] serialises every mutation, no public function calls another one while holding it, and
 * no network call runs under it except inside [restore].
 */
class Session(
    private val store: TokenStore,
    private val client: TaldroClient,
    private val activeInventory: ActiveInventory,
    private val parts: SessionParts,
    @Suppress("UnusedPrivateProperty", "unused")
    private val commands: ReceiveChannel<SessionCommand>,
    private val scope: CoroutineScope,
) {
    private val sessionMutex = Mutex()

    private val _current = MutableStateFlow<StoredSession?>(null)
    val current: StateFlow<StoredSession?> = _current.asStateFlow()

    private val _user = MutableStateFlow<UserDto?>(null)
    val user: StateFlow<UserDto?> = _user.asStateFlow()

    private val _inventories = MutableStateFlow<List<InventorySummary>>(emptyList())
    val inventories: StateFlow<List<InventorySummary>> = _inventories.asStateFlow()

    val active: StateFlow<InventorySummary?> get() = activeInventory.current

    private val _notice = MutableStateFlow<SessionNotice?>(null)
    val notice: StateFlow<SessionNotice?> = _notice.asStateFlow()

    /** The rebuild the last `selectInventory` launched; task 4's command handler joins it. */
    var indexRebuild: Job? = null
        private set

    /**
     * Launch: the stored token is validated with `GET /me`, then `GET /inventories` picks the active inventory —
     * the remembered id if it is still listed, else the only inventory, else none. Holds the mutex throughout
     * (nothing else runs at launch); a 401 wipes once, so the `onUnauthorized` hook that fires on the same 401 finds
     * `current == null` and returns.
     */
    suspend fun restore(): RestoreResult =
        sessionMutex.withLock {
            val stored = store.read() ?: return@withLock RestoreResult.NoSession
            // Published before the first call so client.token() carries the stored bearer.
            _current.value = stored
            when (val me = client.call { account.me() }) {
                is ApiResult.Ok -> _user.value = me.value
                is ApiResult.Err ->
                    return@withLock if (me.error is TaldroError.Unauthorized) {
                        wipe(SignOutReason.Expired)
                        RestoreResult.NoSession
                    } else {
                        // Network, timeout, 500, 503: keep the session and open at the shelf with a banner.
                        _notice.value = SessionNotice.Offline
                        RestoreResult.Offline(stored)
                    }
            }
            val listed =
                when (val list = client.call { inventories.listInventories() }) {
                    is ApiResult.Ok -> list.value
                    // The token is good; only the list failed. Nothing is written, so the memory survives the launch.
                    is ApiResult.Err -> return@withLock RestoreResult.Restored(stored, activeSelected = false)
                }
            _inventories.value = listed
            val picked = listed.firstOrNull { it.id == stored.activeInventoryId } ?: listed.singleOrNull()
            val session = stored.copy(activeInventoryId = picked?.id)
            activeInventory.set(picked)
            if (session != stored) store.write(session)
            _current.value = session
            RestoreResult.Restored(session, activeSelected = picked != null)
        }

    /**
     * After login or register: the token is stored and becomes visible to `client.token()`, then the account lands
     * as [landing] says. The whole sequence runs on the application [scope] and the caller only awaits it: publishing
     * `current` swaps SignIn out, and SignIn's view model is cleared with it, which must not cancel the selection
     * half-way. A register's inventory is selected under the same lock hold, before `current` is published; a login
     * needs the published token for `GET /inventories`, so Main composes before its pick lands.
     */
    suspend fun signIn(
        baseUrl: String,
        token: String,
        user: UserDto,
        landing: SignInLanding = SignInLanding.None,
    ) {
        scope
            .async {
                sessionMutex.withLock {
                    val session = StoredSession(baseUrl, token, user.id, activeInventoryId = null)
                    _user.value = user
                    _inventories.value = emptyList()
                    _notice.value = null
                    if (landing is SignInLanding.AfterRegister) {
                        applySelection(session, landing.inventory)
                    } else {
                        store.write(session)
                        activeInventory.set(null)
                        _current.value = session
                    }
                }
                if (landing == SignInLanding.AfterLogin) {
                    // Unlocked (6.2): refreshInventories is a network call, and selectInventory takes the lock itself.
                    refreshInventories()
                    _inventories.value.singleOrNull()?.let { selectInventory(it) }
                }
            }.await()
    }

    /** `GET /inventories`, never under the mutex (6.2). Task 4 returns the ApiResult and refreshes the ListCache. */
    suspend fun refreshInventories() {
        if (_current.value == null) return
        when (val list = client.call { inventories.listInventories() }) {
            is ApiResult.Ok -> _inventories.value = list.value
            is ApiResult.Err -> Unit
        }
    }

    /**
     * The summary variant of 6.2: Join (4.2) and the register response already carry the inventory, so there is no
     * fetch. Order: pipeline, Tape, the two caches, the store and `active`, then the index and its rebuild.
     */
    suspend fun selectInventory(summary: InventorySummary) =
        sessionMutex.withLock {
            val stored = _current.value ?: return@withLock
            applySelection(stored, summary)
        }

    /** Idempotent (11.4). UserRequested logs out best effort first, off the mutex; Expired sends nothing. */
    suspend fun signOut(reason: SignOutReason) {
        if (_current.value == null) return
        if (reason == SignOutReason.UserRequested) {
            client.call { auth.logout() }
        }
        sessionMutex.withLock {
            if (_current.value == null) return@withLock
            wipe(reason)
        }
    }

    fun clearNotice() {
        _notice.value = null
    }

    /**
     * [summary] becomes the active inventory of [base], under the mutex. `active` is set before `current` is
     * published, so an observer that `current` wakes (TaldroApp's graph switch) never sees the new session without
     * it; the rebuild is launched last, once the token it needs is visible.
     */
    private suspend fun applySelection(
        base: StoredSession,
        summary: InventorySummary,
    ) {
        parts.pipeline?.reset()
        parts.tape?.clear()
        parts.itemCache?.clear()
        parts.listCache?.clear()
        _inventories.value = _inventories.value.upsert(summary)
        val next = base.copy(activeInventoryId = summary.id)
        store.write(next)
        activeInventory.set(summary)
        _current.value = next
        parts.index?.clear()
        indexRebuild = parts.index?.let { index -> scope.launch { index.rebuild() } }
    }

    /** The wiping order of spec 11.4, verbatim. A null part is skipped. Runs under the mutex. */
    private suspend fun wipe(reason: SignOutReason) {
        parts.pipeline?.reset()
        store.clear()
        parts.itemCache?.clear()
        parts.listCache?.clear()
        parts.index?.clear()
        parts.tape?.clear()
        parts.images?.clearAll()
        parts.scanner?.disarm()
        indexRebuild?.cancel()
        indexRebuild = null
        _current.value = null
        _user.value = null
        _inventories.value = emptyList()
        activeInventory.set(null)
        _notice.value = SessionNotice.SignedOut(reason)
    }

    private fun List<InventorySummary>.upsert(summary: InventorySummary): List<InventorySummary> =
        if (any { it.id == summary.id }) {
            map { if (it.id == summary.id) summary else it }
        } else {
            this + summary
        }
}
