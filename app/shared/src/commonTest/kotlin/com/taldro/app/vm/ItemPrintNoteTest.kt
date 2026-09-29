package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.print.PrintNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The note on the item after a print (#420, decided question 24). */
class ItemPrintNoteTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** Mutation (MA7): `printAgain` sends nothing -> the count stays 1. */
    @Test
    fun a_failed_job_offers_print_again() =
        runTest(scheduler) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.itemA.id
            val inv = s.inventory.id
            g.server.respond("GET", "inventories/$inv/printers", 200, PrinterBodies.view(true))
            g.server.respond("POST", "inventories/$inv/items/$item/print", 202, PrinterBodies.queued())
            g.server.respond(
                "GET",
                "inventories/$inv/print-jobs/${PrinterBodies.JOB_ID}",
                200,
                PrinterBodies.job("failed", "media-empty"),
            )
            g.graph.autoPrint.refresh()
            g.graph.autoPrint.afterCreate(item)
            val vm = g.graph.itemViewModel(item)
            advanceTimeBy(6_000)
            val note = vm.printNote.value
            assertIs<PrintNote.Failed>(note)
            assertEquals("Label not printed: out of labels", note.text)
            vm.printAgain()
            advanceUntilIdle()
            assertEquals(2, g.server.count("POST", "inventories/$inv/items/$item/print"))
            g.close()
        }

    /**
     * A refused print says why on the item.
     * Mutation: drop the `ApiResult.Err` branch of `AutoPrint.send` -> no note.
     */
    @Test
    fun a_refused_print_says_why() =
        runTest(scheduler) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.itemA.id
            val inv = s.inventory.id
            g.server.respond("GET", "inventories/$inv/printers", 200, PrinterBodies.view(true))
            g.server.respond(
                "POST",
                "inventories/$inv/items/$item/print",
                409,
                PrinterBodies.refusal("print_queue_full"),
            )
            g.graph.autoPrint.refresh()
            g.graph.autoPrint.afterCreate(item)
            val vm = g.graph.itemViewModel(item)
            advanceTimeBy(1_000)
            val note = vm.printNote.value
            assertIs<PrintNote.Failed>(note)
            assertEquals(
                "500 labels are already waiting for this printer. Cancel some, or bring the printer back online.",
                note.text,
            )
            g.close()
        }
}
