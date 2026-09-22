package com.taldro.app.vm

import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.TurnRole
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.askItemBody
import com.taldro.app.fake.messageBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.fake.threadBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Ask taldro" as the app meets it: what it draws before the server has said whether the feature exists, what
 * one question does to the screen, and what every way of failing leaves behind.
 *
 * Every test runs against the fake server with canned AI routes. There is no provider anywhere near this file
 * and there never will be: the answers are fixtures, the failures are envelopes, and what is under test is the
 * decision about which of the API's answers becomes which sentence.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AskViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private val drill = askItemBody("i-1", "Cordless drill", listOf("p-1" to "Cellar"))

    private fun reason(value: String) = buildJsonObject { put("reason", JsonPrimitive(value)) }

    /** A signed-in graph whose `/server` says whether this instance has ask, with the AI routes ready to can. */
    private suspend fun rig(
        ask: Boolean = true,
        scheduler: TestCoroutineScheduler,
    ): Pair<TestGraph, String> {
        val g = TestGraph(scheduler = scheduler)
        val user = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(user, "Home")
        g.server.respond("GET", "/server", 200, serverBody(ask = ask, smartSearch = ask))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    private fun TestGraph.askPaths(): List<String> = server.requests.filter { "/ai/" in it.path }.map { it.path }

    /**
     * MUST-RUN MUTATION MA1. A server without `ai.ask` gets no chat: `canAsk` is what composes the place-bar
     * control AND the screen's content, and `canSend` reads it, so a view model that was somehow reached still
     * sends nothing. Both halves are here because either alone would let the other regress silently.
     * Mutation: drop `canAsk &&` from `canSend`, or hard-code `canAsk = true` in the capability collector ->
     * this fails.
     */
    @Test
    fun shows_nothing_about_asking_and_asks_nothing_on_a_server_without_it() =
        runTest(dispatcher) {
            val (g, _) = rig(ask = false, scheduler = testScheduler)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertFalse(vm.state.value.canAsk)
            vm.setTyped("where is the drill?")
            assertFalse(vm.state.value.canSend)
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), g.askPaths())
            g.close()
        }

    /**
     * The shape of one question: the words go into `pending` -- which is what draws the question turn and the
     * "Looking through this inventory…" line inside the conversation -- and come out as two committed turns
     * with the thread the answer named. The box is cleared only here, on success.
     */
    @Test
    fun a_question_becomes_a_pending_turn_and_then_two_turns() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond(
                "POST",
                "/inventories/$inv/ai/ask",
                200,
                askAnswerBody("t-1", "It is in the cellar, in the red box.", listOf(drill)),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            // Before the answer lands: the question is pending and the conversation is not empty.
            assertEquals("where is the drill?", vm.state.value.pending)
            assertTrue(vm.state.value.sending)
            assertFalse(vm.state.value.empty)
            advanceUntilIdle()
            val st = vm.state.value
            assertNull(st.pending)
            assertEquals("", st.typed)
            assertEquals("t-1", st.threadId)
            assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), st.turns.map { it.role })
            assertEquals("where is the drill?", st.turns[0].body)
            assertEquals("It is in the cellar, in the red box.", st.turns[1].body)
            assertEquals(listOf("i-1"), st.turns[1].items.map { it.id })
            g.close()
        }

    /**
     * MUST-RUN MUTATION MA4. A failure leaves the words exactly where they were. Clearing the box on send and
     * restoring it on failure loses them to any navigation that races the answer; clearing them on failure
     * loses them outright. They are cleared on success and at no other moment.
     * Mutation: clear `typed` in `send`'s `ApiResult.Err` branch -> this fails.
     */
    @Test
    fun keeps_the_question_in_the_box_when_the_answer_fails() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 502, "bad_gateway", "upstream said no")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            val st = vm.state.value
            assertEquals("where is the drill?", st.typed)
            assertEquals(AiCopy.ASK_FAILED, st.notice)
            assertEquals("bad_gateway", st.noticeCode)
            g.close()
        }

    /**
     * And it leaves NOTHING in the conversation. A question committed without its answer is a transcript that
     * says something was asked and never answered, which is not what happened: nothing was asked successfully
     * at all, and the words are still in the box.
     * Mutation: commit the question turn in `send` before the request rather than on success -> this fails.
     */
    @Test
    fun a_failure_leaves_no_half_turn_in_the_conversation() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 503, "unavailable", "busy")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), vm.state.value.turns)
            assertNull(vm.state.value.pending)
            assertTrue(vm.state.value.empty)
            g.close()
        }

    /**
     * The two 403s are the only failures with a sentence of their own, because only they say something the
     * person can do. Every other one says the same thing and carries its code in the sibling node, which is
     * this app's rule (spec 6.7) and is what the Maestro flows assert on.
     * Mutation: use `AiCopy.noticeFor` (the draft's words) -> the first assertion reads "No draft this time".
     */
    @Test
    fun every_refusal_gets_its_own_sentence_and_its_code() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/inventories/$inv/ai/ask",
                403,
                "forbidden",
                "used up",
                details = reason(AiCopy.REASON_ALLOWANCE_USED),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(AiCopy.EXHAUSTED, vm.state.value.notice)
            assertEquals("forbidden", vm.state.value.noticeCode)
            g.close()
        }

    /**
     * A follow-up is the same endpoint with the thread the first answer named. Asserted on the RECORDED body
     * rather than on state, because the thread id reaching the request is the whole of "a follow-up works".
     */
    @Test
    fun a_follow_up_carries_the_thread_the_first_answer_named() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            vm.setTyped("and the bits?")
            vm.send()
            advanceUntilIdle()
            val bodies =
                g.server.requests
                    .filter { it.path.endsWith("/ai/ask") }
                    .map { it.body!!.jsonObject }
            assertEquals(2, bodies.size)
            assertNull(bodies[0]["thread_id"])
            assertEquals("t-1", bodies[1]["thread_id"]!!.jsonPrimitive.content)
            assertEquals(4, vm.state.value.turns.size)
            g.close()
        }

    /**
     * The counter is re-read whether the ask worked or not: a question that failed may still have been charged
     * for, and a number that is too high beside a control that has just failed is the worst of both answers.
     * Mutation: move `refreshAllowance()` into the `Ok` branch -> the second count is 1.
     */
    @Test
    fun the_counter_is_refreshed_whether_the_ask_worked_or_not() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail("POST", "/inventories/$inv/ai/ask", 502, "bad_gateway", "no")
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertEquals(AiCopy.aiActionsLeft(12), vm.state.value.counter.text)
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertEquals(2, g.server.requests.count { it.path == "/me/ai" })
            g.close()
        }

    /**
     * `503 ai_disabled` is the proof the capability document is stale -- the operator has turned AI off since
     * this app last asked -- so it re-asks `GET /server`, and the control disappears on the next frame instead
     * of going on offering a 503.
     * Mutation: drop the `capabilities.refresh(force = true)` call -> `canAsk` is still true at the end.
     */
    @Test
    fun an_ai_disabled_answer_re_asks_the_server_and_the_control_goes() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/inventories/$inv/ai/ask",
                503,
                "unavailable",
                "off",
                details = reason("ai_disabled"),
            )
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            assertTrue(vm.state.value.canAsk)
            g.server.respond("GET", "/server", 200, serverBody(ask = false))
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertFalse(vm.state.value.canAsk)
            g.close()
        }

    /**
     * A conversation opened from the list is read back WITH its chips. That is the coordinator's change to the
     * contract: a stored answer carries the same items an answer does, hydrated at read time, so a reopened
     * conversation renders exactly like a fresh one and `Turns.kt` is a map.
     * Mutation: return `emptyList()` from `turnsOfThread` -> the chip assertion fails.
     */
    @Test
    fun a_seeded_thread_is_read_back_with_its_chips() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond(
                "GET",
                "/inventories/$inv/ai/threads/t-9",
                200,
                threadBody(
                    "t-9",
                    "Where is the drill?",
                    listOf(
                        messageBody("m-1", "user", "Where is the drill?"),
                        messageBody("m-2", "assistant", "In the cellar.", listOf(drill)),
                    ),
                ),
            )
            val vm = g.graph.askViewModel("t-9")
            advanceUntilIdle()
            val st = vm.state.value
            assertEquals("t-9", st.threadId)
            assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), st.turns.map { it.role })
            assertEquals(listOf("i-1"), st.turns[1].items.map { it.id })
            assertTrue(st.canStartNew)
            g.close()
        }

    /**
     * **New conversation** forgets the thread and the turns, and KEEPS whatever is half-typed: those are the
     * person's words, and the control they tapped was about the conversation, not about their sentence.
     * Mutation: clear `typed` in `newConversation` -> the last assertion fails.
     */
    @Test
    fun new_conversation_forgets_the_thread_and_keeps_what_was_typed() =
        runTest(dispatcher) {
            val (g, inv) = rig(scheduler = testScheduler)
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            vm.setTyped("half a thought")
            vm.newConversation()
            val st = vm.state.value
            assertNull(st.threadId)
            assertEquals(emptyList(), st.turns)
            assertFalse(st.canStartNew)
            assertEquals("half a thought", st.typed)
            g.close()
        }

    /**
     * The contract caps a question at 2000 characters and answers `422` above it. The client refuses to send
     * rather than spending a round trip to be told: the limit is in the document, it cannot drift without the
     * generated client changing, and `422` here would be a validation error with no field to attach it to.
     * Mutation: drop the length check from `canSend` -> a request is recorded.
     */
    @Test
    fun a_question_longer_than_the_contract_allows_is_not_sent() =
        runTest(dispatcher) {
            val (g, _) = rig(scheduler = testScheduler)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()
            vm.setTyped("x".repeat(QUESTION_MAX + 1))
            assertFalse(vm.state.value.canSend)
            vm.send()
            advanceUntilIdle()
            assertEquals(emptyList(), g.askPaths())
            g.close()
        }
}
