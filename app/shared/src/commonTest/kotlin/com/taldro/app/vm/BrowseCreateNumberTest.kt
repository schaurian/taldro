package com.taldro.app.vm

import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.ui.nav.BrowseRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * **New item here** — the create INSIDE a box, which is where most things are actually added — takes a number
 * too (API section 9). It was Home's panel only, so the tag catalogue promised `browse.createNumber` and the
 * screen composed nothing.
 */
class BrowseCreateNumberTest {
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

        fun browse(route: BrowseRoute): BrowseViewModel =
            BrowseViewModel(
                route = route,
                items = g.items,
                cache = g.cache,
                index = g.index,
                lists = g.lists,
                active = g.active,
                pipeline = g.pipeline,
                controllers = g.controllers,
                tape = g.tape,
            )

        fun createBody() =
            g.server.requests
                .last { it.method == "POST" && it.path.endsWith("/items") }
                .body!!
                .jsonObject
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, s.inventory.id)
        advanceUntilIdle()
        return Shelf(g, s)
    }

    /**
     * Mutation: drop `number = st.createNumber.trim().ifBlank { null }` from `BrowseViewModel.create` — a
     * number typed into the panel is silently discarded and the counter numbers the item instead, which is
     * the opposite of what the person who typed a printed label meant.
     */
    @Test
    fun a_typed_number_reaches_the_create_inside_a_box() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.toggleCreate()
            vm.setCreateName("  socket set  ")
            vm.setCreateNumber("  SN-77  ")
            vm.create()
            advanceUntilIdle()

            val body = sh.createBody()
            assertEquals("socket set", body["name"]!!.jsonPrimitive.content)
            assertEquals("SN-77", body["number"]!!.jsonPrimitive.content, "trimmed, and sent")
            assertEquals(sh.s.boxA.id, body["parent_id"]!!.jsonPrimitive.content, "created inside the box")
        }

    /**
     * An empty box leaves `number` ABSENT so the counter decides — item 1's rule, at the second create path.
     * Mutation: send `st.createNumber.trim()` without the `.ifBlank { null }` and the key appears as `""`,
     * overriding the counter with nothing.
     */
    @Test
    fun an_empty_box_leaves_the_field_absent_and_the_counter_numbers_it() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.toggleCreate()
            vm.setCreateName("unnumbered")
            vm.create()
            advanceUntilIdle()

            assertTrue("number" !in sh.createBody().keys)
        }

    /**
     * The helper line is the panel's answer to "what will an empty box do HERE", and it is per inventory.
     * Mutation: hard-code `Numbering.AUTO` in the state and an inventory with numbering off promises a number
     * it will never hand out.
     */
    @Test
    fun the_panel_names_the_number_the_counter_will_hand_out() =
        runTest(dispatcher) {
            val sh = shelf()
            sh.g.server.setNumbering(sh.inv, numbering = "auto", nextNumber = 42, reuseNumbers = false)
            sh.g.session.refreshInventories()
            advanceUntilIdle()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            advanceUntilIdle()

            assertEquals(Numbering.AUTO, vm.state.value.numbering)
            assertEquals("Next: 000-042", vm.state.value.createNumberHint)

            vm.setCreateNumber("SN-1")
            assertNull(vm.state.value.createNumberHint, "nothing is promised about a box with a number in it")
        }
}
