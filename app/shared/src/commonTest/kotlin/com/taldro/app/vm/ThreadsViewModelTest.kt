package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.fake.threadSummaryBody
import com.taldro.app.fake.threadsBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * The conversations a person has had about one inventory: what the list says, what each row says about when it
 * was last used, and what the two deletes actually delete.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThreadsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private suspend fun rig(scheduler: TestCoroutineScheduler): Pair<TestGraph, String> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(ask = true))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    /**
     * A row is the person's first question, cut by the API, and one line saying when it was last used. The
     * phrase comes from `ui/text/Dates.kt`, which every other date on every other screen already uses, with the
     * fake clock deciding "now" -- so the wording is pinned without a real clock anywhere near it.
     * Mutation: format the instant with `formatDate` instead of `formatRelative` -> the second row reads a date.
     */
    @Test
    fun a_row_is_the_question_and_when_it_was_last_used() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            val now = g.clock.now()
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(
                    threadSummaryBody("t-1", "Where is the drill?", at = now.toString()),
                    threadSummaryBody("t-2", "How many extension leads?", at = (now - 48.hours).toString()),
                ),
            )
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            val rows = vm.state.value.rows
            assertEquals(listOf("t-1", "t-2"), rows.map { it.id })
            assertEquals("Where is the drill?", rows[0].title)
            assertEquals("Last used just now", rows[0].lastUsed)
            assertEquals("Last used 2 days ago", rows[1].lastUsed)
            g.close()
        }

    /**
     * An empty list is an empty state, not a blank screen and not an error.
     * Mutation: make `empty` `rows.isEmpty()` without the `!loading` half -> the first assertion fails, because
     * a list that has not arrived is not a list that is empty.
     */
    @Test
    fun an_empty_list_is_an_empty_state_and_a_first_load_is_not() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.server.respond("GET", "/inventories/$inv/ai/threads", 200, threadsBody())
            val vm = g.graph.threadsViewModel()
            assertTrue(!vm.state.value.empty)
            advanceUntilIdle()
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * Delete one: the row goes from the screen only because the server said it went. An optimistic removal
     * would leave somebody looking at a list that disagrees with the one their other device is showing.
     * Mutation: remove the row before the call rather than on its answer -> the failing half fails.
     */
    @Test
    fun delete_one_removes_it_when_the_server_says_so_and_not_before() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(threadSummaryBody("t-1", "Where is the drill?"), threadSummaryBody("t-2", "Leads?")),
            )
            g.server.respond("DELETE", "/inventories/$inv/ai/threads/t-1", 204, null)
            g.server.fail("DELETE", "/inventories/$inv/ai/threads/t-2", 502, "bad_gateway", "no")
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            vm.delete("t-1")
            advanceUntilIdle()
            assertEquals(
                listOf("t-2"),
                vm.state.value.rows
                    .map { it.id },
            )
            vm.delete("t-2")
            advanceUntilIdle()
            assertEquals(
                listOf("t-2"),
                vm.state.value.rows
                    .map { it.id },
            )
            assertEquals(
                "bad_gateway",
                vm.state.value.error
                    ?.code,
            )
            g.close()
        }

    /**
     * Delete all: one request to the collection, not one per row. The API's `DELETE …/ai/threads` removes every
     * thread the caller has in this inventory in one statement; N deletes would be N round trips and a list
     * that empties in pieces if one of them failed.
     * Mutation: loop `delete(id)` over the rows -> the recorded path count fails.
     */
    @Test
    fun delete_all_is_one_request_to_the_collection() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads",
                200,
                threadsBody(threadSummaryBody("t-1", "a"), threadSummaryBody("t-2", "b")),
            )
            g.server.respond("DELETE", "/inventories/$inv/ai/threads", 204, null)
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            vm.deleteAll()
            advanceUntilIdle()
            val deletes =
                g.server.requests
                    .filter { it.method == "DELETE" }
                    .map { it.path }
            assertEquals(listOf("/inventories/$inv/ai/threads"), deletes)
            assertEquals(emptyList(), vm.state.value.rows)
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * A listing that failed is not an empty one: the screen says what happened and offers the retry, rather
     * than inviting somebody to start their first conversation over a banner saying the list did not load.
     * Mutation: swallow the error and leave `rows` empty -> `empty` is true and the error assertion fails.
     */
    @Test
    fun a_listing_that_failed_is_not_an_empty_one() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.server.fail("GET", "/inventories/$inv/ai/threads", 503, "unavailable", "busy")
            val vm = g.graph.threadsViewModel()
            advanceUntilIdle()
            assertEquals(
                "unavailable",
                vm.state.value.error
                    ?.code,
            )
            assertTrue(!vm.state.value.empty)
            g.close()
        }
}
