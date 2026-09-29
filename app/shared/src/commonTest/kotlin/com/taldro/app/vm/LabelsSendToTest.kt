package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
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
}
