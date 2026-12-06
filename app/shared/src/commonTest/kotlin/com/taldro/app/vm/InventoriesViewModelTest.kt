package com.taldro.app.vm

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.SessionNotice
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.inventory
import com.taldro.app.fake.inventoryJson
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.previewJson
import com.taldro.app.fake.user
import com.taldro.app.plan.PlanCopy
import com.taldro.app.scan.LaunchInviteGate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InventoriesViewModelTest {
    private val base = "https://staging.api.taldro.com"

    private fun inventories(vararg rows: Pair<String, String>) =
        JsonArray(rows.map { (id, name) -> inventoryJson(id, name) })

    /**
     * Runs what is queued — the launched call goes to the fake and back inside the pump (task 3 step 3) — then
     * reads the ui state the case waits for, [done], and runs whatever is left: the `combine` collector and the
     * events.
     */
    private suspend fun TestScope.awaitUi(
        vm: InventoriesViewModel,
        done: (InventoriesUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.uiState.first(done)
        advanceUntilIdle()
    }

    /** A signed-in graph whose GET /inventories answers `rows`, plus the view model over it. */
    private suspend fun TestScope.viewModelOver(
        g: TestGraph,
        vararg rows: Pair<String, String>,
    ): InventoriesViewModel {
        g.server.respond("GET", "/inventories", 200, inventories(*rows))
        g.session.signIn(base, "tal_new", user("u1", "a@example.com"))
        val vm = InventoriesViewModel(g.session, g.graph.inventories, g.active, g.graph.imports, scope = g.scope)
        awaitUi(vm) { !it.loading } // the init refresh
        return vm
    }

    private fun events(
        g: TestGraph,
        vm: InventoriesViewModel,
    ): List<InventoriesEvent> {
        val seen = mutableListOf<InventoriesEvent>()
        g.scope.launch { vm.events.collect { seen += it } }
        return seen
    }

    @Test
    fun theListRendersEveryInventoryAndMarksTheActiveOne() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A", "inv-b" to "B")

            assertEquals(
                listOf("inv-a", "inv-b"),
                vm.uiState.value.inventories
                    .map { it.id },
            )
            assertNull(vm.uiState.value.activeId)

            g.session.selectInventory("inv-b")
            advanceUntilIdle()

            assertEquals("inv-b", vm.uiState.value.activeId)
            assertTrue(vm.uiState.value.canGoBack, "Back is enabled once an inventory is active (4.2)")
            g.close()
        }

    @Test
    fun anEmptyListShowsTheEmptyStateAndKeepsBackDisabled() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g)

            assertEquals(emptyList(), vm.uiState.value.inventories)
            assertTrue(vm.uiState.value.empty)
            assertTrue(!vm.uiState.value.canGoBack, "the app cannot run without one (4.2)")
            g.close()
        }

    @Test
    fun refreshSurfacesTheErrorCodeAndClearsItOnTheNextSuccess() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            // A GET is retried once on a transport failure, so both attempts have to fail.
            g.server.failNetwork("GET", "/inventories", times = 2)

            vm.refresh()
            awaitUi(vm) { !it.loading }

            assertEquals(
                "network",
                vm.uiState.value.error
                    ?.code,
            )
            assertEquals(
                listOf("inv-a"),
                vm.uiState.value.inventories
                    .map { it.id },
                "the stale list stays on screen (6.3)",
            )

            vm.refresh()
            awaitUi(vm) { !it.loading }

            assertNull(vm.uiState.value.error)
            g.close()
        }

    @Test
    fun createSelectsTheNewInventoryAndEmitsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            val seen = events(g, vm)
            g.server.respond("POST", "/inventories", 201, inventoryJson("inv-n", "Garage"))

            vm.toggleCreate()
            vm.setCreateName("Garage")
            vm.create()
            awaitUi(vm) { !it.busy }

            assertEquals(
                "inv-n",
                g.session.active.value
                    ?.id,
                "the created inventory becomes active (flow 03)",
            )
            assertEquals(
                listOf("inv-a", "inv-n"),
                vm.uiState.value.inventories
                    .map { it.id },
            )
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            assertEquals("", vm.uiState.value.createName)
            assertTrue(!vm.uiState.value.creating)
            g.close()
        }

    @Test
    fun joinPreviewsTheCodeAndSelectsTheInventoryTheServerReturned() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            val seen = events(g, vm)
            g.server.respond("GET", "/invites/ABC123", 200, previewJson("Shed", role = "editor"))
            // The accept response names an inventory the list does not have: the id is what identifies it (4.2).
            g.server.respond("POST", "/invites/ABC123/accept", 200, inventoryJson("inv-s", "Shed", role = "editor"))

            vm.toggleJoin()
            vm.setJoinCode("abc123")
            awaitUi(vm) { it.preview != null || it.error != null }

            assertEquals(
                "Shed",
                vm.uiState.value.preview
                    ?.inventoryName,
            )

            vm.join()
            awaitUi(vm) { !it.busy }

            assertEquals(
                "inv-s",
                g.session.active.value
                    ?.id,
            )
            assertEquals(
                listOf("inv-a", "inv-s"),
                g.session.inventories.value
                    .map { it.id },
            )
            assertEquals(
                listOf("inv-a", "inv-s"),
                g.lists
                    .peek<List<InventorySummary>>(ListKeys.INVENTORIES)
                    ?.value
                    ?.map { it.id },
                "the accept response went into the entry, and the selection kept it (6.2 step 3)",
            )
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            assertEquals(
                listOf("GET /inventories", "GET /invites/ABC123", "POST /invites/ABC123/accept"),
                g.server.requests.map { "${it.method} ${it.path}" },
                "no GET /inventories after the accept: the summary variant needs no fetch (6.2)",
            )
            g.close()
        }

    /** An invite link opened while signed in: Join is open with the code in it and its preview shown. */
    @Test
    fun anInviteLinkOpensJoinWithTheCodeFilledIn() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.server.respond("GET", "/invites/ABC123", 200, previewJson("Shed", role = "editor"))
            g.session.signIn(base, "tal_new", user("u1", "a@example.com"))
            val invites = LaunchInviteGate()
            invites.offer("ABC123")
            val vm =
                InventoriesViewModel(
                    g.session,
                    g.graph.inventories,
                    g.active,
                    g.graph.imports,
                    scope = g.scope,
                    invites = invites,
                )
            awaitUi(vm) { it.preview != null || it.error != null }

            assertTrue(vm.uiState.value.joining)
            assertEquals("ABC123", vm.uiState.value.joinCode)
            assertEquals(
                "Shed",
                vm.uiState.value.preview
                    ?.inventoryName,
            )
            assertNull(invites.pending.value)
            assertTrue(
                g.server.requests.none { it.method == "POST" },
                "nothing is accepted until the person presses Join",
            )
            g.close()
        }

    @Test
    fun anExpiredCodeRendersInlineAndJoinDoesNothing() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            g.server.fail("GET", "/invites/GONE", 410, "invite_expired")

            vm.toggleJoin()
            vm.setJoinCode("gone")
            awaitUi(vm) { it.preview != null || it.error != null }

            assertNull(vm.uiState.value.preview)
            assertEquals(
                "invite_expired",
                vm.uiState.value.error
                    ?.code,
            )
            // The web's words, not the server's (one table), and the preview went with the bearer: signed in, the
            // API refuses a removed member's preview with this same 410 (M3 follow-up).
            // Mutation: `previewInvite` back to `auth = false` -> the bearer assertion fails.
            assertEquals(InviteCopy.EXPIRED, vm.uiState.value.errorMessage)
            assertNotNull(
                g.server.requests
                    .single { it.path == "/invites/GONE" }
                    .bearer,
            )

            g.server.fail("POST", "/invites/GONE/accept", 410, "invite_expired")
            vm.join()
            awaitUi(vm) { !it.busy }

            assertNull(g.session.active.value)
            assertEquals(
                "invite_expired",
                vm.uiState.value.error
                    ?.code,
            )
            g.close()
        }

    @Test
    fun selectSwitchesTheActiveInventoryAndEmitsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A", "inv-b" to "B")
            val seen = events(g, vm)

            vm.select("inv-b")
            advanceUntilIdle()

            assertEquals(
                "inv-b",
                g.session.active.value
                    ?.id,
            )
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            g.close()
        }

    @Test
    fun selectingARowThatVanishedRendersBothTheErrorAndItsCode() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            // The list the screen was drawn from is gone from the server: the refresh inside selectInventory
            // still does not list inv-b, so it raises InventoryGone.
            val vm = viewModelOver(g, "inv-a" to "A")
            val seen = events(g, vm)

            vm.select("inv-b")
            awaitUi(vm) { !it.busy && it.errorMessage != null }

            assertEquals("That inventory is no longer available", vm.uiState.value.errorMessage)
            assertEquals(
                "not_found",
                vm.uiState.value.error
                    ?.code,
                "the error node always has a code sibling to assert on (9.3)",
            )
            assertNull(g.session.active.value, "nothing was selected")
            assertEquals(emptyList(), seen, "no Selected event, so the screen stays open")
            g.close()
        }

    @Test
    fun theReasonLineRendersAccessLostUntilItIsDismissed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-b" to "B")
            g.session.selectInventory(inventory("inv-a", "A")) // the summary variant: no fetch (6.2)
            advanceUntilIdle()

            g.active.reportGone("inv-a")
            // 6.8 refetches before it wipes, so the end state is awaited, not pumped for.
            g.session.active.first { it?.id == "inv-b" }
            advanceUntilIdle()

            assertEquals(SessionNotice.AccessLost("A"), g.session.notice.value)
            assertEquals("You no longer have access to A", vm.uiState.value.reason)

            vm.dismissReason()
            advanceUntilIdle()

            assertNull(vm.uiState.value.reason)
            assertNull(g.session.notice.value)
            assertEquals(
                "inv-b",
                g.session.active.value
                    ?.id,
                "the one remaining inventory is picked (6.8)",
            )
            g.close()
        }

    /**
     * Joining as someone who can edit, with every seat of the inventory's plan taken: the joiner is not the plan's
     * holder, so no numbers -- what they can ask for instead.
     * Mutation: `withError(result.error)` without `PlanContext.JOIN` in `join` -> the line reads `SEATS_REFUSED`.
     */
    @Test
    fun joiningWithEverySeatTakenSaysWhatToAskFor() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            g.server.fail(
                "POST",
                "/invites/FULL/accept",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 8L, "used" to 8L),
            )

            vm.toggleJoin()
            vm.setJoinCode("full")
            awaitUi(vm) { it.preview != null || it.error != null }
            vm.join()
            awaitUi(vm) { !it.busy && it.error?.code == "forbidden" }

            assertEquals(PlanCopy.SEATS_JOIN_REFUSED, vm.uiState.value.errorMessage)
            g.close()
        }
}
