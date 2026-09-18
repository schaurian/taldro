package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The inventory's numbering block (API section 9), owner work on `PATCH /inventories/{inv}`.
 *
 * The owner's two sentences are what these cases pin: "every item added gets a number uniq id starting from
 * 000-000… That is the default", and "every id is only used once. So if something gets deleted, the number is
 * still taken. That can be changed though also in the settings."
 */
class NumberingSettingsTest {
    private fun settings(g: TestGraph) =
        SettingsViewModel(
            session = g.session,
            account = g.graph.account,
            inventories = g.graph.inventories,
            exports = g.graph.exports,
            active = g.active,
            preferences = g.graph.preferences,
            verification = g.graph.verification,
            capabilities = g.graph.capabilities,
            baseUrl = g.graph.baseUrl,
            version = "1.4.0",
            scope = g.scope,
        )

    private suspend fun <T> TestScope.awaitState(
        flow: StateFlow<T>,
        done: (T) -> Boolean,
    ) {
        advanceUntilIdle()
        flow.first { done(it) }
        advanceUntilIdle()
    }

    /**
     * Mutation: drop the three `numberingTouched` seeds from the `Ambient` collector — the block opens on its
     * defaults (auto, 0, "stay taken") whatever the inventory actually holds, so an owner who has numbering
     * OFF reads a switch that says it is on, and one Save turns it on.
     */
    @Test
    fun the_block_opens_on_what_the_inventory_holds_and_renders_the_counter_as_a_number() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.server.setNumbering(home.id, numbering = "off", nextNumber = 42, reuseNumbers = true)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            assertFalse(vm.state.value.numberingAuto)
            assertEquals("42", vm.state.value.nextNumberDraft)
            assertFalse(vm.state.value.numbersStayTaken, "the switch is !reuse_numbers, in the owner's words")
            assertEquals("000-042", vm.state.value.nextNumberPreview, "the counter's integer, as a number")
            g.close()
        }

    /**
     * The whole PATCH body, including the `name` the API requires on every one of them. Mutation: drop `name`
     * from `InventoryRepository.setNumbering`'s `InventoryWrite` (it will not compile) or send a literal
     * instead of the inventory's own name — the numbering panel renames the inventory.
     */
    @Test
    fun saving_sends_the_changed_settings_and_the_inventory_s_current_name() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()

            vm.setNumberingAuto(false)
            vm.setNextNumber("1000")
            vm.setNumbersStayTaken(false)
            vm.saveNumbering()
            awaitState(vm.state) { !it.numberingBusy }

            val patch = g.server.requests.single { it.method == "PATCH" }
            assertEquals("/inventories/${home.id}", patch.path)
            val body = patch.body!!.jsonObject
            assertEquals("Home", body["name"]!!.jsonPrimitive.content, "required on every PATCH, never changed here")
            assertEquals("off", body["numbering"]!!.jsonPrimitive.content)
            assertEquals(1000, body["next_number"]!!.jsonPrimitive.int)
            assertEquals(true, body["reuse_numbers"]!!.jsonPrimitive.booleanOrNull, "the switch is inverted")
            // The stored settings are what the next create reads, and the refetch is what corrects the block.
            assertTrue(g.server.requests.any { it.method == "GET" && it.path == "/inventories" })
            assertNull(vm.state.value.error)
            g.close()
        }

    /**
     * ONE field changed, one field sent. An unchanged one is ABSENT, which the endpoint reads as "leave it
     * alone".
     *
     * Mutation: send all three unconditionally from `saveNumbering`. `next_number` then carries whatever this
     * screen was seeded with — older than the counter after any create, because `ActiveInventory`'s summary is
     * only rewritten by `refreshInventories` — and flipping a switch WINDS THE COUNTER BACK, handing out
     * numbers the inventory has already used.
     */
    @Test
    fun flipping_one_switch_sends_that_field_alone_and_leaves_the_counter_untouched() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.server.setNumbering(home.id, numbering = "auto", nextNumber = 7, reuseNumbers = false)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()

            assertFalse(vm.state.value.canSaveNumbering, "nothing has changed yet, so there is nothing to save")
            vm.setNumbersStayTaken(false)
            assertTrue(vm.state.value.canSaveNumbering)
            vm.saveNumbering()
            awaitState(vm.state) { !it.numberingBusy }

            val body =
                g.server.requests
                    .single { it.method == "PATCH" }
                    .body!!
                    .jsonObject
            assertEquals(setOf("name", "reuse_numbers"), body.keys, "only the switch that moved")
            assertEquals(7, g.server.inventoryNextNumber(home.id), "the counter is where the server left it")
            g.close()
        }

    /**
     * The block reads `next_number`, which every create moves, and nothing on the way to Settings refreshed
     * the summary. Mutation: delete the `session.refreshInventories()` from `SettingsViewModel.init` — the
     * block opens on the counter as it stood when the inventory was SELECTED.
     */
    @Test
    fun opening_settings_refreshes_the_inventories_so_the_counter_is_current() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            // The counter moves after the inventory was selected, exactly as a create on another screen moves it.
            g.server.setNumbering(home.id, numbering = "auto", nextNumber = 12, reuseNumbers = false)
            g.server.clearRequests()

            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading && it.nextNumberDraft != "0" }

            assertTrue(g.server.requests.any { it.method == "GET" && it.path == "/inventories" })
            assertEquals("12", vm.state.value.nextNumberDraft)
            assertEquals(12, vm.state.value.seededNextNumber)
            g.close()
        }

    /**
     * Mutation: delete the `!state.canSaveNumbering` guard in `saveNumbering` — a box holding "twelve" or
     * "2000000" is sent as a 0 or refused by the server, and the counter silently moves somewhere the owner
     * did not ask for.
     */
    @Test
    fun a_counter_value_outside_the_api_s_range_is_refused_without_a_request() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()

            for (bad in listOf("twelve", "-1", "1000001", "")) {
                vm.setNextNumber(bad)
                assertNull(vm.state.value.nextNumber, bad)
                assertFalse(vm.state.value.canSaveNumbering, bad)
                vm.saveNumbering()
            }
            advanceUntilIdle()

            assertTrue(g.server.requests.none { it.method == "PATCH" })
            // 1 000 000 is inside the range and is the counter's END: allowed, with no number to preview.
            vm.setNextNumber("1000000")
            assertEquals(1_000_000, vm.state.value.nextNumber)
            assertNull(vm.state.value.nextNumberPreview)
            assertTrue(vm.state.value.canSaveNumbering, "it differs from the seeded 0, so it is savable")
            g.close()
        }

    /**
     * The three settings are owner work (API section 9), and the screen HIDES them for anyone else (3.2). The
     * view model is the other half of that rule. Mutation: drop `isOwner` from `canSaveNumbering` — an editor
     * whose role changed under an open block can PATCH, and the server answers 403.
     */
    @Test
    fun an_editor_cannot_save_the_numbering_even_if_a_stale_recomposition_taps() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val editor = g.server.addUser("editor@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.server.addMember(home.id, editor, "editor")
            g.signedIn(editor, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()

            assertFalse(vm.state.value.isOwner)
            vm.setNumberingAuto(false)
            assertTrue(vm.state.value.numberingDirty, "the draft did change; the ROLE is what refuses")
            assertFalse(vm.state.value.canSaveNumbering, "the block is not composed at all for this role")
            vm.saveNumbering()
            advanceUntilIdle()

            assertTrue(g.server.requests.none { it.method == "PATCH" })
            g.close()
        }
}
