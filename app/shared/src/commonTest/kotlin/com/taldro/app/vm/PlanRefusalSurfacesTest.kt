package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.seedInventory
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
 * The screens that keep an error line of their own, and map every `Forbidden` to a sentence of their own, meeting
 * a plan refusal (plans plan, decided question 6). Trash said "You can only view this inventory" to an OWNER whose
 * restore met the item limit -- false, and no help.
 */
class PlanRefusalSurfacesTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * **MUST-RUN mutation MC2.** A restore at the limit, on Trash, in the plan's words.
     * Mutation: parse every `forbidden` as a `Forbidden` in `ErrorParser` (`planRefusal(details)?.takeIf { false }`)
     * -> Trash's `is TaldroError.Forbidden ->` arm catches it and the first assertion reads "You can only view this
     * inventory". Nothing else produces the plan's sentence here: `TrashViewModel` has no plan code of its own,
     * the words reach it only through `PlanRefused.message`.
     */
    @Test
    fun a_restore_refused_at_the_limit_says_so_in_the_plan_s_words() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val shelf = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, shelf.inventory.id)
            g.server.fail(
                "POST",
                "/inventories/${shelf.inventory.id}/items/${shelf.trashed.id}/restore",
                403,
                "forbidden",
                details = planRefusalDetails("plan_items_exceeded", "limit" to 2000L, "used" to 2000L),
            )
            val vm = TrashViewModel(items = g.items, trash = g.trash, active = g.active, scope = g.scope)
            advanceUntilIdle()
            vm.state.first { it.loaded }

            vm.restore(shelf.trashed.id)
            advanceUntilIdle()
            val state = vm.state.first { !it.busy && it.error != null }

            assertEquals(PlanCopy.itemsFullRefused(2000), state.errorMessage)
            assertEquals("forbidden", state.error?.code)
            g.close()
        }
}
