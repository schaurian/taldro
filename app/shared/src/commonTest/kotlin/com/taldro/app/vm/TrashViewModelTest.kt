package com.taldro.app.vm

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Redesign spec 3.6, and 3.10's operation 31: `purge_item` exists on these rows and nowhere else in the app, so
 * every case here names the request it expects to see on the wire rather than only the state that came back.
 */
class TrashViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id

        fun trash(): TrashViewModel =
            TrashViewModel(items = g.items, trash = g.trash, active = g.active, scope = g.scope)

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }
    }

    private suspend fun TestScope.shelf(email: String = "owner@example.com"): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser(email)
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    /** Waits for the listing or the write to land, then runs whatever that landing queued on the scheduler. */
    private suspend fun TestScope.settle(
        vm: TrashViewModel,
        until: (TrashUiState) -> Boolean = { !it.loading && !it.busy },
    ): TrashUiState {
        advanceUntilIdle()
        val state = vm.state.first { until(it) }
        advanceUntilIdle()
        return state
    }

    @Test
    fun the_listing_carries_the_recursive_count_the_subtitle_needs() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            val state = settle(vm) { it.loaded }

            val entry = state.entries.single()
            assertEquals(sh.s.trashed.id, entry.item.id)
            assertEquals(0L, entry.contains)
            assertNotNull(entry.item.deletedAt, "the row dates itself from deleted_at")
            assertFalse(state.capped, "one entry is not the 1000 the server caps at")
            assertTrue(state.canEdit, "an owner gets the per-row actions and the bar")
        }

    /**
     * MUTATION that fails this test: delete the `fetch()` call in `TrashViewModel.write` (the restore alone then
     * leaves the restored row on screen, `entries` still holds it, and the item is live on the server while the
     * list says it is in the trash). `restore_item` may re-parent to the nearest live ancestor and its response
     * carries no path, so the refetch is not an optimisation — it is the only thing that makes the list true.
     */
    @Test
    fun a_restore_refetches_the_listing() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.clearRequests()

            vm.restore(sh.s.trashed.id)
            val state = settle(vm)

            assertEquals(
                listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"),
                sh.calls(),
                "the write, then the refetch that answers it",
            )
            assertTrue(state.entries.isEmpty())
            assertTrue(state.isEmpty, "the empty state is composed only once a listing has answered")
            assertNull(
                sh.g.server
                    .item(sh.inv, sh.s.trashed.id)!!
                    .deletedAt,
                "the item is live again on the server",
            )
        }

    /**
     * MUTATION that fails this test: make `purge` call `trash.purgeAll()` instead of `trash.purge(id)` — the
     * recorded call becomes `DELETE /trash`, and the OTHER entry disappears from both the state and the server.
     * That is the whole reason this case seeds two entries and asserts on the survivor.
     */
    @Test
    fun a_purge_removes_exactly_one_entry() =
        runTest {
            val sh = shelf()
            val extra = sh.g.server.addItem(sh.inv, "e2e trashed for browse", tags = listOf("e2e-item-trashed-browse"))
            sh.g.server.trashItem(sh.inv, extra.id)
            val vm = sh.trash()
            assertEquals(
                setOf(sh.s.trashed.id, extra.id),
                settle(vm) { it.loaded }.entries.map { it.item.id }.toSet(),
            )
            sh.g.server.clearRequests()

            vm.purge(extra.id)
            val state = settle(vm)

            assertEquals(listOf("DELETE" to "/trash/${extra.id}", "GET" to "/trash"), sh.calls())
            assertEquals(listOf(sh.s.trashed.id), state.entries.map { it.item.id }, "the other entry survived")
            assertNull(sh.g.server.item(sh.inv, extra.id), "the purged one is gone from the server for good")
        }

    /**
     * MUTATION that fails this test: point `emptyTrash` at `trash.purge(id)` of the first row, or drop the
     * `purgeAll` call entirely — the second entry stays on screen and on the server.
     */
    @Test
    fun empty_the_trash_purges_all_of_it() =
        runTest {
            val sh = shelf()
            val extra = sh.g.server.addItem(sh.inv, "another", tags = listOf("another"))
            sh.g.server.trashItem(sh.inv, extra.id)
            val vm = sh.trash()
            assertEquals(2, settle(vm) { it.loaded }.entries.size)
            sh.g.server.clearRequests()

            vm.emptyTrash()
            val state = settle(vm)

            assertEquals(listOf("DELETE" to "/trash", "GET" to "/trash"), sh.calls())
            assertTrue(state.entries.isEmpty())
            assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id))
            assertNull(sh.g.server.item(sh.inv, extra.id))
        }

    /**
     * MUTATION that fails this test: drop `|| !mutable.value.canEdit` from the guard in `TrashViewModel.write`.
     * The viewer's tap then reaches the server, which answers 403, and `calls()` is no longer empty — the app
     * would be asking for a refusal it already knows the answer to, and painting a banner for it.
     */
    @Test
    fun a_viewer_writes_nothing_at_all() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            val guest = g.server.addUser("guest@example.com")
            g.server.addMember(seeded.inventory.id, guest, "viewer")
            g.signedIn(guest, seeded.inventory.id)
            g.server.clearRequests()
            val sh = Shelf(g, seeded)
            val vm = sh.trash()
            val listed = settle(vm) { it.loaded }
            assertFalse(listed.canEdit)
            sh.g.server.clearRequests()

            vm.restore(seeded.trashed.id)
            vm.purge(seeded.trashed.id)
            vm.emptyTrash()
            advanceUntilIdle()

            assertEquals(emptyList(), sh.calls(), "a viewer's taps never leave the device")
            val still = vm.state.value.entries
            assertEquals(listOf(seeded.trashed.id), still.map { it.item.id })
        }

    /**
     * The refusal that survives the refetch. Every write here refetches, and the refetch's `ApiResult.Ok` branch
     * clears `error`/`errorMessage` — so a write the server REFUSED would leave the listing correct and say
     * nothing at all about why nothing happened. `write` re-applies the refusal after the refetch for exactly
     * that reason, and until now nothing failed when it did not: the review dropped `state.withError(refused)`
     * and all six tests still passed, because every one of them asserted the entries and none the banner.
     *
     * MUTATION that fails these three: delete `state.withError(refused)` from `TrashViewModel.write` (leaving
     * `state.copy(busy = false)`). The row still comes back — the refetch is honest — but `state.error` is null
     * and the user is told nothing, which is the silent failure the re-application exists to prevent.
     */
    @Test
    fun a_refused_purge_keeps_the_row_and_says_why() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.fail("DELETE", "/inventories/${sh.inv}/trash/${sh.s.trashed.id}", 500, "internal")
            sh.g.server.clearRequests()

            vm.purge(sh.s.trashed.id)
            val state = settle(vm)

            assertEquals(listOf("DELETE" to "/trash/${sh.s.trashed.id}", "GET" to "/trash"), sh.calls())
            assertEquals(listOf(sh.s.trashed.id), state.entries.map { it.item.id }, "the row the server kept")
            val error = assertNotNull(state.error, "a refused purge has to reach the banner")
            assertEquals("internal", error.code)
            assertNotNull(state.errorMessage, "the banner needs words as well as a code")
            assertFalse(state.busy, "the guard is released whether the write landed or not")
        }

    @Test
    fun a_refused_restore_keeps_the_row_and_says_why() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 500, "internal")
            sh.g.server.clearRequests()

            vm.restore(sh.s.trashed.id)
            val state = settle(vm)

            assertEquals(listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"), sh.calls())
            assertEquals(listOf(sh.s.trashed.id), state.entries.map { it.item.id }, "nothing was restored")
            val error = assertNotNull(state.error, "a refused restore has to reach the banner")
            assertEquals("internal", error.code)
            // The 409 case one test below is the mirror image: THAT one is swallowed, this one is not.
            assertNotNull(state.errorMessage)
        }

    @Test
    fun a_refused_empty_keeps_the_trash_and_says_why() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.fail("DELETE", "/inventories/${sh.inv}/trash", 500, "internal")
            sh.g.server.clearRequests()

            vm.emptyTrash()
            val state = settle(vm)

            assertEquals(listOf("DELETE" to "/trash", "GET" to "/trash"), sh.calls())
            assertEquals(listOf(sh.s.trashed.id), state.entries.map { it.item.id }, "the trash is still full")
            val error = assertNotNull(state.error, "a refused purge_all has to reach the banner")
            assertEquals("internal", error.code)
            assertFalse(state.isEmpty, "and the empty panel does not open over a trash that still has rows")
        }

    /**
     * 6.7. MUTATION that fails this test: drop `.takeUnless { it is TaldroError.NotTrashed }` from `write` — a
     * race that is already resolved paints a red banner over a listing that is now correct.
     */
    @Test
    fun not_trashed_on_restore_refreshes_without_a_banner() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 409, "not_trashed")
            sh.g.server.clearRequests()

            vm.restore(sh.s.trashed.id)
            val state = settle(vm)

            assertEquals(listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"), sh.calls())
            assertNull(state.error, "a resolved race is not an error the user can act on")
            assertEquals(listOf(sh.s.trashed.id), state.entries.map { it.item.id }, "nothing was restored")
        }

    /**
     * **MUST-RUN mutations MT1 and MT2** (#169, parity row T8). A restore reattaches the subtree to its nearest
     * LIVE ancestor, so an item whose own container is still in the trash comes back somewhere else -- and the
     * row that is about to vanish is where that is said.
     *
     * The fixture is the case the sentence exists for: `e2e in B` is trashed on its own, and then the box two
     * levels above it is trashed too. The ROW still names `boxB` as its parent, because that is what the listing
     * said before the write; the API answers `parent_id: null`, because boxB and boxA are both in the trash and
     * the nearest surviving ancestor is the inventory itself. Only the response knows that.
     *
     * MT1: `TrashCopy.restored` always returns the "nearest surviving container" arm -> this assertion fails.
     * MT2: the answer is built from the row's own `parentId` instead of the response's -> it fails the same way,
     * and that is the whole difference between reporting the move and reporting where it used to be.
     */
    @Test
    fun a_restore_says_where_the_api_actually_put_it_and_not_where_the_row_was() =
        runTest {
            val sh = shelf()
            sh.g.server.trashItem(sh.inv, sh.s.itemInB.id)
            sh.g.server.trashItem(sh.inv, sh.s.boxA.id)
            val vm = sh.trash()
            val listed = settle(vm) { it.loaded }
            val row = listed.entries.first { it.item.id == sh.s.itemInB.id }
            assertEquals(sh.s.boxB.id, row.item.parentId, "the row still names the box it was filed in")
            sh.g.server.clearRequests()

            vm.restore(sh.s.itemInB.id)
            testScheduler.advanceTimeBy(TrashViewModel.ANSWER_MS / 2)
            testScheduler.runCurrent()
            val answering = vm.state.value

            // The sentence itself, not `TrashCopy.restored(...)`: an expected value built from the very
            // function under test moves with it, and a mutation that swaps the copy's two arms passed this
            // assertion because it changed both sides of it at once. Measured, on this PR's first batch.
            assertEquals(
                "e2e in B has been restored to the top level — a restore puts an item in its nearest " +
                    "surviving container, and its own may still be in the trash.",
                answering.answers[sh.s.itemInB.id],
                "the top level, which is what the API answered -- not the box the row still names",
            )
            assertTrue(
                answering.entries.any { it.item.id == sh.s.itemInB.id },
                "and the row it changed is still on screen to say it in",
            )
            assertFalse(answering.busy, "the answer is a sentence being read, not a write still running")
        }

    /** The other arm: the box it was in is alive, so it goes back into it and the sentence is the short one. */
    @Test
    fun a_restore_into_a_surviving_container_says_so() =
        runTest {
            val sh = shelf()
            sh.g.server.trashItem(sh.inv, sh.s.itemInB.id)
            val vm = sh.trash()
            settle(vm) { it.loaded }

            vm.restore(sh.s.itemInB.id)
            testScheduler.advanceTimeBy(TrashViewModel.ANSWER_MS / 2)
            testScheduler.runCurrent()

            assertEquals(
                "e2e in B has been restored into its nearest surviving container.",
                vm.state.value.answers[sh.s.itemInB.id],
            )
        }

    /**
     * The answer is a moment, not a state: the listing that answers the write takes the row and the sentence
     * away together. MUTATION: drop the `delay(ANSWER_MS)` from `write` -- the first assertion here fails,
     * because the row is gone before anything has been said in it.
     */
    @Test
    fun the_answer_leaves_with_the_listing_that_answers_it() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }

            vm.restore(sh.s.trashed.id)
            testScheduler.advanceTimeBy(TrashViewModel.ANSWER_MS / 2)
            testScheduler.runCurrent()
            val answering = vm.state.value
            assertEquals(setOf(sh.s.trashed.id), answering.answers.keys)
            assertEquals(listOf(sh.s.trashed.id), answering.entries.map { it.item.id })

            advanceUntilIdle()
            val after = vm.state.value
            assertTrue(after.answers.isEmpty(), "the listing that arrives ends the answer")
            assertTrue(after.entries.isEmpty(), "and the row goes with it")
        }

    /**
     * **MUST-RUN mutation MT3.** A purge is irreversible and was as silent as a restore. MUTATION: `purge`
     * returns `Landed(result)` with no answer -> this fails and the row simply disappears again.
     */
    @Test
    fun a_purge_answers_in_the_row_it_removed() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }

            vm.purge(sh.s.trashed.id)
            testScheduler.advanceTimeBy(TrashViewModel.ANSWER_MS / 2)
            testScheduler.runCurrent()

            assertEquals(
                "e2e trashed is gone for good.",
                vm.state.value.answers[sh.s.trashed.id],
            )
            advanceUntilIdle()
            assertTrue(
                vm.state.value.entries
                    .isEmpty(),
                "and then it goes for good",
            )
        }

    /**
     * **Empty the trash** has no row left to answer in, so the empty state says it instead. MUTATION: drop the
     * `emptied = true` update -> the panel reads "The trash is empty", which is what it would say if nothing
     * had ever been in there.
     */
    @Test
    fun emptying_the_trash_is_said_in_the_empty_state_it_leaves_behind() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }

            vm.emptyTrash()
            val state = settle(vm)

            assertTrue(state.emptied, "the panel that replaces the list says what emptied it")
            assertTrue(state.isEmpty)
            assertTrue(state.answers.isEmpty(), "there is no row to answer in, and no ghost of one")
        }

    /** A refusal waits for nothing: there is no answer to read, and the listing should be true again at once. */
    @Test
    fun a_refused_restore_answers_with_the_banner_and_no_row_line() =
        runTest {
            val sh = shelf()
            val vm = sh.trash()
            settle(vm) { it.loaded }
            sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 500, "internal")

            vm.restore(sh.s.trashed.id)
            testScheduler.runCurrent()
            val state = vm.state.value

            assertTrue(state.answers.isEmpty(), "nothing landed, so the row has nothing to say")
            assertNotNull(state.error)
        }
}
