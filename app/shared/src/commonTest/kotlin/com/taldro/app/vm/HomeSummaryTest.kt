package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * App sweep 2, #5 and #7: Home's header and search across a create and an inventory switch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeSummaryTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /**
     * #7: the count in the header and the counter behind **Next number** follow a create on this screen.
     * Mutation: drop `refreshSummary()` from `HomeViewModel.create` -> the line still says "1 item" and the
     * first assertion after the create fails.
     * And the refreshed summary is the header only: the list is not fetched a second time for it.
     * Mutation: drop the same-id `return@collect` in the `active.current` collector -> the listing count is
     * one higher and the last assertion fails.
     */
    @Test
    fun a_create_refreshes_the_header_count_and_the_next_number_without_a_second_listing() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.server.addItem(home.id, "Shelf")
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            advanceUntilIdle()
            val vm = sh.graph.homeViewModel()
            advanceUntilIdle()
            assertEquals("Owner · 1 item", vm.state.value.inventoryLine)
            val before = vm.state.value.nextNumber
            val listings = sh.server.count("GET", "/inventories/${home.id}/items")

            vm.toggleCreate()
            vm.setCreateName("Drill")
            vm.create()
            advanceUntilIdle()

            assertEquals("Owner · 2 items", vm.state.value.inventoryLine)
            assertEquals(sh.server.inventoryNextNumber(home.id), vm.state.value.nextNumber)
            assertEquals(before + 1, vm.state.value.nextNumber)
            assertEquals(listings + 1, sh.server.count("GET", "/inventories/${home.id}/items"))
            sh.close()
        }

    /**
     * #5: a search typed in one inventory does not follow the person into the next.
     * Mutation: drop the `query.value = ""` block in the `active.current` collector -> the field still reads
     * "drill" in the other inventory and the assertion fails.
     */
    @Test
    fun switching_inventory_clears_the_search() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            val shed = sh.server.addInventory("Shed", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            advanceUntilIdle()
            val vm = sh.graph.homeViewModel()
            advanceUntilIdle()
            vm.setQuery("drill")
            advanceUntilIdle()
            assertEquals("drill", vm.state.value.query)

            sh.session.selectInventory(shed.id)
            advanceUntilIdle()

            assertEquals("Shed", vm.state.value.inventoryName)
            assertEquals("", vm.state.value.query)
            assertEquals(false, vm.state.value.searching)
            sh.close()
        }
}
