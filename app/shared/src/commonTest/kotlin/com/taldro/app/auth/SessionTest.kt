package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.Role
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.FakeTokenStore
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.tape.JobRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Instant

// detekt's LargeClass threshold is 600 lines and it excludes no test source set in 1.23.x. Session is one unit
// with one set of recorders and helpers, and its cases belong beside each other; splitting the class to satisfy a
// production-code size rule would duplicate that fixture, not simplify anything (task 4).
@Suppress("LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
class SessionTest {
    private val base = "https://staging.api.taldro.com"
    private val t = "2026-09-11T00:00:00Z"
    private val stored = StoredSession(base, "tal_stored", "u1", activeInventoryId = "inv-b")

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun userJson(id: String = "u1") =
        json("""{"id":"$id","email":"a@example.com","display_name":"A","created_at":"$t"}""")

    private fun inventoriesJson(vararg inv: Pair<String, String>) =
        json(
            inv.joinToString(prefix = "[", postfix = "]") { (id, name) ->
                """{"id":"$id","name":"$name","role":"editor","item_count":0,"created_at":"$t","updated_at":"$t"}"""
            },
        )

    private fun summary(
        id: String,
        name: String,
    ) = InventorySummary(
        id = id,
        name = name,
        role = Role.EDITOR,
        itemCount = 0,
        createdAt = Instant.parse(t),
        updatedAt = Instant.parse(t),
    )

    private val user =
        UserDto(
            id = "u1",
            email = "a@example.com",
            displayName = "A",
            createdAt = Instant.parse(t),
            // Always sent, `null` while the address is unconfirmed.
            emailVerifiedAt = null,
        )

    /** The recorded order of every part call and store call, for the wiping-order assertions. */
    private class Recorder {
        val calls = mutableListOf<String>()
    }

    private class RecPipeline(
        val r: Recorder,
    ) : PipelinePart {
        override suspend fun reset() {
            r.calls += "pipeline.reset"
        }

        override fun submit(tag: ScannedTag) {
            r.calls += "pipeline.submit"
        }
    }

    private class RecClearable(
        val name: String,
        val r: Recorder,
    ) : ClearablePart {
        override suspend fun clear() {
            r.calls += "$name.clear"
        }
    }

    private class RecIndex(
        val r: Recorder,
    ) : IndexPart {
        override suspend fun clear() {
            r.calls += "index.clear"
        }

        override suspend fun rebuild() {
            r.calls += "index.rebuild"
        }
    }

    private class RecLists(
        val r: Recorder,
    ) : ListCachePart {
        override fun clear(except: String?) {
            r.calls += if (except == null) "listCache.clear" else "listCache.clear except $except"
        }

        override fun <T> put(
            key: String,
            value: T,
            ttl: Duration,
        ) {
            r.calls += "listCache.put"
        }
    }

    private class RecImages(
        val r: Recorder,
    ) : ImageCachePart {
        override fun clearAll() {
            r.calls += "images.clearAll"
        }
    }

    private class RecScanner(
        val r: Recorder,
    ) : ScannerPart {
        override suspend fun disarm() {
            r.calls += "scanner.disarm"
        }
    }

    private class RecStore(
        val inner: FakeTokenStore,
        val r: Recorder,
    ) : TokenStore {
        override suspend fun read() = inner.read()

        override suspend fun write(session: StoredSession) {
            r.calls += "store.write"
            inner.write(session)
        }

        override suspend fun clear() {
            r.calls += "store.clear"
            inner.clear()
        }
    }

    /** A keystore that fails one write, the way a platform store fails: with a Throwable, not an ApiResult. */
    private class ThrowingStore(
        val inner: TokenStore,
    ) : TokenStore {
        var failNextWrite = false

        override suspend fun read() = inner.read()

        override suspend fun write(session: StoredSession) {
            if (failNextWrite) {
                failNextWrite = false
                error("the keystore is unavailable")
            }
            inner.write(session)
        }

        override suspend fun clear() = inner.clear()
    }

    private fun recordingParts(r: Recorder) =
        SessionParts(
            pipeline = RecPipeline(r),
            tape = RecClearable("tape", r),
            itemCache = RecClearable("itemCache", r),
            listCache = RecLists(r),
            index = RecIndex(r),
            images = RecImages(r),
            scanner = RecScanner(r),
        )

    /**
     * A scope that stands in for AppGraph's application scope, on the test scheduler but outside `runTest`'s
     * background work: `advanceUntilIdle` runs what it launches, which `backgroundScope`'s tasks it does not.
     * The cases that drive `Session.init`'s two collectors need that, and cancel it themselves.
     */
    private fun TestScope.appScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** A Session over a client with the 401 hook wired the way AppGraph wires it. */
    @Suppress("LongParameterList") // One defaulted seam per Session constructor argument a case may need to reach.
    private fun TestScope.sessionOver(
        server: FakeTaldroServer,
        store: TokenStore,
        parts: SessionParts = SessionParts(),
        commands: Channel<SessionCommand> = Channel(Channel.UNLIMITED),
        activeInventory: ActiveInventory = ActiveInventory(),
        scope: CoroutineScope = backgroundScope,
    ): Session {
        var token: () -> String? = { null }
        val client = TaldroClient(BaseUrl(base).value, token = { token() }, engine = server.engine, debug = true)
        val session =
            Session(
                store = store,
                client = client,
                activeInventory = activeInventory,
                parts = parts,
                commands = commands,
                scope = scope,
            )
        token = { session.current.value?.token }
        client.onUnauthorized = { backgroundScope.launch { session.signOut(SignOutReason.Expired) } }
        return session
    }

    @Test
    fun restoreWithNothingStoredIsNoSession() =
        runTest {
            val server = FakeTaldroServer()
            val session = sessionOver(server, FakeTokenStore())
            assertEquals(RestoreResult.NoSession, session.restore())
            assertNull(session.current.value)
            assertEquals(emptyList(), server.calls())
        }

    @Test
    fun restoreValidatesTheTokenAndPicksTheRememberedInventory() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Restored(stored, activeSelected = true), result)
            assertEquals(listOf("GET /me", "GET /inventories"), server.calls())
            assertTrue(server.requests.all { it.bearer == "tal_stored" }, "every call carries the stored token")
            assertEquals("u1", session.user.value?.id)
            assertEquals("inv-b", session.active.value?.id)
            assertEquals(listOf("inv-a", "inv-b"), session.inventories.value.map { it.id })
            assertEquals(stored, store.stored)
            assertNull(session.notice.value)
        }

    @Test
    fun restoreFallsBackToTheOnlyInventoryAndPersistsIt() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val store = FakeTokenStore(stored.copy(activeInventoryId = "gone"))
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(
                RestoreResult.Restored(stored.copy(activeInventoryId = "inv-a"), activeSelected = true),
                result,
            )
            assertEquals("inv-a", session.active.value?.id)
            assertEquals("inv-a", store.stored?.activeInventoryId)
        }

    @Test
    fun restoreWithSeveralInventoriesAndNoUsableMemorySelectsNothing() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Restored(stored.copy(activeInventoryId = null), activeSelected = false), result)
            assertNull(session.active.value)
            assertNull(store.stored?.activeInventoryId)
        }

    @Test
    fun restoreOn401WipesTheSessionOnce() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("GET", "/me", 401, "unauthorized")
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()
            advanceUntilIdle() // the client's 401 hook launched signOut(Expired); it must find nothing to do

            assertEquals(RestoreResult.NoSession, result)
            assertNull(session.current.value)
            assertNull(store.stored)
            assertEquals(listOf<StoredSession?>(null), store.writes)
            assertEquals(SessionNotice.SignedOut(SignOutReason.Expired), session.notice.value)
            assertEquals(listOf("GET /me"), server.calls())
        }

    @Test
    fun restoreOfflineKeepsTheSession() =
        runTest {
            val server = FakeTaldroServer()
            // Twice: TaldroClient retries a GET once after a transport failure, so one fault is absorbed.
            server.failNetwork("GET", "/me", times = 2)
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Offline(stored), result)
            assertEquals(stored, session.current.value)
            assertEquals(SessionNotice.Offline, session.notice.value)
            assertEquals(emptyList(), store.writes)
            assertEquals(listOf("GET /me", "GET /me"), server.calls())
        }

    @Test
    fun signInStoresTheSessionAndSelectInventoryPersistsTheChoiceWithoutANetworkCall() =
        runTest {
            val server = FakeTaldroServer()
            val store = FakeTokenStore()
            val session = sessionOver(server, store)

            session.signIn(base, "tal_new", user)
            assertEquals(StoredSession(base, "tal_new", "u1", null), session.current.value)
            assertEquals(user, session.user.value)
            assertEquals(StoredSession(base, "tal_new", "u1", null), store.stored)

            session.selectInventory(summary("inv-j", "Joined"))
            assertEquals("inv-j", session.active.value?.id)
            assertEquals(listOf("inv-j"), session.inventories.value.map { it.id })
            assertEquals("inv-j", store.stored?.activeInventoryId)

            session.selectInventory(summary("inv-j", "Joined, renamed"))
            assertEquals(listOf("Joined, renamed"), session.inventories.value.map { it.name })
            assertEquals(emptyList(), server.calls())
        }

    /**
     * Register (4.2): the response's inventory is selected in the same locked step, so when `current` flips
     * TaldroApp's graph switch the session already has its active inventory.
     */
    @Test
    fun signInAfterRegisterSelectsItsInventoryBeforeTheSessionIsPublished() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            val activeWhenPublished = mutableListOf<String?>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                session.current.collect { if (it != null) activeWhenPublished += session.active.value?.id }
            }

            session.signIn(base, "tal_new", user, SignInLanding.AfterRegister(summary("inv-j", "Joined")))
            session.indexRebuild!!.join()

            assertEquals(listOf<String?>("inv-j"), activeWhenPublished)
            assertEquals(listOf<StoredSession?>(StoredSession(base, "tal_new", "u1", "inv-j")), store.writes)
            assertEquals(listOf("inv-j"), session.inventories.value.map { it.id })
            assertEquals(
                listOf(
                    "pipeline.reset",
                    "tape.clear",
                    "itemCache.clear",
                    "listCache.clear except inventories",
                    "store.write",
                    "index.clear",
                    "index.rebuild",
                ),
                r.calls,
            )
            assertEquals(emptyList(), server.calls())
        }

    @Test
    fun signInAfterLoginSelectsTheOnlyListedInventory() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val store = FakeTokenStore()
            val session = sessionOver(server, store)

            session.signIn(base, "tal_new", user, SignInLanding.AfterLogin)

            assertEquals("inv-a", session.active.value?.id)
            assertEquals(StoredSession(base, "tal_new", "u1", "inv-a"), store.stored)
            assertEquals(listOf("GET /inventories"), server.calls())
            assertTrue(server.requests.all { it.bearer == "tal_new" }, "the listing carries the new token")
        }

    @Test
    fun signInAfterLoginWithSeveralInventoriesSelectsNone() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val store = FakeTokenStore()
            val session = sessionOver(server, store)

            session.signIn(base, "tal_new", user, SignInLanding.AfterLogin)

            assertNull(session.active.value)
            assertEquals(listOf("inv-a", "inv-c"), session.inventories.value.map { it.id })
            assertEquals(StoredSession(base, "tal_new", "u1", null), store.stored)
        }

    @Test
    fun refreshInventoriesReplacesTheList() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            session.refreshInventories()

            assertEquals(listOf("inv-a"), session.inventories.value.map { it.id })
            assertEquals(listOf("GET /inventories"), server.calls())
        }

    @Test
    fun userSignOutLogsOutBestEffortThenWipesInTheOrderOf114() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("POST", "/auth/logout", 204, null)
            val r = Recorder()
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            // Let the rebuild selectInventory launched finish: it would otherwise run while logout is in flight.
            session.indexRebuild!!.join()
            r.calls.clear()

            session.signOut(SignOutReason.UserRequested)

            assertEquals(listOf("POST /auth/logout"), server.calls())
            assertEquals(
                listOf(
                    "pipeline.reset",
                    "store.clear",
                    "itemCache.clear",
                    "listCache.clear",
                    "index.clear",
                    "tape.clear",
                    "images.clearAll",
                    "scanner.disarm",
                ),
                r.calls,
            )
            assertNull(session.current.value)
            assertNull(session.user.value)
            assertNull(session.active.value)
            assertEquals(emptyList(), session.inventories.value)
            assertNull(session.indexRebuild)
            assertEquals(SessionNotice.SignedOut(SignOutReason.UserRequested), session.notice.value)
        }

    @Test
    fun aFailedLogoutStillWipes() =
        runTest {
            val server = FakeTaldroServer()
            server.failNetwork("POST", "/auth/logout")
            val store = FakeTokenStore()
            val session = sessionOver(server, store)
            session.signIn(base, "tal_new", user)

            session.signOut(SignOutReason.UserRequested)

            assertNull(session.current.value)
            assertNull(store.stored)
        }

    @Test
    fun expiredSignOutSendsNoLogoutAndIsIdempotent() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.signOut(SignOutReason.Expired)
            session.signOut(SignOutReason.Expired)

            assertEquals(emptyList(), server.calls())
            assertEquals(1, r.calls.count { it == "store.clear" })
            assertEquals(1, r.calls.count { it == "pipeline.reset" })
            assertEquals(listOf<StoredSession?>(StoredSession(base, "tal_new", "u1", null), null), store.writes)
        }

    @Test
    fun nullPartsAreSkipped() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), SessionParts())
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            r.calls.clear()

            session.signOut(SignOutReason.Expired)

            assertEquals(listOf("store.clear"), r.calls)
            assertNull(session.indexRebuild)
        }

    @Test
    fun selectInventoryClearsTheIndexAndLaunchesTheRebuild() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(), r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()

            assertEquals(
                listOf(
                    "pipeline.reset",
                    "tape.clear",
                    "itemCache.clear",
                    "listCache.clear except inventories",
                    "store.write",
                    "index.clear",
                    "index.rebuild",
                ),
                r.calls,
            )
        }

    @Test
    fun clearNoticeForgetsIt() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("GET", "/me", 401, "unauthorized")
            val session = sessionOver(server, FakeTokenStore(stored))
            session.restore()
            advanceUntilIdle()
            assertIs<SessionNotice.SignedOut>(session.notice.value)
            session.clearNotice()
            assertNull(session.notice.value)
        }

    @Test
    fun a401FromAnyCallSignsOutThroughTheGraphHook() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.session.signIn(base, "tal_new", user)
            g.server.fail("GET", "/me", 401, "unauthorized")

            g.account.me()
            advanceUntilIdle()

            assertNull(g.session.current.value)
            assertNull(g.tokenStore.stored)
            assertEquals(SessionNotice.SignedOut(SignOutReason.Expired), g.session.notice.value)
            g.close()
        }

    @Test
    fun bootAppliesTheLaunchExtraAndWipesAMismatchedSession() =
        runTest {
            val g =
                TestGraph(
                    tokenStore = FakeTokenStore(stored),
                    scheduler = testScheduler,
                    launchBaseUrl = "http://10.0.2.2:8090",
                )
            assertEquals(RestoreResult.NoSession, g.graph.boot())
            assertEquals("http://10.0.2.2:8090", g.graph.baseUrl.value.value)
            assertNull(g.tokenStore.stored)
            assertEquals(emptyList(), g.server.calls())
            g.close()
        }

    @Test
    fun bootAppliesTheStoredBaseUrlWhenThereIsNoExtra() =
        runTest {
            val g = TestGraph(tokenStore = FakeTokenStore(stored), scheduler = testScheduler)
            g.server.respond("GET", "/me", 200, userJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val first = g.graph.boot()
            val second = g.graph.boot()
            assertEquals(RestoreResult.Restored(stored, activeSelected = true), first)
            assertEquals(first, second)
            assertEquals(base, g.graph.baseUrl.value.value)
            assertEquals(listOf("GET /me", "GET /inventories"), g.server.calls())
            g.close()
        }

    /** Sign-in stores the normalised origin; the extra is typed by hand, with a trailing slash or capitals. */
    @Test
    fun bootKeepsTheSessionWhenTheExtraSpellsTheStoredOriginDifferently() =
        runTest {
            for (extra in listOf("$base/", "https://Staging.API.taldro.com", " https://staging.api.taldro.com// ")) {
                val g = TestGraph(tokenStore = FakeTokenStore(stored), scheduler = testScheduler, launchBaseUrl = extra)
                g.server.respond("GET", "/me", 200, userJson())
                g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))

                assertEquals(RestoreResult.Restored(stored, activeSelected = true), g.graph.boot(), extra)
                assertEquals(base, g.graph.baseUrl.value.value, extra)
                assertEquals(emptyList(), g.tokenStore.writes, "$extra: nothing wiped, nothing rewritten")
                g.close()
            }
        }

    /**
     * `seed.sh` appends `/api/v1` to the origin itself, so an extra that carries it is an easy mistake. It is ignored:
     * the stored origin applies as if there were no extra, and nothing is wiped.
     */
    @Test
    fun bootIgnoresAnUnusableExtraAndRestoresFromTheStoredOrigin() =
        runTest {
            val g =
                TestGraph(
                    tokenStore = FakeTokenStore(stored),
                    scheduler = testScheduler,
                    launchBaseUrl = "$base/api/v1",
                )
            g.server.respond("GET", "/me", 200, userJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))

            assertEquals(RestoreResult.Restored(stored, activeSelected = true), g.graph.boot())
            assertEquals(base, g.graph.baseUrl.value.value)
            assertEquals(emptyList(), g.tokenStore.writes)
            assertTrue(g.server.requests.all { it.bearer == stored.token })
            g.close()
        }

    @Test
    fun bootLeavesTheBaseUrlAloneForAnUnusableExtraAndNoSession() =
        runTest {
            val g = TestGraph(scheduler = testScheduler, launchBaseUrl = "staging.api.taldro.com")

            assertEquals(RestoreResult.NoSession, g.graph.boot())
            assertEquals(BaseUrl.DEFAULT, g.graph.baseUrl.value.value)
            assertEquals(emptyList(), g.tokenStore.writes)
            assertEquals(emptyList(), g.server.calls())
            g.close()
        }

    @Test
    fun selectInventoryByIdRefreshesForAnUnknownIdAndThenSelects() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(), r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.selectInventory("inv-a")
            session.indexRebuild!!.join()

            assertEquals("inv-a", session.active.value?.id)
            assertEquals(listOf("GET /inventories"), server.calls(), "refreshInventories runs before the mutex")
            assertEquals(
                listOf(
                    "listCache.put",
                    "pipeline.reset",
                    "tape.clear",
                    "itemCache.clear",
                    "listCache.clear except inventories",
                    "store.write",
                    "index.clear",
                    "index.rebuild",
                ),
                r.calls,
            )
        }

    @Test
    fun selectInventoryByIdThrowsInventoryGoneWhenTheRefreshStillDoesNotListIt() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            val thrown = assertFailsWith<InventoryGone> { session.selectInventory("inv-x") }

            assertEquals("inv-x", thrown.inventoryId)
            assertNull(session.active.value)
        }

    @Test
    fun onInventoryGoneDoesNothingWhileTheInventoryIsStillListed() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            session.onInventoryGone("inv-a")

            assertEquals("inv-a", session.active.value?.id)
            assertNull(session.notice.value)
            assertEquals(listOf("listCache.put"), r.calls, "phase one refetched and stopped there (6.8)")
        }

    @Test
    fun onInventoryGoneWithSeveralLeftWipesTheActiveOneAndAsksForAPick() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B", "inv-c" to "C"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            session.onInventoryGone("inv-a")

            assertNull(session.active.value)
            assertEquals(SessionNotice.AccessLost("A"), session.notice.value)
            assertNull(store.stored?.activeInventoryId)
            assertNull(session.indexRebuild, "nothing is rebuilt without an active inventory")
            assertEquals(
                listOf(
                    "listCache.put",
                    "pipeline.reset",
                    "tape.clear",
                    "itemCache.clear",
                    "listCache.clear",
                    "index.clear",
                    "store.write",
                ),
                r.calls,
            )
            assertTrue(session.mustPickInventory.value, "the Main graph opens Inventories (6.8 phase three)")
        }

    @Test
    fun onInventoryGoneWithOneLeftSelectsItWithoutASelfDeadlock() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            // A re-entrant lock would hang here and fail the runTest timeout: phase two releases before phase three.
            session.onInventoryGone("inv-a")
            session.indexRebuild!!.join()

            assertEquals("inv-b", session.active.value?.id)
            assertEquals("inv-b", store.stored?.activeInventoryId)
            assertEquals(SessionNotice.AccessLost("A"), session.notice.value, "the notice shows on Scan")
            assertEquals(1, r.calls.count { it == "index.rebuild" })
        }

    @Test
    fun aGoneValueReportedByARepositoryRunsTheRuleOnTheSessionScope() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            g.session.signIn(base, "tal_new", user)
            g.session.selectInventory(summary("inv-a", "A"))
            advanceUntilIdle()

            g.active.reportGone("inv-a")
            g.session.active.first { it?.id == "inv-b" }

            assertEquals(
                "inv-b",
                g.session.active.value
                    ?.id,
            )
            assertEquals(SessionNotice.AccessLost("A"), g.session.notice.value)
            g.close()
        }

    @Test
    fun theSwitchInventoryCommandSelectsAndSkipsTheResubmitWithANullPipelinePart() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            val commands = Channel<SessionCommand>(Channel.UNLIMITED)
            val session = sessionOver(server, FakeTokenStore(), SessionParts(), commands)
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))

            val tag = ScannedTag("e2e-item-a", ScanSource.NFC, Instant.parse(t))
            commands.send(SessionCommand.SwitchInventory("inv-b", resubmit = tag))
            session.active.first { it?.id == "inv-b" }

            assertEquals("inv-b", session.active.value?.id)
            assertEquals(listOf("GET /inventories"), server.calls())
            assertNull(session.indexRebuild, "no index part, so nothing to join before the resubmit")
        }

    @Test
    fun aRestoreThatSelectsNothingRaisesMustPickInventoryUntilASelection() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val session = sessionOver(server, FakeTokenStore(stored))

            session.restore()

            assertTrue(session.mustPickInventory.value, "held as state: the Main graph subscribes after restore()")
            session.selectInventory("inv-c")
            assertFalse(session.mustPickInventory.value, "a selection clears it")
        }

    @Test
    fun aRestoreWhoseListFailsStillRaisesMustPickInventory() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            // Twice: TaldroClient retries a GET once after a transport failure.
            server.failNetwork("GET", "/inventories", times = 2)
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            assertEquals(RestoreResult.Restored(stored, activeSelected = false), session.restore())
            assertTrue(session.mustPickInventory.value, "Inventories refetches on entry")
            assertEquals(emptyList(), store.writes, "the remembered id survives for the next launch")
        }

    @Test
    fun theRefreshAfterALoginRaisesMustPickInventoryUnlessExactlyOneIsListed() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            session.refreshInventories()
            assertFalse(session.mustPickInventory.value, "one listed: SignInViewModel.finish selects it (task 3)")

            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            session.refreshInventories()
            assertTrue(session.mustPickInventory.value, "two listed and none active: the user chooses")

            session.signOut(SignOutReason.Expired)
            assertFalse(session.mustPickInventory.value, "sign-out clears it")
        }

    @Test
    fun aRestoreThatSelectsNothingRebuildsNoIndex() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(stored), r), recordingParts(r))

            session.restore()
            advanceUntilIdle()

            assertNull(session.active.value)
            assertNull(session.indexRebuild, "nothing is rebuilt without an active inventory")
            assertEquals(emptyList(), r.calls.filter { it.startsWith("index.") })
            assertTrue(session.mustPickInventory.value)
        }

    @Test
    fun aRestoreThatPicksAnInventoryRebuildsTheIndexOnce() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(stored), r), recordingParts(r))

            session.restore()
            session.indexRebuild!!.join()

            assertEquals("inv-b", session.active.value?.id)
            assertEquals(listOf("index.rebuild"), r.calls.filter { it.startsWith("index.") })
        }

    @Test
    fun theCommandLoopSurvivesAHandlerThatThrows() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            val store = ThrowingStore(FakeTokenStore())
            val commands = Channel<SessionCommand>(Channel.UNLIMITED)
            val scope = appScope()
            val session = sessionOver(server, store, SessionParts(), commands, scope = scope)
            session.signIn(base, "tal_new", user)
            advanceUntilIdle()

            store.failNextWrite = true
            commands.send(SessionCommand.SwitchInventory("inv-a", resubmit = null))
            advanceUntilIdle()
            assertNull(session.active.value, "the store threw half-way through the selection")

            commands.send(SessionCommand.SwitchInventory("inv-b", resubmit = null))
            advanceUntilIdle()

            assertEquals("inv-b", session.active.value?.id, "the loop kept receiving: a throw does not end it")
            scope.cancel()
        }

    @Test
    fun theInventoryGoneCollectorSurvivesARuleThatThrows() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val store = ThrowingStore(FakeTokenStore())
            val active = ActiveInventory()
            val scope = appScope()
            val session = sessionOver(server, store, activeInventory = active, scope = scope)
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            advanceUntilIdle() // `gone` has no replay: the collector must be subscribed before the report

            store.failNextWrite = true
            active.reportGone("inv-a")
            advanceUntilIdle()
            assertEquals(
                "inv-a",
                session.current.value?.activeInventoryId,
                "phase two threw at the store, so the wipe never reached the session",
            )

            session.selectInventory(summary("inv-a", "A")) // back to where the rule found it
            active.reportGone("inv-a")
            advanceUntilIdle()

            assertEquals("inv-b", session.active.value?.id, "the collector kept collecting: a throw does not end it")
            scope.cancel()
        }

    @Test
    fun sign_out_resets_a_real_pipeline_before_the_tape_and_the_caches_go() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, seeded.inventory.id)
            g.scanContext(ScanContext(ScanHost.Scan, null, false, null, null))
            g.tape.begin("e2e-item-a", JobRef.Restore(seeded.itemA.id), "e2e item A", null)
            advanceUntilIdle()
            assertEquals(1, g.tape.rows.value.size)

            g.session.signOut(SignOutReason.UserRequested)
            advanceUntilIdle()
            assertEquals(ScanState.Idle, g.pipeline.state.value)
            assertTrue(
                g.tape.rows.value
                    .isEmpty(),
                "there is no Retry after sign-out because there is no row",
            )
            assertNull(g.session.current.value)

            g.session.signOut(SignOutReason.UserRequested)
            advanceUntilIdle()
            assertNull(g.session.current.value, "signOut stays idempotent with a real pipeline part")
        }
}
