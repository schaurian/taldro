package com.taldro.app.scan

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A miss on a number this inventory has RETIRED (API section 9). The cross-inventory lookup does not list one,
 * so the only thing that can tell "nothing here has ever held this" from "an item held it as its number and
 * was deleted" is the SCOPED lookup's 404 and its `details.reason`.
 */
class RetiredNumberResolveTest {
    private class Fixture(
        val graph: TestGraph,
        val seeded: Seeded,
    ) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server

        suspend fun resolve(tag: String): Resolution {
            val steps = graph.resolver.resolve(tag).toList()
            return (steps.last() as ResolveStep.Confirmed).resolution
        }

        fun paths(): List<String> = server.requests.map { it.path }
    }

    private suspend fun fixture(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, seeded)
    }

    /**
     * Mutation: make `unknownOrRetired` return `Resolution.Unknown(tag)` unconditionally. The sheet then says
     * "This tag is not used yet" and offers **Create item** on a string the server refuses with 409
     * `number_retired` every single time — a form that fills itself in and is then rejected.
     */
    @Test
    fun a_retired_counter_number_resolves_to_a_retired_unknown_and_offers_no_create() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.retireNumber(f.inv, "000-042")

            val resolution = f.resolve("000-042")

            assertEquals(Resolution.Unknown("000-042", retired = true), resolution)
            assertFalse(resolution.offersCreate, "claiming it is a 409, so the sheet offers nothing")
            assertTrue(
                f.paths().any { it == "/inventories/${f.inv}/lookup/000-042" },
                "the scoped lookup is the only endpoint that reports the reason",
            )
        }

    /**
     * The counter-shape gate. Mutation: drop `if (!numberShaped(tag)) return Resolution.Unknown(tag)` and
     * every unknown tag in a rapid-add session pays a second sequential round trip before its sheet opens.
     */
    @Test
    fun an_ordinary_unknown_tag_costs_no_second_lookup() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            val resolution = f.resolve("e2e-brand-new")

            assertEquals(Resolution.Unknown("e2e-brand-new"), resolution)
            assertTrue(resolution.offersCreate)
            assertEquals(listOf("/lookup/e2e-brand-new"), f.paths(), "one request, as before")
        }

    /**
     * With `reuse_numbers` on, a retired string may be claimed again, so there is nothing to warn about and
     * nothing to ask. Mutation: delete the `inventory.reuseNumbers == true` early return — the sheet refuses
     * to offer a create that would in fact succeed, and the setting the owner turned on does nothing.
     */
    @Test
    fun an_inventory_that_reuses_numbers_treats_a_retired_number_as_free() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.retireNumber(f.inv, "000-042")
            f.server.setNumbering(f.inv, reuseNumbers = true)
            f.graph.session.refreshInventories()
            f.server.clearRequests()

            val resolution = f.resolve("000-042")

            assertEquals(Resolution.Unknown("000-042"), resolution)
            assertTrue(resolution.offersCreate, "a person may take it back")
            assertEquals(listOf("/lookup/000-042"), f.paths(), "and nothing has to be asked")
        }

    /**
     * A number IS a lookup key, so the ordinary path still has to find the item that holds one — the scoped
     * miss is only reached when nothing does.
     */
    @Test
    fun a_number_a_live_item_holds_resolves_to_that_item() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val numbered = f.server.addItem(f.inv, "numbered", number = "000-007")

            val resolution = f.resolve("000-007")

            assertEquals(numbered.id, (resolution as Resolution.Here).item.id)
        }
}
