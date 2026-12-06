package com.taldro.app.vm

import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.print.PrintCopy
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Inventory › Printers (#420) on the phone: the web's `PrintersPage`, with the server's roles. */
class PrintersViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Shelf(
        val g: TestGraph,
        val inv: String,
    ) {
        val printers = "inventories/$inv/printers"
        val printer = "inventories/$inv/printers/${PrinterBodies.PRINTER_ID}"
        val second = "inventories/$inv/printers/${PrinterBodies.SECOND_PRINTER_ID}"
        val jobs = "$printer/jobs"
        val agent = "inventories/$inv/printer-agents/${PrinterBodies.AGENT_ID}"
        val job = "inventories/$inv/print-jobs/${PrinterBodies.JOB_ID}"

        fun vm(): PrintersViewModel = PrintersViewModel(repo = g.graph.printerRepo, active = g.active, scope = g.scope)

        /** Everything that is not a read: what a role that may not write must never send. */
        fun writes(): List<String> =
            g.server.requests
                .filter { it.method != "GET" }
                .map { "${it.method} ${it.path}" }
    }

    private suspend fun TestScope.shelf(role: String): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner, "Home")
        val me: FakeTaldroServer.FakeUser =
            if (role == "owner") {
                owner
            } else {
                g.server.addUser("$role@example.com").also { g.server.addMember(s.inventory.id, it, role) }
            }
        g.signedIn(me, s.inventory.id)
        val sh = Shelf(g, s.inventory.id)
        g.server.respond("GET", sh.printers, 200, PrinterBodies.managed())
        g.server.respond("GET", sh.jobs, 200, PrinterBodies.jobs())
        g.server.respond("POST", "${sh.printers}/pairings", 201, PrinterBodies.pairing())
        g.server.respond("POST", sh.printers, 201, PrinterBodies.printer())
        g.server.respond("PATCH", sh.printer, 200, PrinterBodies.printer())
        g.server.respond("PATCH", sh.second, 200, PrinterBodies.printer())
        g.server.respond("POST", "${sh.printer}/test", 202, PrinterBodies.job("waiting"))
        g.server.respond("DELETE", sh.jobs, 204, null)
        g.server.respond("DELETE", sh.job, 204, null)
        g.server.respond("DELETE", sh.printer, 204, null)
        g.server.respond("DELETE", sh.agent, 204, null)
        g.server.clearRequests()
        return sh
    }

    /** Every write the screen offers, once each. */
    private fun PrintersViewModel.pressEverything() {
        pair()
        usePrinter(PrinterBodies.AGENT_ID, "ZEBRA")
        rename(PrinterBodies.PRINTER_ID, "Keller")
        makeDefault(PrinterBodies.SECOND_PRINTER_ID)
        setContent(PrinterBodies.PRINTER_ID, LabelContent.NUMBER_ONLY)
        setShowName(PrinterBodies.PRINTER_ID, false)
        setManualMedia(PrinterBodies.SECOND_PRINTER_ID, PrintCopy.STOCKS.first().media)
        testPrint(PrinterBodies.PRINTER_ID)
        cancelAll(PrinterBodies.PRINTER_ID)
        askRemovePrinter(PrinterBodies.PRINTER_ID)
        confirmRemoval()
        askRemoveAgent(PrinterBodies.AGENT_ID)
        confirmRemoval()
    }

    /**
     * Every member may look; only the owner manages (`Member<Owner>` on every write but one). A viewer's and an
     * editor's taps never leave the device to collect a 403 the app already knows.
     * MUTATION (MP1, must-run): `owner { }` passes `allowed = true` -> the viewer sends 12 writes.
     */
    @Test
    fun a_viewer_and_an_editor_manage_nothing() =
        runTest(scheduler) {
            for (role in listOf("viewer", "editor")) {
                val sh = shelf(role)
                val vm = sh.vm()
                advanceUntilIdle()
                assertEquals(2, vm.state.value.printers.size, "$role sees the printers")
                assertFalse(vm.state.value.isOwner)
                vm.pressEverything()
                advanceUntilIdle()
                assertEquals(emptyList(), sh.writes(), "$role manages nothing")
                assertNull(vm.state.value.removal, "$role is never asked to confirm a removal")
                sh.g.close()
            }
        }

    /**
     * `cancel_job` is an EDITOR's (`Member<Editor>`), a viewer's is not.
     * MUTATION (MP2): `cancelJob` guarded by `isOwner` -> the editor's cancel never goes out.
     */
    @Test
    fun an_editor_cancels_one_label_and_a_viewer_does_not() =
        runTest(scheduler) {
            val editor = shelf("editor")
            val vm = editor.vm()
            advanceUntilIdle()
            vm.cancelJob(PrinterBodies.JOB_ID)
            advanceUntilIdle()
            assertEquals(1, editor.g.server.count("DELETE", editor.job))
            assertEquals(1, editor.writes().size, "the cancel and nothing else")
            editor.g.close()

            val viewer = shelf("viewer")
            val seen = viewer.vm()
            advanceUntilIdle()
            seen.cancelJob(PrinterBodies.JOB_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), viewer.writes())
            viewer.g.close()
        }

    /**
     * The waiting labels are the WAITING jobs only, and **Cancel all** is one call for the printer, followed by a
     * refetch.
     * MUTATION (MP3, must-run): `cancelAll` sends `cancelJob` for the first waiting job -> the
     * `DELETE …/printers/{id}/jobs` count is 0.
     */
    @Test
    fun cancel_all_is_one_call_for_the_whole_printer() =
        runTest(scheduler) {
            val sh = shelf("owner")
            val vm = sh.vm()
            advanceUntilIdle()
            val waiting =
                vm.state.value.jobs[PrinterBodies.PRINTER_ID]
                    .orEmpty()
            assertEquals(listOf(PrinterBodies.JOB_ID, PrinterBodies.SECOND_JOB_ID), waiting.map { it.id })
            assertFalse(
                PrinterBodies.SECOND_PRINTER_ID in vm.state.value.jobs,
                "no jobs fetched for a printer with none",
            )
            sh.g.server.clearRequests()

            vm.cancelAll(PrinterBodies.PRINTER_ID)
            advanceUntilIdle()

            assertEquals(1, sh.g.server.count("DELETE", sh.jobs))
            assertEquals(0, sh.g.server.count("DELETE", sh.job), "no job is cancelled one at a time")
            assertEquals(1, sh.g.server.count("GET", sh.printers), "the listing is fetched again")
            sh.g.close()
        }

    /**
     * Removing asks first; nothing is deleted until the confirmation, and **Keep** deletes nothing.
     * MUTATION (MP4, must-run): `askRemovePrinter` calls `repo.deletePrinter` at once -> a DELETE before the
     * confirmation, and the first count fails.
     */
    @Test
    fun a_removal_waits_for_its_confirmation() =
        runTest(scheduler) {
            val sh = shelf("owner")
            val vm = sh.vm()
            advanceUntilIdle()

            vm.askRemovePrinter(PrinterBodies.PRINTER_ID)
            advanceUntilIdle()
            assertEquals(0, sh.g.server.count("DELETE", sh.printer), "asking deletes nothing")
            assertEquals(PrinterRemoval.OfPrinter(PrinterBodies.PRINTER_ID, "Werkstatt"), vm.state.value.removal)

            vm.dismissRemoval()
            vm.confirmRemoval()
            advanceUntilIdle()
            assertEquals(0, sh.g.server.count("DELETE", sh.printer), "Keep, then a stray confirm, deletes nothing")

            vm.askRemovePrinter(PrinterBodies.PRINTER_ID)
            vm.confirmRemoval()
            advanceUntilIdle()
            assertEquals(1, sh.g.server.count("DELETE", sh.printer))
            assertNull(vm.state.value.removal)

            vm.askRemoveAgent(PrinterBodies.AGENT_ID)
            advanceUntilIdle()
            assertEquals(0, sh.g.server.count("DELETE", sh.agent))
            vm.confirmRemoval()
            advanceUntilIdle()
            assertEquals(1, sh.g.server.count("DELETE", sh.agent))
            sh.g.close()
        }

    /** The web's `onBlur` rule: trimmed, and an unchanged or blank name sends nothing; the default stays put. */
    @Test
    fun rename_and_default_send_only_real_changes() =
        runTest(scheduler) {
            val sh = shelf("owner")
            val vm = sh.vm()
            advanceUntilIdle()

            vm.rename(PrinterBodies.PRINTER_ID, "  Werkstatt ")
            vm.rename(PrinterBodies.PRINTER_ID, "   ")
            vm.makeDefault(PrinterBodies.PRINTER_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), sh.writes())

            vm.rename(PrinterBodies.PRINTER_ID, " Keller ")
            advanceUntilIdle()
            val body =
                sh.g.server
                    .lastRequest("PATCH", sh.printer)
                    .body!!
                    .jsonObject
            assertEquals("Keller", body["name"]!!.jsonPrimitive.content)
            vm.makeDefault(PrinterBodies.SECOND_PRINTER_ID)
            advanceUntilIdle()
            assertEquals(1, sh.g.server.count("PATCH", sh.second))
            sh.g.close()
        }

    /** A test print goes out, and a refusal is said in the web's words. */
    @Test
    fun a_test_print_and_its_refusal() =
        runTest(scheduler) {
            val sh = shelf("owner")
            val vm = sh.vm()
            advanceUntilIdle()
            vm.testPrint(PrinterBodies.PRINTER_ID)
            advanceUntilIdle()
            assertEquals(1, sh.g.server.count("POST", "${sh.printer}/test"))
            assertNull(vm.state.value.error)

            sh.g.server.respond("POST", "${sh.printer}/test", 409, PrinterBodies.refusal("print_queue_full"))
            vm.testPrint(PrinterBodies.PRINTER_ID)
            advanceUntilIdle()
            assertEquals(PrintCopy.QUEUE_FULL, vm.state.value.errorMessage)
            assertTrue(vm.state.value.loaded)
            sh.g.close()
        }

    /** **Add printer** shows the pairing command. */
    @Test
    fun pairing_shows_the_command() =
        runTest(scheduler) {
            val sh = shelf("owner")
            val vm = sh.vm()
            advanceUntilIdle()
            vm.pair()
            advanceUntilIdle()
            val pairing = vm.state.value.pairing!!
            assertEquals(
                "taldro-print pair https://api.test ABCD2345",
                PrintCopy.pairCommand(pairing.apiUrl, pairing.code),
            )
            sh.g.close()
        }
}
