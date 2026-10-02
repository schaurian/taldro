package com.taldro.app.vm

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.Dispatchers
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
 * Spec "Printing": one `tags/generate` per item, the payload the API returned, and a refusal that does not take
 * the rest of the sheet with it.
 */
class LabelsViewModelTest {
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

        fun generates(): List<String> =
            g.server.requests
                .filter { it.method == "POST" && it.path.endsWith("/tags/generate") }
                .map { it.path.substringAfter("/items/").substringBefore("/tags/generate") }
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    @Test
    fun two_ids_become_two_labels_carrying_the_payload_the_api_returned() =
        runTest(dispatcher) {
            val f = shelf()
            val ids = listOf(f.s.itemA.id, f.s.itemC.id)
            val vm = LabelsViewModel(ids, f.g.items, f.g.scope)
            vm.load()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(2, state.labels.size)
            assertNull(state.error)
            assertEquals(listOf(f.s.itemA.name, f.s.itemC.name), state.labels.map { it.name })
            state.labels.forEach { label ->
                assertTrue(
                    label.payload.startsWith("https://ui.example/t/tt-"),
                    "a label carries the link the API composed, not a tag the app invented: ${label.payload}",
                )
            }
            assertEquals(ids, f.generates(), "one generate per item, in the order they were asked for")
        }

    /**
     * Parity #2: opening the sheet and backing out mints nothing; only the **Create** press does.
     * MUTATION (ML1, must-run): `load()` back at the top of `init` -> two generates on open and this fails.
     */
    @Test
    fun opening_and_backing_out_generates_nothing() =
        runTest(dispatcher) {
            val f = shelf()
            val vm = LabelsViewModel(listOf(f.s.itemA.id, f.s.itemC.id), f.g.items, f.g.scope)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), f.generates(), "opening the screen is not a confirmation")
            assertFalse(vm.state.value.started)
            assertEquals(2, vm.state.value.count)
            vm.load()
            advanceUntilIdle()
            assertEquals(2, f.generates().size, "the press mints one tag per item")
            assertTrue(vm.state.value.started)
        }

    /**
     * Mutation: drop the `started` guard in [LabelsViewModel.load] and a second collection asks the server for
     * every tag again — a round trip and an inventory lock per item for a sheet that has not changed.
     */
    @Test
    fun a_second_load_does_not_ask_for_the_tags_again() =
        runTest(dispatcher) {
            val f = shelf()
            val vm = LabelsViewModel(listOf(f.s.itemA.id, f.s.itemC.id), f.g.items, f.g.scope)
            vm.load()
            advanceUntilIdle()
            val first = f.generates()
            assertEquals(2, first.size)

            vm.load()
            advanceUntilIdle()
            assertEquals(first, f.generates(), "the sheet is already minted; nothing is asked a second time")
            assertEquals(2, vm.state.value.labels.size, "and the labels are the ones it already had")
        }

    @Test
    fun a_refusal_lands_on_the_state_and_leaves_the_other_label_alone() =
        runTest(dispatcher) {
            val f = shelf()
            val gone = f.s.itemC.id
            f.g.server.respond(
                "POST",
                "/inventories/${f.inv}/items/$gone/tags/generate",
                503,
                null,
            )
            val vm = LabelsViewModel(listOf(f.s.itemA.id, gone), f.g.items, f.g.scope)
            vm.load()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(1, state.labels.size, "the item that answered still gets its label")
            assertEquals(f.s.itemA.name, state.labels.single().name)
            assertNotNull(state.error, "and the refusal is on the screen, not swallowed")
        }

    @Test
    fun the_sheet_spec_is_corrected_to_something_that_fits_a4() =
        runTest(dispatcher) {
            val f = shelf()
            val vm = LabelsViewModel(listOf(f.s.itemA.id), f.g.items, f.g.scope)
            advanceUntilIdle()
            vm.setStartAt(9999)
            assertEquals(70, vm.state.value.spec.startAt)
            vm.setStartAt(5)
            assertEquals(5, vm.state.value.spec.startAt)
        }
}
