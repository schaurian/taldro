package com.taldro.app.vm

import com.taldro.app.fake.ReceiptBodies
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The item's Purchase section (#377, Task 22) over the fake API. */
@OptIn(ExperimentalCoroutinesApi::class)
class ItemPurchaseTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /**
     * **Attach receipt** stores the document and points the purchase at it -- and makes no `ai/` call: it is free
     * on every plan. Mutation: route the attach through `ReceiptRepository.read` -> the `ai/receipt` count is 1.
     */
    @Test
    fun attach_makes_no_ai_call() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            val item = sh.server.addItem(home.id, "Akkuschrauber")
            sh.server.respond(
                "POST",
                "/inventories/${home.id}/receipts",
                201,
                ReceiptBodies.receiptJson("rcpt-2", home.id),
            )
            val vm = sh.graph.itemViewModel(item.id)
            advanceUntilIdle()
            vm.attachReceipt("%PDF-1.4 receipt".encodeToByteArray())
            advanceUntilIdle()
            assertEquals(0, sh.server.count("POST", "/inventories/${home.id}/ai/receipt"))
            assertEquals(1, sh.server.count("POST", "/inventories/${home.id}/receipts"))
            val patched =
                sh.server
                    .lastRequest("PATCH", "/inventories/${home.id}/items/${item.id}")
                    .body!!
                    .jsonObject
            assertEquals("rcpt-2", patched["purchase"]!!.jsonObject["receipt_id"]!!.jsonPrimitive.content)
            sh.close()
        }

    /** **Remove purchase details** is `purchase: null` on the wire -- an absent field would leave it. */
    @Test
    fun remove_sends_an_explicit_null() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val owner = sh.server.addUser("owner@taldro.test")
            val home = sh.server.addInventory("Home", owner)
            sh.graph.baseUrl.set("https://api.example")
            sh.signedIn(owner, home.id)
            val item = sh.server.addItem(home.id, "Akkuschrauber")
            val vm = sh.graph.itemViewModel(item.id)
            advanceUntilIdle()
            vm.savePurchase(null)
            advanceUntilIdle()
            val patched =
                sh.server
                    .lastRequest("PATCH", "/inventories/${home.id}/items/${item.id}")
                    .body!!
                    .jsonObject
            assertEquals(JsonNull, patched["purchase"])
            sh.close()
        }
}
