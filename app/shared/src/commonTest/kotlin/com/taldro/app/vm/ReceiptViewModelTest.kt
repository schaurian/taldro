package com.taldro.app.vm

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ReceiptInputs
import com.taldro.app.api.generated.models.ReceiptPhotoMode
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.Role
import com.taldro.app.auth.SessionNotice
import com.taldro.app.fake.ReceiptBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.net.TaldroClient
import com.taldro.app.ui.screens.noticeText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The receipt screen's view model over the fake API (#377): the read is one `ai/receipt` call with the client's
 * AI deadline, Save runs `planSave`'s steps in order, the review is cached until it is saved, and the refusals the
 * API can answer each say their own sentence.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val pdf = "%PDF-1.4 a receipt".encodeToByteArray()

    private suspend fun TestScope.ready(sh: TestGraph): ReceiptViewModel {
        sh.server.setServer(receipts = true)
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        sh.graph.capabilities.refresh()
        advanceUntilIdle()
        val vm = sh.graph.receiptViewModel(itemId = null, parentId = null, shared = null, compress = { b, _, _ -> b })
        advanceUntilIdle()
        return vm
    }

    private fun inv(sh: TestGraph) = "/inventories/${sh.active.id}"

    private suspend fun TestScope.readGerman(
        sh: TestGraph,
        vm: ReceiptViewModel,
    ) {
        sh.server.respond("POST", "${inv(sh)}/ai/receipt", 200, ReceiptBodies.answerJson())
        vm.picked(pdf)
        advanceUntilIdle()
        vm.read()
        advanceUntilIdle()
    }

    /** One read: the PDF goes as base64 with its kind, under the client's long AI deadline, and the review opens. */
    @Test
    fun a_pdf_is_read_once_with_the_ai_deadline() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            assertEquals(listOf("application/pdf"), vm.state.value.pickTypes, "photo is off on this server")
            readGerman(sh, vm)
            val sent = sh.server.lastRequest("POST", "${inv(sh)}/ai/receipt")
            assertEquals(
                "pdf",
                sent.body!!
                    .jsonObject["source"]!!
                    .jsonObject["kind"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(TaldroClient.AI_TIMEOUT_MS, sent.requestTimeoutMillis)
            assertEquals(1, sh.server.count("POST", "${inv(sh)}/ai/receipt"))
            assertEquals(ReceiptPhase.Review, vm.state.value.phase)
            assertEquals(2, vm.state.value.unsaved)
            sh.close()
        }

    /**
     * Keep on: the document goes up FIRST and once, and both purchases carry its id; the new item gets its
     * quantity and its unit price; the attached one is a PATCH of its purchase. Done empties the cache.
     */
    @Test
    fun keep_on_uploads_first_and_every_purchase_carries_its_id() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            val dup = sh.server.addItem(sh.active.id!!, "Bohrmaschine")
            sh.server.respond("POST", "${inv(sh)}/receipts", 201, ReceiptBodies.receiptJson("rcpt-9"))
            val lines =
                ReceiptBodies.germanLines().mapIndexed { i, l ->
                    if (i == 1) l.copy(duplicate = ReceiptBodies.DUP.copy(id = dup.id)) else l
                }
            sh.server.respond(
                "POST",
                "${inv(sh)}/ai/receipt",
                200,
                ReceiptBodies.answerJson(ReceiptBodies.answer(lines)),
            )
            vm.picked(pdf)
            advanceUntilIdle()
            vm.read()
            advanceUntilIdle()
            assertTrue(sh.receiptFiles.files.isNotEmpty(), "the review waits in the cache")
            val events = mutableListOf<ReceiptEvent>()
            val collecting = launchCollect(vm, events)
            vm.save()
            advanceUntilIdle()
            val calls = sh.server.calls().filter { it.startsWith("POST") || it.startsWith("PATCH") }
            assertEquals(
                listOf("POST ${inv(sh)}/receipts", "POST ${inv(sh)}/items", "PATCH ${inv(sh)}/items/${dup.id}"),
                calls.filterNot { it.endsWith("/ai/receipt") },
            )
            val created =
                sh.server
                    .lastRequest("POST", "${inv(sh)}/items")
                    .body!!
                    .jsonObject
            assertEquals("rcpt-9", created["purchase"]!!.jsonObject["receipt_id"]!!.jsonPrimitive.content)
            assertEquals("8999", created["purchase"]!!.jsonObject["price_minor"]!!.jsonPrimitive.content)
            val patched =
                sh.server
                    .lastRequest("PATCH", "${inv(sh)}/items/${dup.id}")
                    .body!!
                    .jsonObject
            assertEquals("rcpt-9", patched["purchase"]!!.jsonObject["receipt_id"]!!.jsonPrimitive.content)
            assertEquals(0, vm.state.value.unsaved)
            assertTrue(sh.receiptFiles.files.isEmpty(), "saved: the cache is empty")
            assertIs<ReceiptEvent.Done>(events.single())
            collecting.cancel()
            sh.close()
        }

    /** Keep off: no `POST receipts` at all, and no purchase names a receipt. */
    @Test
    fun keep_off_sends_no_document() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            readGerman(sh, vm)
            vm.setAttach(1, false)
            vm.setKeep(false)
            vm.save()
            advanceUntilIdle()
            assertEquals(0, sh.server.count("POST", "${inv(sh)}/receipts"))
            assertEquals(2, sh.server.count("POST", "${inv(sh)}/items"))
            val created =
                sh.server
                    .lastRequest("POST", "${inv(sh)}/items")
                    .body!!
                    .jsonObject
            assertNull(created["purchase"]!!.jsonObject["receipt_id"])
            sh.close()
        }

    /** The demo's item cap stops the rest: the first refusal is the last request, and the rows say so. */
    @Test
    fun the_item_limit_stops_the_save() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            readGerman(sh, vm)
            vm.setAttach(1, false)
            vm.setKeep(false)
            sh.server.fail(
                "POST",
                "${inv(sh)}/items",
                403,
                "forbidden",
                details =
                    buildJsonObject {
                        put("reason", JsonPrimitive("demo_item_limit"))
                        put("limit", JsonPrimitive(60))
                        put("used", JsonPrimitive(60))
                    },
            )
            vm.save()
            advanceUntilIdle()
            assertEquals(1, sh.server.count("POST", "${inv(sh)}/items"))
            assertTrue(vm.state.value.stoppedByLimit)
            assertEquals(
                Saved.Failed(RECEIPT_LIMIT_ERROR),
                vm.state.value.review!!
                    .rows[1]
                    .saved,
            )
            sh.close()
        }

    /** `422 receipt_no_text`: back to choosing, with "photograph it" -- not the failed-read state. */
    @Test
    fun a_scanned_pdf_says_photograph_it() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            sh.server.fail("POST", "${inv(sh)}/ai/receipt", 422, "receipt_no_text")
            vm.picked(pdf)
            advanceUntilIdle()
            vm.read()
            advanceUntilIdle()
            assertEquals(ReceiptPhase.Choose, vm.state.value.phase)
            assertTrue(vm.state.value.noText)
            sh.close()
        }

    /** `502`: the failed state, with Try again (AI) and Add by hand. */
    @Test
    fun a_502_offers_try_again_and_add_by_hand() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            sh.server.fail("POST", "${inv(sh)}/ai/receipt", 502, "bad_gateway")
            vm.picked(pdf)
            advanceUntilIdle()
            vm.read()
            advanceUntilIdle()
            assertEquals(ReceiptPhase.Failed, vm.state.value.phase)
            sh.close()
        }

    /** Leaving with unsaved rows asks; Discard empties the cache and leaves. */
    @Test
    fun leaving_with_unsaved_rows_asks_and_discard_empties_the_cache() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            readGerman(sh, vm)
            vm.leave()
            assertTrue(vm.state.value.askDiscard)
            val events = mutableListOf<ReceiptEvent>()
            val collecting = launchCollect(vm, events)
            vm.discard()
            advanceUntilIdle()
            assertEquals(listOf<ReceiptEvent>(ReceiptEvent.Leave), events)
            assertTrue(sh.receiptFiles.files.isEmpty())
            collecting.cancel()
            sh.close()
        }

    /** A review left behind comes back when the screen opens again for that inventory. */
    @Test
    fun a_cached_review_is_restored() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            readGerman(sh, vm)
            vm.setShop("Baumarkt Süd")
            advanceUntilIdle()
            val again =
                sh.graph.receiptViewModel(itemId = null, parentId = null, shared = null, compress = {
                    b,
                    _,
                    _,
                    ->
                    b
                })
            advanceUntilIdle()
            assertEquals(ReceiptPhase.Review, again.state.value.phase)
            assertEquals(
                "Baumarkt Süd",
                again.state.value.review!!
                    .header.shop,
            )
            assertEquals(
                ReceiptSource.Kind.PDF,
                again.state.value.review!!
                    .source.kind,
            )
            assertFalse(
                again.state.value.review!!
                    .source.base64
                    .isNullOrEmpty(),
                "Keep on: the document came back too",
            )
            sh.close()
        }

    /** The share target: text over the limit and a file that is no receipt are refused on the phone. */
    @Test
    fun a_share_over_the_limits_is_refused_locally() =
        runTest(dispatcher) {
            val id: suspend (ByteArray, Int, Int) -> ByteArray = { b, _, _ -> b }
            assertEquals(
                SharedReceipt.Refused(ShareRefusal.TOO_LONG),
                sharedReceipt(null, "x".repeat(ReceiptLimits.TEXT_MAX_CHARS + 1), id),
            )
            assertEquals(
                SharedReceipt.Refused(ShareRefusal.WRONG_FILE),
                sharedReceipt("PK zip".encodeToByteArray(), null, id),
            )
            assertEquals(SharedReceipt.Refused(ShareRefusal.UNREADABLE), sharedReceipt(null, "  ", id))
            assertEquals(
                SharedReceipt.Refused(ShareRefusal.TOO_LARGE),
                sharedReceipt("%PDF-".encodeToByteArray() + ByteArray(ReceiptLimits.DOCUMENT_MAX_BYTES), null, id),
            )
            val text = assertIs<SharedReceipt.Ready>(sharedReceipt(null, "Bestellung 4711", id))
            assertEquals(ReceiptSource.Kind.TEXT, text.source.kind)
            val image = assertIs<SharedReceipt.Ready>(sharedReceipt(byteArrayOf(-1, -40, -1, 0), null, id))
            assertEquals(ReceiptSource.Kind.IMAGE, image.source.kind)
            assertEquals(
                ReceiptSource.Kind.PDF,
                assertIs<SharedReceipt.Ready>(sharedReceipt(pdf, null, id)).source.kind,
            )
        }

    /** Two writable inventories ask which, the last used preselected; one opens it; none, or no receipts, refuse. */
    @Test
    fun the_share_target_asks_which_inventory_with_two() {
        val inputs = ReceiptInputs(maxLines = 40, pdf = true, photo = ReceiptPhotoMode.OFF, text = true)
        val text = SharedReceipt.Ready(ReceiptSource(kind = ReceiptSource.Kind.TEXT, text = "x"))
        val a = summary("a", Role.OWNER)
        val b = summary("b", Role.EDITOR)
        val v = summary("v", Role.VIEWER)
        assertEquals(ShareDecision.Pick(listOf(a, b), "b"), routeShare(text, true, inputs, listOf(a, b, v), "b"))
        assertEquals(ShareDecision.Pick(listOf(a, b), "a"), routeShare(text, true, inputs, listOf(a, b, v), "v"))
        assertEquals(ShareDecision.Open("a"), routeShare(text, true, inputs, listOf(a, v), "v"))
        assertEquals(ShareDecision.Refuse(ShareRefusal.NO_INVENTORY), routeShare(text, true, inputs, listOf(v), "v"))
        assertEquals(ShareDecision.Refuse(ShareRefusal.UNAVAILABLE), routeShare(text, false, inputs, listOf(a), "a"))
        val photo = SharedReceipt.Ready(ReceiptSource(kind = ReceiptSource.Kind.IMAGE, base64 = "AA=="))
        assertEquals(
            ShareDecision.Refuse(ShareRefusal.KIND_UNAVAILABLE),
            routeShare(photo, true, inputs, listOf(a), "a"),
            "photo is off here",
        )
        val tooLarge = SharedReceipt.Refused(ShareRefusal.TOO_LARGE)
        assertEquals(ShareDecision.Refuse(ShareRefusal.TOO_LARGE), routeShare(tooLarge, true, inputs, listOf(a), "a"))
        assertEquals(ShareDecision.Refuse(ShareRefusal.TOO_LARGE), routeShare(tooLarge, false, inputs, listOf(), "a"))
    }

    /**
     * A refused share says why on Home, in the web table's sentence -- not the generic "No receipt read this time."
     * Mutation: `noticeText` maps every `ReceiptRefused` to `ReceiptCopy.FAILED` -> red on the first line.
     */
    @Test
    fun a_refused_share_says_why() {
        val said = { why: ShareRefusal -> noticeText(SessionNotice.ReceiptRefused(why)) }
        assertEquals("This file is too large to read.", said(ShareRefusal.TOO_LARGE))
        assertEquals("This text is too long to read.", said(ShareRefusal.TOO_LONG))
        assertEquals("Receipts aren't available on this server.", said(ShareRefusal.UNAVAILABLE))
        assertEquals("This server doesn't read this kind of receipt.", said(ShareRefusal.KIND_UNAVAILABLE))
        assertEquals("There is no inventory you can add to.", said(ShareRefusal.NO_INVENTORY))
        assertEquals("Only a photo, a PDF or text can be read as a receipt.", said(ShareRefusal.WRONG_FILE))
        assertEquals("No receipt read this time.", said(ShareRefusal.UNREADABLE))
    }

    private fun summary(
        id: String,
        role: Role,
    ) = InventorySummary(
        createdAt = Instant.parse("2026-10-01T00:00:00Z"),
        id = id,
        itemCount = 0,
        name = id,
        role = role,
        updatedAt = Instant.parse("2026-10-01T00:00:00Z"),
    )
}

private fun CoroutineScope.launchCollect(
    vm: ReceiptViewModel,
    into: MutableList<ReceiptEvent>,
) = launch(start = CoroutineStart.UNDISPATCHED) { vm.events.collect { into += it } }
