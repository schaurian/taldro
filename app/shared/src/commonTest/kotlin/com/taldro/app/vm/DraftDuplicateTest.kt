package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "You may already have this" on the draft screen (#378), through the real view model, the generated client
 * and the fake API. Virtual time: `advanceUntilIdle()` runs the 500 ms debounce; `runCurrent()` runs only what
 * is due now, which is how "a tag asks without waiting" is exact.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftDuplicateTest {
    private val shot = ByteArray(32) { it.toByte() }
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private class Opened(
        val sh: TestGraph,
        val vm: DraftViewModel,
        val inv: String,
        val drill: String,
        val events: MutableList<DraftEvent>,
    )

    /** The answer `POST …/duplicates` gives: one `name` match on the drill, with **Add** offered. */
    private fun answer(drill: String) =
        buildJsonObject {
            putJsonArray("results") {
                add(
                    buildJsonObject {
                        putJsonArray("matches") {
                            add(
                                buildJsonObject {
                                    put("id", drill)
                                    put("inventory_id", "inv")
                                    put("name", "Bohrmaschine")
                                    put("description", "")
                                    putJsonObject("properties") {}
                                    put("quantity", 1)
                                    putJsonArray("tags") {}
                                    put("child_count", 0)
                                    put("created_at", "2026-10-01T12:00:00Z")
                                    put("updated_at", "2026-10-01T12:00:00Z")
                                    put("parent_id", JsonNull)
                                    put("add_offer", true)
                                    putJsonArray("path") {
                                        add(
                                            buildJsonObject {
                                                put("id", "p1")
                                                put("name", "Garage")
                                            },
                                        )
                                    }
                                    put("signal", "name")
                                },
                            )
                        }
                    },
                )
            }
        }

    /** Signed in, the form open on a photograph, no AI, the fake answering one match on a real item. */
    private suspend fun TestScope.open(status: Int = 200): Opened {
        val sh = TestGraph(scheduler = testScheduler)
        sh.server.setServer(drafts = false)
        sh.server.respond(
            "GET",
            "/me/ai",
            200,
            buildJsonObject {
                put("access", JsonPrimitive("all"))
                put("ai_consent_at", JsonPrimitive(com.taldro.app.fake.CONSENTED_AT))
                put("taste_remaining", JsonNull)
            },
        )
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        val drill = sh.server.addItem(home.id, "Bohrmaschine").id
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond(
            "POST",
            "/inventories/${home.id}/duplicates",
            status,
            if (status ==
                200
            ) {
                answer(drill)
            } else {
                null
            },
        )
        val vm = sh.graph.draftViewModel(parentId = null, compress = { bytes, _, _ -> bytes })
        val events = mutableListOf<DraftEvent>()
        // Unconfined: subscribed before anything is emitted, and run at each emission (`advanceUntilIdle` skips
        // background work, so a standard-dispatched collector would never start).
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
        advanceUntilIdle()
        vm.captured(shot)
        advanceUntilIdle()
        return Opened(sh, vm, home.id, drill, events)
    }

    private fun Opened.asked() = sh.server.count("POST", "/inventories/$inv/duplicates")

    /**
     * **Add 1 to it** is ONE relative PATCH on the existing item and no create.
     * Mutation (MAA1, MUST-RUN): `items.setQuantity(match.id, match.quantity + n)` in `addToDuplicate` -> the
     * body is `{"quantity":2}` and the body assertion fails.
     * Mutation (MAA2, MUST-RUN): `save()` after the add succeeds -> a `POST …/items` is made and the count
     * assertion fails.
     */
    @Test
    fun add_sends_a_delta_and_creates_nothing() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            val row =
                s.vm.state.value.duplicateRows
                    .single()
            assertEquals("You may already have this:", DuplicateCopy.lead(row.signal))
            s.vm.addToDuplicate(row)
            advanceUntilIdle()
            val patch = s.sh.server.lastRequest("PATCH", "/inventories/${s.inv}/items/${s.drill}")
            assertEquals(buildJsonObject { put("quantity_delta", 1) }, patch.body)
            assertEquals(0, s.sh.server.count("POST", "/inventories/${s.inv}/items"))
            assertEquals(listOf<DraftEvent>(DraftEvent.Added(s.drill, 1)), s.events)
            s.sh.close()
        }

    @Test
    fun a_failed_add_keeps_the_form_and_says_so() =
        runTest(dispatcher) {
            val s = open()
            s.sh.server.respond("PATCH", "/inventories/${s.inv}/items/${s.drill}", 503, null)
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            s.vm.addToDuplicate(
                s.vm.state.value.duplicateRows
                    .single(),
            )
            advanceUntilIdle()
            assertEquals(s.drill, s.vm.state.value.dupAddFailed)
            assertEquals("Bohrmaschine", s.vm.state.value.name)
            assertTrue(s.events.isEmpty())
            s.sh.close()
        }

    @Test
    fun a_tag_asks_without_waiting() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setName("Bo")
            advanceUntilIdle()
            assertEquals(0, s.asked(), "two characters and no tag ask nothing")
            val before = testScheduler.currentTime
            s.vm.acceptTag("t-1")
            runCurrent()
            assertEquals(1, s.asked())
            assertEquals(before, testScheduler.currentTime)
            val probe =
                s.sh.server
                    .lastRequest("POST", "/inventories/${s.inv}/duplicates")
                    .body!!
                    .jsonObject["probes"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(JsonArray(listOf(JsonPrimitive("t-1"))), probe["tags"])
            s.sh.close()
        }

    /** Decided question 10: an answer to words the form no longer holds is not drawn. */
    @Test
    fun a_stale_answer_is_dropped() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            assertEquals(1, s.vm.state.value.duplicateRows.size)
            s.vm.setName("Bohrmaschine Akku")
            runCurrent()
            assertEquals(emptyList(), s.vm.state.value.duplicateRows)
            s.sh.close()
        }

    /** The contract's 501, an older server's 404: no row, no notice, no error. */
    @Test
    fun a_failed_ask_is_no_hint() =
        runTest(dispatcher) {
            val s = open(status = 501)
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            assertNull(s.vm.state.value.duplicates)
            assertEquals(emptyList(), s.vm.state.value.duplicateRows)
            assertNull(s.vm.state.value.notice)
            assertNull(s.vm.state.value.error)
            s.sh.close()
        }

    @Test
    fun a_retake_keeps_the_dismissals() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            s.vm.dismissDuplicate(s.drill)
            assertEquals(emptyList(), s.vm.state.value.duplicateRows)
            s.vm.retake()
            s.vm.captured(shot)
            s.vm.setName("Bohrmaschine")
            advanceUntilIdle()
            assertEquals(setOf(s.drill), s.vm.state.value.dismissed)
            assertEquals(emptyList(), s.vm.state.value.duplicateRows)
            s.sh.close()
        }

    /** The item screen's **Undo** is the same relative change, negated (the web's DetailPage test). */
    @Test
    fun undo_sends_the_negative_delta() =
        runTest(dispatcher) {
            val s = open()
            val item = s.sh.graph.itemViewModel(s.drill)
            advanceUntilIdle()
            item.showAdded(2)
            item.showAdded(5) // once per visit: a second call changes nothing
            assertEquals(AddedLine(2), item.state.value.added)
            item.undoAdd()
            advanceUntilIdle()
            val patch = s.sh.server.lastRequest("PATCH", "/inventories/${s.inv}/items/${s.drill}")
            assertEquals(buildJsonObject { put("quantity_delta", -2) }, patch.body)
            assertEquals(
                AddedLine.Phase.UNDONE,
                item.state.value.added
                    ?.phase,
            )
            assertEquals(
                "Bohrmaschine is back as it was",
                item.state.value.added
                    ?.text("Bohrmaschine"),
            )
            s.sh.close()
        }

    @Test
    fun undo_failure_says_so() =
        runTest(dispatcher) {
            val s = open()
            s.sh.server.respond("PATCH", "/inventories/${s.inv}/items/${s.drill}", 503, null)
            val item = s.sh.graph.itemViewModel(s.drill)
            advanceUntilIdle()
            item.showAdded(2)
            item.undoAdd()
            advanceUntilIdle()
            assertEquals(
                AddedLine.Phase.UNDO_FAILED,
                item.state.value.added
                    ?.phase,
            )
            assertEquals(
                "Could not undo. Bohrmaschine keeps the new quantity.",
                item.state.value.added
                    ?.text("Bohrmaschine"),
            )
            s.sh.close()
        }
}
