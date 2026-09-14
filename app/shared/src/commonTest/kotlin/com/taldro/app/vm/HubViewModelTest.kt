package com.taldro.app.vm

import com.taldro.app.auth.Role
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.inviteBody
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Redesign spec 3.5. The counts are three real listings, because the API has no counts endpoint; the role gating
 * is the part a proposal got backwards and two critics caught, so it is pinned from both sides here.
 */
class HubViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private fun hub(g: TestGraph) =
        HubViewModel(
            session = g.session,
            inventories = g.graph.inventories,
            trash = g.trash,
            active = g.active,
            scope = g.scope,
        )

    private suspend fun TestScope.settle(vm: HubViewModel): HubUiState {
        advanceUntilIdle()
        val state = vm.state.first { !it.loading }
        advanceUntilIdle()
        return state
    }

    /** Requests as (method, path after `/inventories/{inv}`), in order. */
    private fun TestGraph.calls(inv: String): List<Pair<String, String>> =
        server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

    @Test
    fun an_owner_gets_every_count_and_a_summary_that_names_the_role_in_words() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            val mate = g.server.addUser("mate@example.com")
            g.server.addMember(seeded.inventory.id, mate, "editor")
            // The in-memory model routes no `GET …/invites`; this is the answer the API gives an owner.
            g.server.respond(
                "GET",
                "/inventories/${seeded.inventory.id}/invites",
                200,
                bodies(inviteBody("i-1", "ABCDEFGHJK", maxUses = 5, uses = 2)),
            )
            g.signedIn(owner, seeded.inventory.id)
            val vm = hub(g)

            val state = settle(vm)

            assertEquals("Home", state.inventoryName)
            assertEquals(Role.OWNER, state.role)
            assertTrue(state.isOwner)
            assertEquals(1, state.trashCount, "seedInventory trashes exactly one item")
            assertEquals(2, state.memberCount)
            assertEquals(1, state.inviteCount)
            assertEquals(1, state.inventoryCount)
            assertEquals(6L, state.itemCount, "the live fixtures; the trashed one is not one of your things")
            assertNull(state.error)
        }

    /**
     * The gating, from the side that matters most: **People** is a viewer operation and the hub must ask for it,
     * while **Invite codes** is owner-only and the hub must not.
     *
     * MUTATION that fails this test: drop the `if (owner)` guard around the invites call in
     * `HubViewModel.refresh` — `GET /invites` appears in `calls()` and the API answers 403, which lands an error
     * banner on a screen whose only job is to open other screens. The mirror mutation — moving `members()` inside
     * that same guard — fails the `memberCount` assertion, which is the way round the proposal had it.
     */
    @Test
    fun a_viewer_is_counted_the_members_and_asks_for_no_invites() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            val guest = g.server.addUser("guest@example.com")
            g.server.addMember(seeded.inventory.id, guest, "viewer")
            g.server.respond("GET", "/inventories/${seeded.inventory.id}/invites", 200, bodies(inviteBody("i-1", "C")))
            g.signedIn(guest, seeded.inventory.id)
            g.server.clearRequests()
            val vm = hub(g)

            val state = settle(vm)

            assertFalse(state.isOwner)
            assertEquals(Role.VIEWER, state.role)
            assertEquals(2, state.memberCount, "list_members takes Member<Viewer>: People is for every role")
            assertNull(state.inviteCount, "no count, because no request was made")
            val paths = g.calls(seeded.inventory.id).map { it.second }
            assertTrue(paths.contains("/members"), "the members listing is the one the tile promised")
            assertFalse(paths.contains("/invites"), "an owner-only listing is never asked for by anyone else")
        }

    /**
     * The recount that `14-trash` walks: open the hub over a full trash, empty it, come back, and the tile must
     * read "Trash (0)". `refreshOnResume` is what the screen calls on every RESUMED, and the flag that skips the
     * one racing `init` belongs to this view model — the screen's own `LaunchedEffect` is cancelled and restarted
     * every time the hub is covered, so a local there reset on the way back and swallowed the recount.
     *
     * MUTATION that fails this test: make `refreshOnResume()` an unconditional `refresh()`. The first resume then
     * lists a second time while `init`'s listing is still in flight and the first assertion sees 2 trash calls.
     * The mirror mutation — `refreshOnResume() {}`, which is what the composition-local flag amounted to on a
     * return — leaves the count at 1 and fails the second: the hub keeps the number it had when it was covered.
     */
    @Test
    fun the_resume_that_races_init_is_skipped_and_every_later_return_recounts() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, seeded.inventory.id)
            g.server.respond("GET", "/inventories/${seeded.inventory.id}/invites", 200, bodies())
            g.server.clearRequests()
            val vm = hub(g)
            settle(vm)

            fun trashCalls() = g.calls(seeded.inventory.id).count { it == "GET" to "/trash" }
            assertEquals(1, trashCalls(), "init listed once")

            // The RESUMED that composes the screen for the first time: init's listing already covers it.
            vm.refreshOnResume()
            settle(vm)
            assertEquals(1, trashCalls(), "the first resume must not race the listing init started")

            // Every later return to the entry — back from Trash, from Members, from Invite codes — recounts.
            vm.refreshOnResume()
            settle(vm)
            assertEquals(2, trashCalls(), "a return to the hub recounts, or the tile keeps a stale number")

            vm.refreshOnResume()
            settle(vm)
            assertEquals(3, trashCalls(), "and it keeps recounting, not just the once")
        }

    /**
     * The HEADLINE recounts too, not just the tiles. "247 items · last changed 2 days ago" is read off
     * `InventorySummary` in `ActiveInventory`, which only `Session.refreshInventories()` ever rewrites — and
     * nothing on this screen called it. So the three tile counts refreshed on every return while the line above
     * them kept whatever the summary held when the inventory was picked: add an item on Home, come back, and the
     * hub still said the old number.
     *
     * MUTATION that fails this test: delete the `session.refreshInventories()` call from `HubViewModel.refresh`.
     * `itemCount` stays at the seeded 6 forever and the last assertion sees 6 where it wants 7.
     */
    @Test
    fun a_return_recounts_the_headline_and_not_only_the_tiles() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, seeded.inventory.id)
            g.server.respond("GET", "/inventories/${seeded.inventory.id}/invites", 200, bodies())
            val vm = hub(g)
            settle(vm)
            assertEquals(6L, vm.state.value.itemCount, "the seeded fixtures")

            // Something happened elsewhere — another device, or Home one push below this screen.
            g.server.addItem(seeded.inventory.id, "a seventh thing", tags = emptyList())

            // The first resume is the one init already covered, so it is the SECOND that has to move the line.
            vm.refreshOnResume()
            settle(vm)
            vm.refreshOnResume()
            settle(vm)

            assertEquals(7L, vm.state.value.itemCount, "the headline followed the inventory, not the cache")
        }

    /**
     * MUTATION that fails this test: initialise `trashCount`/`memberCount`/`inviteCount` to `0` instead of null.
     * The tiles then read "Trash (0)" for the whole time the listings are in flight, which is a claim the screen
     * has no basis for — and on a slow connection it is the last thing the user sees before giving up.
     */
    @Test
    fun a_count_that_has_not_landed_is_null_and_not_a_zero() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, seeded.inventory.id)
            val gate = g.server.gate("GET", "/inventories/${seeded.inventory.id}/trash", exact = true)
            val vm = hub(g)
            advanceUntilIdle()
            gate.arrived.await()

            assertNull(vm.state.value.trashCount, "nothing is known about the trash until the listing answers")
            assertTrue(vm.state.value.loading)

            gate.release.complete(Unit)
            settle(vm)
            assertEquals(1, vm.state.value.trashCount)
        }
}
