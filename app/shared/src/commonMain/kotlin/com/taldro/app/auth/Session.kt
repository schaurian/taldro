package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.onOk
import com.taldro.app.repo.upsert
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
import kotlin.coroutines.cancellation.CancellationException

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

    /**
     * True while the signed-in user must choose: nothing is active and there is not exactly one inventory to select
     * automatically. Raised by [restore], by the refresh that follows a login and by 6.8 phase three; cleared by a
     * selection and by sign-out. `MainNavHost` keeps Inventories on top while it is true. A state, not an event:
     * [restore] raises it before the Main graph is composed, and a late subscriber still reads it.
     */
    private val _mustPickInventory = MutableStateFlow(false)
    val mustPickInventory: StateFlow<Boolean> = _mustPickInventory.asStateFlow()

    /** The rebuild the last selection launched; the [SessionCommand.SwitchInventory] handler joins it. */
    var indexRebuild: Job? = null
        private set

    init {
        // Both run on the application scope for the session's whole life (6.2): they outlive pipeline.reset().
        // Each body is guarded, because a single throw would end the collector for the rest of the process: the
        // scope is a SupervisorJob, so nothing restarts it and nothing reports it, and from then on every
        // SessionCommand and every ActiveInventory.reportGone would be dropped silently.
        scope.launch {
            for (command in commands) guarded("a session command") { handle(command) }
        }
        scope.launch {
            activeInventory.gone.collect { id -> guarded("the inventory-gone rule") { onInventoryGone(id) } }
        }
    }

    /**
     * Runs [block], swallowing anything it throws but cancellation — which is the scope shutting down and must
     * propagate. Used only by the two long-lived collectors of `init`, whose failure would be permanent.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(
        what: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            println("taldro: session dropped $what: $failure")
        }
    }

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
                    // The token is good; only the list failed. Nothing is written, so the memory survives the
                    // launch; with nothing active the user lands on Inventories, which refetches on entry.
                    is ApiResult.Err -> {
                        _mustPickInventory.value = true
                        return@withLock RestoreResult.Restored(stored, activeSelected = false)
                    }
                }
            _inventories.value = listed
            parts.listCache?.put(ListKeys.INVENTORIES, listed)
            val picked = listed.firstOrNull { it.id == stored.activeInventoryId } ?: listed.singleOrNull()
            val session = stored.copy(activeInventoryId = picked?.id)
            activeInventory.set(picked)
            if (session != stored) store.write(session)
            _current.value = session
            // Only with something active: a rebuild against no inventory is at best wasted work, and the
            // selection that follows the pick clears the index and rebuilds it anyway (6.2).
            if (picked == null) {
                _mustPickInventory.value = true
            } else {
                indexRebuild = parts.index?.let { index -> scope.launch { index.rebuild() } }
            }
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
                    // The landing decides: a register selects below, a login is judged by refreshInventories.
                    _mustPickInventory.value = false
                    if (landing is SignInLanding.AfterRegister) {
                        applySelection(session, landing.inventory, insert = true)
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

    /**
     * `GET /me`, republished. Never under the mutex, for the same reason [refreshInventories] is not: it is a
     * network call and nothing else needs to be serialised behind it.
     *
     * The app needs this because `email_verified_at` changes OUTSIDE the app: the link is opened in a browser,
     * possibly on another device, and nothing tells the phone. Every action that could have moved it -- a
     * resend, an email change, opening Settings -- asks again afterwards, which is the only way the banner
     * ever comes down.
     */
    suspend fun refreshUser(): ApiResult<UserDto> = client.call { account.me() }.onOk { fresh -> _user.value = fresh }

    /**
     * Never under the mutex (6.2). On 2xx it replaces [inventories], the cache entry and the active summary. Then,
     * signed in with nothing active and not exactly one inventory listed, it raises [mustPickInventory]: the login
     * half of the rule, since `SignInViewModel.finish` refreshes and then selects a single inventory itself. The
     * check reads the list the session holds, so a refresh that fails right after a login, with nothing listed yet,
     * raises it too. Signed out, `client.call` answers `Unauthorized` without a request (6.1), so nothing here is
     * touched.
     */
    suspend fun refreshInventories(): ApiResult<List<InventorySummary>> {
        val result =
            client.call { inventories.listInventories() }.onOk { list ->
                _inventories.value = list
                parts.listCache?.put(ListKeys.INVENTORIES, list)
                activeInventory.id?.let { id -> list.firstOrNull { it.id == id }?.let(activeInventory::set) }
            }
        if (_current.value != null && activeInventory.id == null && _inventories.value.size != 1) {
            _mustPickInventory.value = true
        }
        return result
    }

    /**
     * The id variant of 6.2: an id the session does not know is refetched once, before the mutex is taken, and an id
     * that is still not listed is [InventoryGone] — 6.8 takes over from there.
     */
    suspend fun selectInventory(id: String) {
        var summary = _inventories.value.firstOrNull { it.id == id }
        if (summary == null) {
            refreshInventories() // before the mutex is taken: no network call runs under it
            summary = _inventories.value.firstOrNull { it.id == id }
        }
        val found = summary ?: throw InventoryGone(id)
        sessionMutex.withLock {
            val stored = _current.value ?: return@withLock
            applySelection(stored, found, insert = false)
        }
    }

    /**
     * The summary variant of 6.2: Join (4.2) and the register response already carry the inventory, so there is no
     * fetch and the summary may be one the list does not have yet. Order: pipeline, Tape, the two caches, the store
     * and `active`, then the index and its rebuild.
     */
    suspend fun selectInventory(summary: InventorySummary) =
        sessionMutex.withLock {
            val stored = _current.value ?: return@withLock
            applySelection(stored, summary, insert = true)
        }

    /** Section 6.8, three phases; the mutex is held only in the second, so phase three may take it again. */
    suspend fun onInventoryGone(inventoryId: String) {
        val refreshed = refreshInventories()
        if (refreshed !is ApiResult.Ok) return // we cannot tell: the next 404 reports again
        if (refreshed.value.any { it.id == inventoryId }) return // transient inconsistency

        sessionMutex.withLock {
            // A sign-out or a switch got there first: nothing to do, and the lock is released on the way out.
            if (_current.value == null || activeInventory.id != inventoryId) return
            val gone = activeInventory.current.value
            parts.pipeline?.reset()
            parts.tape?.clear()
            parts.itemCache?.clear()
            parts.listCache?.clear()
            parts.index?.clear()
            indexRebuild = null
            activeInventory.set(null)
            _current.value?.copy(activeInventoryId = null)?.let {
                store.write(it)
                _current.value = it
            }
            _notice.value = SessionNotice.AccessLost(gone?.name.orEmpty())
        }
        val remaining = _inventories.value
        // Unlocked: selectInventory takes the mutex itself, and a re-entrant lock would hang here. Zero or several
        // left: Inventories takes over, unless a sign-out got in between.
        when {
            remaining.size == 1 -> selectInventory(remaining.single().id)
            _current.value != null -> _mustPickInventory.value = true
        }
    }

    /**
     * Idempotent (11.4). UserRequested logs out best effort first, off the mutex; Expired and AccountDeleted send
     * nothing (the token is already dead).
     */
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
     * Raise the one-line message the next screen shows once.
     *
     * Every other notice here is raised by something the session itself noticed -- a revoked token, an
     * inventory that went away, a restore that could not reach the server. This one exists for the other
     * case: a screen that has something to say and is about to navigate away from the only place it could
     * have said it. `InventoriesViewModel.importInventory` is its caller, and the alternative was a success
     * sentence nobody can read (measured on the emulator: the pop wins the race every time).
     */
    fun announce(notice: SessionNotice) {
        _notice.value = notice
    }

    /**
     * [summary] becomes the active inventory of [base], under the mutex. `active` is set before `current` is
     * published, so an observer that `current` wakes (TaldroApp's graph switch) never sees the new session without
     * it; the rebuild is launched last, once the token it needs is visible.
     */
    private suspend fun applySelection(
        base: StoredSession,
        summary: InventorySummary,
        insert: Boolean,
    ) {
        parts.pipeline?.reset()
        parts.tape?.clear()
        parts.itemCache?.clear()
        // Per account, not per inventory: a selection keeps the `inventories` entry (6.2 step 3).
        parts.listCache?.clear(except = ListKeys.INVENTORIES)
        if (insert) _inventories.value = _inventories.value.upsert(summary)
        val next = base.copy(activeInventoryId = summary.id)
        store.write(next)
        activeInventory.set(summary)
        _current.value = next
        _mustPickInventory.value = false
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
        // #377: a cached receipt review and its document (a card's last digits, a delivery address) never
        // outlive the session that read them.
        parts.receiptCache?.clear()
        parts.aiConsent?.clear()
        parts.scanner?.disarm()
        indexRebuild?.cancel()
        indexRebuild = null
        _current.value = null
        _user.value = null
        _inventories.value = emptyList()
        activeInventory.set(null)
        _mustPickInventory.value = false
        _notice.value = SessionNotice.SignedOut(reason)
    }

    /** 6.2 "Commands": one at a time, holding no lock, on the application scope. */
    private suspend fun handle(command: SessionCommand) {
        when (command) {
            is SessionCommand.SwitchInventory -> {
                try {
                    selectInventory(command.inventoryId)
                } catch (gone: InventoryGone) {
                    activeInventory.reportGone(gone.inventoryId)
                    return
                }
                indexRebuild?.join() // the resubmit takes the index path when the rebuild worked
                command.resubmit?.let { parts.pipeline?.submit(it) }
            }
        }
    }
}
