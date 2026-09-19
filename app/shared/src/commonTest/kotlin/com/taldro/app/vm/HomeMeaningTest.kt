package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.ui.components.LocateLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Also matching by meaning": the second section under Home's word matches.
 *
 * `GET …/search` is NOT an AI route -- no provider, no billing, no allowance -- but it exists only on a server
 * that computes embeddings, which is what `ai.smart_search` says and what every case here turns on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeMeaningTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** A `SearchHit`: an `ItemDto` flattened, plus the three fields the contract adds. */
    private fun hit(
        id: String,
        name: String,
        inv: String,
        matched: String,
        path: List<Pair<String, String>> = emptyList(),
    ) = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("inventory_id", JsonPrimitive(inv))
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(""))
        put("child_count", JsonPrimitive(0))
        put("quantity", JsonPrimitive(1))
        put("properties", buildJsonObject { })
        putJsonArray("tags") { }
        put("created_at", JsonPrimitive("2026-09-18T10:00:00Z"))
        put("updated_at", JsonPrimitive("2026-09-18T10:00:00Z"))
        putJsonArray("path") {
            path.forEach { (pid, pname) ->
                add(
                    buildJsonObject {
                        put("id", JsonPrimitive(pid))
                        put("name", JsonPrimitive(pname))
                    },
                )
            }
        }
        put("score", JsonPrimitive(0.9))
        put("matched", JsonPrimitive(matched))
    }

    private fun results(vararg hits: JsonObject) = buildJsonObject { putJsonArray("hits") { hits.forEach { add(it) } } }

    private suspend fun rig(
        smartSearch: Boolean,
        scheduler: TestCoroutineScheduler,
    ): Triple<TestGraph, String, HomeViewModel> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(smartSearch = smartSearch))
        g.signedIn(user, seeded.inventory.id)
        g.graph.capabilities.refresh(force = true)
        return Triple(g, seeded.inventory.id, g.graph.homeViewModel())
    }

    /**
     * MUST-RUN MUTATION MA2. No `ai.smart_search`, no section AND no request. The request half matters as much
     * as the drawing half: a server without embeddings answers `501 not_implemented` here, and a client that
     * asked anyway would fire one per settled search term for ever.
     * Mutation: drop `if (!capability.smartSearch) return` from `searchByMeaning` -> the path assertion fails.
     */
    @Test
    fun draws_no_by_meaning_section_and_makes_no_search_request_on_a_server_without_it() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = false, scheduler = testScheduler)
            advanceUntilIdle()
            vm.setQuery("drill")
            advanceUntilIdle()
            assertFalse(vm.state.value.smartSearch)
            assertFalse(vm.state.value.showsMeaning)
            assertEquals(emptyList(), vm.state.value.meaningRows)
            assertTrue(g.server.requests.none { it.path == "/inventories/$inv/search" })
            g.close()
        }

    /**
     * With it, a settled term fetches one page of hits and the section holds the ones the words did not find.
     * The locate line comes from the HIT's own path -- root first -- so a meaning row says where the thing is
     * without waiting for the tag index to page, and is never a skeleton.
     * Mutation: build the locate line from the index instead -> the `Chain` assertion fails under
     * `forceNoIndex`, which every test here runs with.
     */
    @Test
    fun a_settled_term_draws_the_hits_the_words_did_not_find_with_their_places() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(
                    hit(
                        "i-9",
                        "Cordless drill",
                        inv,
                        "meaning",
                        listOf("p-1" to "Cellar", "p-2" to "Red box"),
                    ),
                ),
            )
            vm.setQuery("something to make holes in a wall")
            advanceUntilIdle()
            val rows = vm.state.value.meaningRows
            assertEquals(listOf("i-9"), rows.map { it.item.id })
            assertEquals(LocateLine.Chain("Cellar › Red box"), rows.single().locate)
            assertTrue(vm.state.value.showsMeaning)
            g.close()
        }

    /**
     * An item is never in both lists. The server labels an item found BOTH ways `word`, so a `word` hit here
     * is one the grid above has or will have; and anything already on screen is dropped by id. Without either
     * filter the same item would carry `Tags.browseRow(id)` twice and every Maestro tap on it would be
     * ambiguous rather than merely ugly.
     * Mutation: keep every hit -> the row count is 3.
     */
    @Test
    fun an_item_is_never_in_both_lists() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            // The word listing finds one item; the search answers with that one, a `word` one, and a new one.
            val existing = g.server.addItem(inv, name = "drill bits")
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(
                    hit(existing.id, "drill bits", inv, "meaning"),
                    hit("i-8", "Hammer", inv, "word"),
                    hit("i-9", "Cordless drill", inv, "meaning"),
                ),
            )
            vm.setQuery("drill")
            advanceUntilIdle()
            assertEquals(
                listOf("i-9"),
                vm.state.value.meaningRows
                    .map { it.item.id },
            )
            g.close()
        }

    /**
     * A blank term is not a search. Clearing the box takes the section with it and asks nothing.
     * Mutation: drop the blank guard -> a request is recorded for the empty term.
     */
    @Test
    fun clearing_the_box_takes_the_section_with_it() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(hit("i-9", "Drill", inv, "meaning")),
            )
            vm.setQuery("drill")
            advanceUntilIdle()
            assertTrue(
                vm.state.value.meaningRows
                    .isNotEmpty(),
            )
            val before = g.server.requests.count { it.path == "/inventories/$inv/search" }
            vm.setQuery("")
            advanceUntilIdle()
            assertEquals(emptyList(), vm.state.value.meaningRows)
            assertFalse(vm.state.value.showsMeaning)
            assertEquals(before, g.server.requests.count { it.path == "/inventories/$inv/search" })
            g.close()
        }

    /**
     * A search that failed says ONE line where the section would be, and does not touch the word matches: the
     * list above is a different request that worked, and blanking it because a second one failed would be the
     * feature taking the screen down with it. `501 not_implemented` is the case that actually happens --
     * between the API lane's contract PR and its implementation PR, `smart_search` is already true here.
     * Mutation: put the failure in `HomeUiState.error` -> the word rows are replaced by an error banner.
     */
    @Test
    fun a_failed_search_by_meaning_says_one_line_and_leaves_the_word_matches_alone() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            g.server.addItem(inv, name = "drill bits")
            g.server.fail("GET", "/inventories/$inv/search", 501, "not_implemented", "not yet")
            vm.setQuery("drill")
            advanceUntilIdle()
            val st = vm.state.value
            assertTrue(st.meaningFailed)
            assertEquals(emptyList(), st.meaningRows)
            assertNull(st.error)
            assertTrue(st.rows.isNotEmpty())
            g.close()
        }

    /**
     * A page from a term the person has moved on from never lands. Home already bumps a generation on every
     * query and scope change; the meaning search reads the same one, or a slow answer for "dri" would appear
     * under a list for "drill".
     * Mutation: drop the generation guard from the meaning branch -> the stale row is on screen.
     */
    @Test
    fun a_result_for_a_term_that_has_been_left_behind_never_lands() =
        runTest(dispatcher) {
            val (g, inv, vm) = rig(smartSearch = true, scheduler = testScheduler)
            advanceUntilIdle()
            // The FIRST search is held open and answers "stale"; the second overtakes it and answers
            // "fresh". `respondOnce` decides each body when the request arrives, which is the only way two
            // requests to one path can differ -- and without that, this case passed with no guard at all.
            val gate = g.server.gate("GET", "/inventories/$inv/search", exact = true)
            g.server.respondOnce(
                "GET",
                "/inventories/$inv/search",
                200,
                results(hit("stale", "Stale", inv, "meaning")),
            )
            g.server.respond(
                "GET",
                "/inventories/$inv/search",
                200,
                results(hit("fresh", "Fresh", inv, "meaning")),
            )
            vm.setQuery("dri")
            advanceUntilIdle()
            vm.setQuery("drill")
            advanceUntilIdle()
            assertEquals(
                listOf("fresh"),
                vm.state.value.meaningRows
                    .map { it.item.id },
            )
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                listOf("fresh"),
                vm.state.value.meaningRows
                    .map { it.item.id },
            )
            g.close()
        }
}
