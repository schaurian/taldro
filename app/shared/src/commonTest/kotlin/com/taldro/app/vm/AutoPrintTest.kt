package com.taldro.app.vm

import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.platform.PrintPreference
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.NoteRecord
import com.taldro.app.print.PrintNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The Print label switch, the print after a save and the note it leaves (#420, spec *Printing*). */
class AutoPrintTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private suspend fun TestScope.graph(
        withPrinter: Boolean,
        preference: PrintPreference = PrintPreference.InMemory(),
    ): Pair<TestGraph, Seeded> {
        val g = TestGraph(scheduler = testScheduler, printPreference = preference)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, s.inventory.id)
        g.server.respond("GET", "inventories/${s.inventory.id}/printers", 200, PrinterBodies.view(withPrinter))
        g.server.respond("POST", "inventories/${s.inventory.id}/items/item-1/print", 202, PrinterBodies.queued())
        advanceUntilIdle()
        g.graph.autoPrint.refresh()
        return g to s
    }

    private fun prints(g: TestGraph) = g.server.calls().count { it.startsWith("POST") && it.endsWith("/print") }

    /** Mutation (MA1, must-run): `showSwitch = printerName != null` -> `true` -> the switch shows without a printer. */
    @Test
    fun no_printer_no_switch() =
        runTest(scheduler) {
            val (g, _) = graph(withPrinter = false)
            assertFalse(g.graph.autoPrint.state.value.showSwitch)
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(0, prints(g))
        }

    /** Mutation (MA3, must-run): the `records.update` in `send` dropped -> no note, `assertNotNull` fails. */
    @Test
    fun a_save_with_the_switch_on_says_label_sent() =
        runTest(scheduler) {
            val (g, _) = graph(withPrinter = true)
            assertTrue(g.graph.autoPrint.state.value.showSwitch)
            assertTrue(g.graph.autoPrint.state.value.on, "on by default")
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(1, prints(g))
            val record = assertNotNull(g.graph.autoPrint.notes.value["item-1"], "a note after the save")
            val view = AutoPrint.view(record, null, record.sentAt)
            assertIs<PrintNote.Sent>(view)
            assertEquals("Label sent to Werkstatt", view.text)
        }

    /** Mutation (MA2, must-run): `if (!state.value.on) return` dropped -> a print is sent with the switch off. */
    @Test
    fun switch_off_sends_nothing() =
        runTest(scheduler) {
            val (g, _) = graph(withPrinter = true)
            g.graph.autoPrint.setOn(false)
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(0, prints(g))
            assertNull(g.graph.autoPrint.notes.value["item-1"])
        }

    /** Mutation (MA5, must-run): `preference.write(on)` dropped in `setOn` -> the new graph reads ON again. */
    @Test
    fun the_choice_survives_a_new_graph() =
        runTest(scheduler) {
            val store = PrintPreference.InMemory()
            val (first, _) = graph(withPrinter = true, preference = store)
            first.graph.autoPrint.setOn(false)
            val (second, _) = graph(withPrinter = true, preference = store)
            assertFalse(second.graph.autoPrint.state.value.on)
        }

    /**
     * Home's **New item** with a printer present: the save, then one print on the graph's scope.
     * Mutation: drop `autoPrint?.launchAfterCreate(r.value.id)` from `HomeViewModel.create` -> no print, 0.
     */
    @Test
    fun a_save_from_home_prints_one_label() =
        runTest(scheduler) {
            val (g, s) = graph(withPrinter = true)
            val vm = g.graph.homeViewModel()
            advanceUntilIdle()
            vm.toggleCreate()
            advanceUntilIdle()
            assertTrue(vm.printState.value.showSwitch)
            vm.setCreateName("Drill")
            vm.create()
            advanceUntilIdle()
            val created = g.server.lastRequest("POST", "inventories/${s.inventory.id}/items")
            assertTrue(created.body != null)
            val prints = g.server.requests.filter { it.method == "POST" && it.path.endsWith("/print") }
            assertEquals(1, prints.size, "one print after one save: ${g.server.calls()}")
            g.close()
        }

    @Test
    fun a_minute_later_it_is_waiting_and_a_failure_says_why() {
        val record = NoteRecord("j", "Werkstatt", Instant.fromEpochSeconds(1_000))
        val later = record.sentAt + AutoPrint.WAITING_AFTER
        assertEquals("Waiting for Werkstatt", (AutoPrint.view(record, null, later) as PrintNote.Waiting).text)
        val failed = Json.decodeFromString(PrintJob.serializer(), PrinterBodies.jobText("failed", "media-empty"))
        assertEquals(
            "Label not printed: out of labels",
            (AutoPrint.view(record, failed, record.sentAt) as PrintNote.Failed).text,
        )
        val printed = Json.decodeFromString(PrintJob.serializer(), PrinterBodies.jobText("printed"))
        assertNull(AutoPrint.view(record, printed, record.sentAt))
    }

    /**
     * Parity #6: **Print again** asks the printer the failed job went to, not the default.
     * MUTATION (MA8): `printAgain` calls `send(itemId)` without the record's printer -> `printer_id` is null.
     */
    @Test
    fun print_again_goes_to_the_failed_jobs_printer() =
        runTest(scheduler) {
            val (g, s) = graph(withPrinter = true)
            val path = "inventories/${s.inventory.id}/items/item-1/print"
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(
                PrinterBodies.PRINTER_ID,
                g.graph.autoPrint.notes.value["item-1"]
                    ?.printerId,
            )
            g.graph.autoPrint.printAgain("item-1")
            val body =
                g.server
                    .lastRequest("POST", path)
                    .body!!
                    .jsonObject
            assertEquals(PrinterBodies.PRINTER_ID, body["printer_id"]!!.jsonPrimitive.content)
            // A refused Print again replaces the note, in the table's words: "unknown" with no reason (parity
            // #6). MUTATION (MA9): `refusal` keeps `null -> notPrinted(error.message)` -> "server words".
            g.server.respond("POST", path, 409, PrinterBodies.refusalWithoutReason())
            g.graph.autoPrint.printAgain("item-1")
            val note = assertNotNull(g.graph.autoPrint.notes.value["item-1"])
            assertEquals("Label not printed: unknown", note.refused)
            assertEquals(PrinterBodies.PRINTER_ID, note.printerId, "the next Print again still asks that printer")
        }
}
