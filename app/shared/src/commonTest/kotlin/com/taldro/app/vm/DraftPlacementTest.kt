package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * Where the new item goes (#374), through the real view model, the generated client and the fake API. Virtual
 * time: `advanceUntilIdle()` runs the 500 ms debounce, so "nothing was asked" is exact here and not a sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftPlacementTest {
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
        val box: String,
        val shelf: String,
    )

    private fun likes(box: String) =
        buildJsonObject {
            putJsonObject("suggestion") {
                put("rule", "likes")
                put("likes", 7)
                put("of", 8)
                putJsonObject("place") {
                    put("id", box)
                    put("name", "Video cables")
                    put("number", JsonNull)
                    putJsonArray("path") {}
                }
            }
        }

    /** Signed in, the form open on a photograph, no AI (so no draft runs by itself), the fake answering "likes". */
    private suspend fun TestScope.open(parentOf: (shelf: String) -> String?): Opened {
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
        val box = sh.server.addItem(home.id, "Video cables").id
        val shelf = sh.server.addItem(home.id, "Shelf").id
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond("POST", "/inventories/${home.id}/placement", 200, likes(box))
        val vm = sh.graph.draftViewModel(parentId = parentOf(shelf), compress = { bytes, _, _ -> bytes })
        advanceUntilIdle()
        vm.captured(shot)
        advanceUntilIdle()
        return Opened(sh, vm, home.id, box, shelf)
    }

    private fun Opened.asked() = sh.server.count("POST", "/inventories/$inv/placement")

    private fun Opened.createdIn(): String? =
        sh.server
            .lastRequest("POST", "/inventories/$inv/items")
            .body!!
            .jsonObject["parent_id"]
            ?.jsonPrimitive
            ?.content

    /** The owner's ruling: pre-filled, and saving untouched files the item there. */
    @Test
    fun saving_untouched_files_the_item_where_its_likes_live() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            assertEquals("Video cables", s.vm.state.value.placeName)
            assertEquals("7 of the 8 things most like this are in it", s.vm.state.value.placeReason)
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.box, s.createdIn())
            s.sh.close()
        }

    /**
     * Opened from inside a place, the place is the person's: nothing is asked and nothing replaces it.
     * Mutation (MA1, MUST-RUN): `placePinned = false` in the view model's first state -> the words are asked
     * about, the suggestion lands, and `assertEquals(0, s.asked())` fails (then the parent would too). Both
     * the asking and the applying read `placePinned` and nothing else.
     */
    @Test
    fun the_place_the_screen_opened_with_is_never_replaced() =
        runTest(dispatcher) {
            val s = open { shelf -> shelf }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(0, s.asked())
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.shelf, s.createdIn())
            s.sh.close()
        }

    /**
     * Mutation (MA2, MUST-RUN): `withChosenPlace` keeps `placePinned = placePinned` -> the next words are
     * asked about, the box comes back, and the parentId assertion after the second `setName` fails. Nothing
     * but `withChosenPlace` pins an open place.
     */
    @Test
    fun a_place_picked_in_the_form_is_never_replaced() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.parentId)
            s.vm.openPlacePicker()
            advanceUntilIdle()
            s.vm.pickPlace(PlacePick(s.shelf, "Shelf"))
            s.vm.confirmPlace()
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.shelf, s.vm.state.value.parentId)
            assertEquals(1, s.asked())
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.shelf, s.createdIn())
            s.sh.close()
        }

    /**
     * A property is words about the thing too: editing one asks again, and the properties ride in the body.
     * Mutation: drop `placeChanged()` from `editRow` -> the second ask never happens and `assertEquals(2, …)`
     * fails.
     */
    @Test
    fun a_property_edit_asks_again_with_the_properties() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            s.vm.addProperty()
            s.vm.setPropertyKey(0, "brand")
            s.vm.setPropertyValue(0, "Belkin")
            advanceUntilIdle()
            assertEquals(2, s.asked())
            val body =
                s.sh.server
                    .lastRequest("POST", "/inventories/${s.inv}/placement")
                    .body!!
                    .jsonObject
            assertEquals("Belkin", body["properties"]!!.jsonObject["brand"]!!.jsonPrimitive.content)
            s.sh.close()
        }

    /**
     * Parity #8: a FAILED ask after a suggestion is Top level with no reason line, never the stale box.
     * MUTATION (MP2): the `is ApiResult.Err` branch in `DraftViewModel`'s placement collector does nothing ->
     * the box from "HDMI cable" stays and `assertNull(parentId)` fails.
     */
    @Test
    fun a_failed_ask_falls_back_to_top_level() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.parentId)
            s.sh.server.respond(
                "POST",
                "/inventories/${s.inv}/placement",
                404,
                Json.parseToJsonElement("""{"error":{"code":"not_found","message":"Not found","request_id":"r"}}"""),
            )
            s.vm.setName("Drill bits")
            advanceUntilIdle()
            assertEquals(2, s.asked())
            assertNull(s.vm.state.value.parentId)
            assertNull(s.vm.state.value.placeName)
            assertNull(s.vm.state.value.placeReason)
            s.sh.close()
        }

    /** Mutation (MA4): `retake` builds a state without the place fields -> `placePinned` is false. */
    @Test
    fun a_retake_keeps_the_place() =
        runTest(dispatcher) {
            val s = open { shelf -> shelf }
            s.vm.retake()
            assertEquals(s.shelf, s.vm.state.value.parentId)
            assertTrue(s.vm.state.value.placePinned)
            assertTrue(s.vm.state.value.placeFixed)
            s.sh.close()
        }

    /** The picker opens on the top level and searches as the person types. */
    @Test
    fun the_picker_lists_the_top_level_then_searches() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.openPlacePicker()
            advanceUntilIdle()
            val names =
                s.vm.state.value.placePicker!!
                    .rows
                    .map { it.name }
            assertTrue("Video cables" in names && "Shelf" in names, "top level rows: $names")
            s.vm.setPlaceQuery("Shelf")
            advanceUntilIdle()
            assertEquals(
                listOf("Shelf"),
                s.vm.state.value.placePicker!!
                    .rows
                    .map { it.name },
            )
            s.vm.closePlacePicker()
            assertEquals(null, s.vm.state.value.placePicker)
            s.sh.close()
        }
}
