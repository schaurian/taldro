package com.taldro.app.vm

import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.seedInventory
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * `numbering`, `next_number` and `reuse_numbers` are `required: false` in the OpenAPI document for fixture
 * reasons while the API always sends them, so an ABSENT one is a gap rather than a state. Every screen falls
 * back to the API's own defaults — `auto`, 0, "deleted items' numbers stay taken".
 *
 * Reading an absent `numbering` as `off` would promise NO NUMBER on an inventory that numbers every item it is
 * given, which is the one sentence the owner asked for. Each case here drives the real screen against a
 * summary the server sent WITHOUT the three fields, which is what an older API answers.
 */
class NumberingFallbackTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * Signs in against a canned `GET /inventories` whose one summary carries none of the three numbering
     * fields. The canned answer beats the model, so `ActiveInventory` holds exactly that.
     */
    private suspend fun TestScope.graphWithABareSummary(): TestGraph {
        val g = TestGraph(scheduler = scheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@taldro.test")
        val seeded = g.server.seedInventory(owner)
        g.server.respond(
            "GET",
            "/inventories",
            200,
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", seeded.inventory.id)
                        put("name", seeded.inventory.name)
                        put("role", "owner")
                        put("item_count", 3)
                        put("created_at", "2026-09-11T00:00:00Z")
                        put("updated_at", "2026-09-11T00:00:00Z")
                    },
                ),
            ),
        )
        g.signedIn(owner, seeded.inventory.id)
        advanceUntilIdle()
        val held = g.active.current.value
        assertNotNull(held)
        // The premise: without this the three cases below would be testing the fallback against a body that
        // already carries the values, and every one of them would pass with the fallback deleted.
        assertNull(held.numbering, "the canned summary really does omit them")
        assertNull(held.nextNumber)
        assertNull(held.reuseNumbers)
        return g
    }

    /**
     * Home's create panel. Mutation: `inv?.numbering ?: Numbering.OFF` in `withInventory` — the panel says
     * "No number unless you give one" under a box that is about to be given `000-000`.
     */
    @Test
    fun home_falls_back_to_auto_and_a_counter_at_zero() =
        runTest(dispatcher) {
            val g = graphWithABareSummary()
            val vm =
                HomeViewModel(
                    items = g.items,
                    index = g.index,
                    active = g.active,
                    preferences = g.preferences,
                    capabilities = g.graph.capabilities,
                )
            advanceUntilIdle()

            assertEquals(Numbering.AUTO, vm.state.value.numbering)
            assertEquals(0, vm.state.value.nextNumber)
            assertEquals("Next: 000-000", vm.state.value.createNumberHint)
            g.close()
        }

    /**
     * The sheet's create field. Mutation: `inventory?.numbering ?: Numbering.OFF` in `ScanViewModel.model` —
     * the Unknown sheet promises no number on an inventory that numbers everything.
     */
    @Test
    fun the_sheet_falls_back_to_auto_and_a_counter_at_zero() =
        runTest(dispatcher) {
            val g = graphWithABareSummary()
            val tag = ScannedTag("e2e-fresh", ScanSource.MANUAL, Instant.fromEpochMilliseconds(0))
            val model = g.graph.scanViewModel.sheetFor(ScanState.Resolved(tag, Resolution.Unknown(tag.value)))

            assertNotNull(model)
            assertEquals(Numbering.AUTO, model.numbering)
            assertEquals(0, model.nextNumber)
            g.close()
        }

    /**
     * The settings block. Mutation: `!(ambient.reuseNumbers ?: true)` in the `Ambient` collector — the switch
     * opens OFF on an inventory that does retire numbers, and one Save turns retiring off for good.
     */
    @Test
    fun the_settings_block_falls_back_to_auto_zero_and_numbers_stay_taken() =
        runTest(dispatcher) {
            val g = graphWithABareSummary()
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm =
                SettingsViewModel(
                    session = g.session,
                    account = g.graph.account,
                    inventories = g.graph.inventories,
                    exports = g.graph.exports,
                    active = g.active,
                    preferences = g.graph.preferences,
                    ai = g.graph.aiRepo,
                    verification = g.graph.verification,
                    capabilities = g.graph.capabilities,
                    baseUrl = g.graph.baseUrl,
                    version = "1.4.0",
                    scope = g.scope,
                )
            advanceUntilIdle()
            vm.state.first { !it.busy }
            advanceUntilIdle()

            assertEquals(true, vm.state.value.numberingAuto)
            assertEquals("0", vm.state.value.nextNumberDraft)
            assertEquals(true, vm.state.value.numbersStayTaken, "'stay taken' is !reuse_numbers, default false")
            g.close()
        }
}
