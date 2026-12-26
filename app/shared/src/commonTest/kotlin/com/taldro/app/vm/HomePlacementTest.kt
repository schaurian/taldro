package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.ui.screens.addLabel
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

/**
 * #374 on Home's create panel: the draft form's placement rule, through the real view model, the generated
 * client and the fake API. Virtual time, so the 500 ms debounce is exact and "nothing was asked" is not a sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomePlacementTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private class Opened(
        val sh: TestGraph,
        val vm: HomeViewModel,
        val inv: String,
        val box: String,
    ) {
        fun asked() = sh.server.count("POST", "/inventories/$inv/placement")

        fun createdIn(): String? =
            sh.server
                .lastRequest("POST", "/inventories/$inv/items")
                .body!!
                .jsonObject["parent_id"]
                ?.jsonPrimitive
                ?.takeUnless { it is JsonNull }
                ?.content
    }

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

    /** Signed in as the owner, Home's create panel open, the fake answering "likes" for every placement ask. */
    private suspend fun TestScope.open(): Opened {
        val sh = TestGraph(scheduler = testScheduler)
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        val box = sh.server.addItem(home.id, "Video cables").id
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond("POST", "/inventories/${home.id}/placement", 200, likes(box))
        val vm = sh.graph.homeViewModel()
        advanceUntilIdle()
        vm.toggleCreate()
        return Opened(sh, vm, home.id, box)
    }

    /**
     * The panel shows where its likes live and **Add** files the item there.
     * Mutation: `parentId = null` in `HomeViewModel.create`'s body (the panel's old top-level-only create) ->
     * the name line still says "Video cables" but `assertEquals(s.box, s.createdIn())` fails.
     */
    @Test
    fun adding_untouched_files_the_item_where_its_likes_live() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            assertEquals("Video cables", s.vm.state.value.placeName)
            assertEquals("7 of the 8 things most like this are in it", s.vm.state.value.placeReason)
            // App sweep 2: the button the person taps says where the untouched suggestion files the item.
            assertEquals("Add to Video cables", addLabel(s.vm.state.value.placeName))
            s.vm.create()
            advanceUntilIdle()
            assertEquals(s.box, s.createdIn())
            s.sh.close()
        }

    /**
     * The person's pick is final: **Top level** chosen in the picker survives the next words.
     * Mutation (MA2): `placePinned = false` in `confirmPlace` -> the next name is asked about, the box comes
     * back, and `assertNull(s.vm.state.value.createParentId)` fails.
     */
    @Test
    fun a_place_the_person_picked_is_never_replaced() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.createParentId)
            s.vm.openPlacePicker()
            advanceUntilIdle()
            s.vm.pickPlace(PlacePick(null, PlaceCopy.TOP))
            s.vm.confirmPlace()
            s.vm.setCreateName("HDMI cable, long")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            assertNull(s.vm.state.value.createParentId)
            s.vm.create()
            advanceUntilIdle()
            assertNull(s.createdIn())
            s.sh.close()
        }

    /**
     * Cancel forgets the suggestion: the next panel starts at the top level and asks afresh.
     * Mutation: drop `createParentId = null` from `closedCreate` -> the reopened panel still holds the box and
     * `assertNull(s.vm.state.value.createParentId)` fails.
     */
    @Test
    fun cancel_forgets_the_place() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.createParentId)
            s.vm.toggleCreate()
            s.vm.toggleCreate()
            advanceUntilIdle()
            assertNull(s.vm.state.value.createParentId)
            assertNull(s.vm.state.value.placeName)
            s.sh.close()
        }

    /**
     * Parity #8: a FAILED ask after a suggestion is Top level with no reason line, never the stale box.
     * MUTATION (MP1): the `is ApiResult.Err` branch in `HomeViewModel`'s placement collector does nothing -> the
     * box from "HDMI cable" stays and `assertNull(createParentId)` fails.
     */
    @Test
    fun a_failed_ask_falls_back_to_top_level() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.createParentId)
            s.sh.server.respond(
                "POST",
                "/inventories/${s.inv}/placement",
                404,
                Json.parseToJsonElement("""{"error":{"code":"not_found","message":"Not found","request_id":"r"}}"""),
            )
            s.vm.setCreateName("Drill bits")
            advanceUntilIdle()
            assertEquals(2, s.asked())
            assertNull(s.vm.state.value.createParentId)
            assertNull(s.vm.state.value.placeName)
            assertNull(s.vm.state.value.placeReason)
            s.sh.close()
        }
}
