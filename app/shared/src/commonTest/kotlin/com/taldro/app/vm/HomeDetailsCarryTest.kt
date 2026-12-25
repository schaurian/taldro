package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.ui.nav.carriedPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * App sweep 2, #1 (HIGH): **Add details** on Home's panel handed the panel's SUGGESTED place to the form as a
 * fixed `parentId`, so the form hid its place row and the item was filed into a box the person never chose --
 * the suggestion's **Goes in** line was scrolled out of the thumb bar's sight. Now only a picked place is pinned,
 * and the form shows whatever was carried, with **Change**.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeDetailsCarryTest {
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

    private suspend fun TestScope.open(): Opened {
        val sh = TestGraph(scheduler = testScheduler)
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        val box = sh.server.addItem(home.id, "Video cables").id
        val shelf = sh.server.addItem(home.id, "Shelf").id
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond("POST", "/inventories/${home.id}/placement", 200, likes(box))
        val vm = sh.graph.homeViewModel()
        advanceUntilIdle()
        vm.toggleCreate()
        return Opened(sh, vm, home.id, box, shelf)
    }

    private fun Opened.form(): DraftViewModel {
        val route = vm.state.value.detailsRoute()
        return sh.graph.draftViewModel(
            route.parentId,
            manual = route.manual,
            name = route.name,
            carried = route.carriedPlace,
            compress = { bytes, _, _ -> bytes },
        )
    }

    /**
     * Mutation (MUST-RUN, data): `parentId = createParentId` in `HomeUiState.detailsRoute` (the old hand-over)
     * -> `assertNull(route.parentId)` fails, and the form opens with `placeFixed`, its row hidden.
     * Mutation (MUST-RUN): `placePinned = carried.pinned || true` in `withCarried` -> `assertFalse(st.placePinned)`
     * fails: a suggestion would again be a choice nobody made.
     */
    @Test
    fun a_suggested_place_reaches_the_form_visible_changeable_and_unpinned() =
        runTest(dispatcher) {
            val s = open()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.createParentId)
            assertFalse(s.vm.state.value.placePinned)

            val route =
                s.vm.state.value
                    .detailsRoute()
            assertNull(route.parentId, "a suggestion is never the route's fixed parent")
            assertEquals(s.box, route.placeId)
            assertFalse(route.placePinned)

            val form = s.form()
            advanceUntilIdle()
            val st = form.state.value
            assertFalse(st.placeFixed, "the place row is drawn, with Change")
            assertFalse(st.placePinned, "a suggestion stays a suggestion")
            assertEquals("Video cables", st.placeName)
            assertEquals(s.box, st.parentId)
            assertEquals("HDMI cable", st.name)
            s.sh.close()
        }

    /**
     * A place the person picked on the panel arrives pinned -- and still visible -- and the form asks nothing.
     * Mutation: `placePinned = false` in `detailsRoute` -> the form asks about the name, the suggestion replaces
     * the shelf, and `assertEquals(s.shelf, st.parentId)` fails.
     */
    @Test
    fun a_picked_place_reaches_the_form_pinned_and_still_visible() =
        runTest(dispatcher) {
            val s = open()
            s.vm.openPlacePicker()
            advanceUntilIdle()
            s.vm.pickPlace(PlacePick(s.shelf, "Shelf"))
            s.vm.confirmPlace()
            s.vm.setCreateName("HDMI cable")
            advanceUntilIdle()
            val asked = s.sh.server.count("POST", "/inventories/${s.inv}/placement")

            val form = s.form()
            advanceUntilIdle()
            val st = form.state.value
            assertTrue(st.placePinned)
            assertFalse(st.placeFixed, "picked is not 'opened inside': the row is drawn, Change included")
            assertEquals(s.shelf, st.parentId)
            assertEquals("Shelf", st.placeName)
            assertEquals(asked, s.sh.server.count("POST", "/inventories/${s.inv}/placement"))
            s.sh.close()
        }

    /** A Place screen's **New item here** is untouched: `parentId` given is still fixed and hidden. */
    @Test
    fun a_form_opened_inside_a_place_still_fixes_it() =
        runTest(dispatcher) {
            val s = open()
            val form =
                s.sh.graph.draftViewModel(
                    s.shelf,
                    manual = true,
                    carried = null,
                    compress = { bytes, _, _ -> bytes },
                )
            advanceUntilIdle()
            assertTrue(form.state.value.placeFixed)
            assertEquals(s.shelf, form.state.value.parentId)
            s.sh.close()
        }
}
