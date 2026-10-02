package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.print.PrintCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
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
import kotlin.test.assertFalse

/** **Send to <printer>** on the Labels screen (#420, decided question 23). */
class LabelsSendToTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** Mutation (MA6): `showName = st.showName ?: printer.showName` dropped from the body -> `show_name` is absent. */
    @Test
    fun send_to_carries_the_one_off_choices() =
        runTest(scheduler) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.itemA.id
            g.server.respond("GET", "inventories/${s.inventory.id}/printers", 200, PrinterBodies.view(true))
            g.server.respond("POST", "inventories/${s.inventory.id}/items/$item/print", 202, PrinterBodies.queued())
            val vm = g.graph.labelsViewModel(listOf(item))
            advanceUntilIdle()
            vm.setSendShowName(false)
            vm.setSendLarge(true)
            vm.sendTo()
            advanceUntilIdle()
            val body =
                g.server
                    .lastRequest("POST", "inventories/${s.inventory.id}/items/$item/print")
                    .body!!
                    .jsonObject
            assertEquals(PrinterBodies.PRINTER_ID, body["printer_id"]!!.jsonPrimitive.content)
            assertEquals("false", body["show_name"]!!.jsonPrimitive.content)
            assertEquals("true", body["large"]!!.jsonPrimitive.content)
            assertEquals(1, vm.send.value.sent)
            g.close()
        }

    /**
     * Parity #5: with two printers the chooser picks where the run goes, and its defaults follow the choice.
     * MUTATION (ML2): `setSendPrinter` does nothing -> the default's id goes out and the `printer_id` check fails.
     */
    @Test
    fun the_chooser_sends_to_the_printer_picked() =
        runTest(scheduler) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.itemA.id
            g.server.respond("GET", "inventories/${s.inventory.id}/printers", 200, PrinterBodies.viewTwo())
            g.server.respond("POST", "inventories/${s.inventory.id}/items/$item/print", 202, PrinterBodies.queued())
            val vm = g.graph.labelsViewModel(listOf(item))
            advanceUntilIdle()
            assertEquals(
                PrinterBodies.PRINTER_ID,
                vm.send.value.printer
                    ?.id,
                "the default is preselected",
            )
            vm.setSendPrinter(PrinterBodies.SECOND_PRINTER_ID)
            vm.sendTo()
            advanceUntilIdle()
            val body =
                g.server
                    .lastRequest("POST", "inventories/${s.inventory.id}/items/$item/print")
                    .body!!
                    .jsonObject
            assertEquals(PrinterBodies.SECOND_PRINTER_ID, body["printer_id"]!!.jsonPrimitive.content)
            assertEquals("qr_only", body["content"]!!.jsonPrimitive.content)
            g.close()
        }

    /**
     * Parity #5: the first refusal stops the run (as `SendToPanel.tsx`), and `label_too_small` says the
     * table's TOO_SMALL sentence. MUTATIONS: (ML3, must-run) drop the `break` -> the second item is asked too
     * and `assertEquals(1, prints)` fails; (ML4) `sendRefusal` returns `AutoPrint.refusal` -> the error reads
     * "Label not printed: the labels are too small" and the TOO_SMALL check fails.
     */
    @Test
    fun the_first_refusal_stops_the_run_and_too_small_says_so() =
        runTest(scheduler) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val inv = s.inventory.id
            g.server.respond("GET", "inventories/$inv/printers", 200, PrinterBodies.view(true))
            val tooSmall = PrinterBodies.refusal("label_too_small")
            g.server.respond("POST", "inventories/$inv/items/${s.itemA.id}/print", 409, tooSmall)
            g.server.respond("POST", "inventories/$inv/items/${s.itemC.id}/print", 202, PrinterBodies.queued())
            val vm = g.graph.labelsViewModel(listOf(s.itemA.id, s.itemC.id))
            advanceUntilIdle()
            vm.sendTo()
            advanceUntilIdle()
            val prints = g.server.requests.count { it.method == "POST" && it.path.endsWith("/print") }
            assertEquals(1, prints, "nothing after the first refusal: ${g.server.calls()}")
            assertEquals(PrintCopy.TOO_SMALL, vm.send.value.error)
            assertFalse(vm.send.value.busy)
            g.close()
        }
}
