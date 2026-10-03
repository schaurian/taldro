package com.taldro.app.vm

import com.taldro.app.ai.ProposalFixtures
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the view model asks the phone to SAY, and when it asks it to stop. The engine itself is never here:
 * this class emits events, the screen owns the `TextToSpeech`, and that split is what lets every branch below
 * run in `commonTest` with no phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AskSpeakTest {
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
        g.server.respond(
            "POST",
            "/inventories/${seeded.inventory.id}/ai/ask",
            200,
            askAnswerBody("t-1", "It is in the cellar, in the red box."),
        )
        g.signedIn(user, seeded.inventory.id)
        return g to seeded.inventory.id
    }

    /**
     * MUST-RUN MUTATION MA6 (first half, from the view model's side). With the switch off, an answer is never
     * handed to the phone's speech engine at all -- not spoken quietly, not queued, not asked for.
     * Mutation: drop the `if (preferences.speakAnswers.value)` guard -> a `Speak` event is emitted.
     */
    @Test
    fun an_answer_is_not_spoken_unless_the_switch_is_on() =
        runTest(dispatcher) {
            val (g, _) = rig(testScheduler)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            // A plain scope on the test dispatcher, not `backgroundScope`: the collector launched in the
            // background scope was never started by `advanceUntilIdle` here, and an empty event list reads
            // as "nothing was spoken" whatever the code does.
            val watching = CoroutineScope(dispatcher)
            watching.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            assertTrue(events.none { it is AskEvent.Speak })
            watching.cancel()
            g.close()
        }

    /**
     * With it on, the answer's own text is what is spoken -- the words on the screen, not a summary and not
     * the item names. There is nothing to compose: `AskEvent.Speak` carries the turn and the text.
     * Mutation: speak `turn.items.joinToString { it.name }` -> the text assertion fails.
     */
    @Test
    fun with_the_switch_on_the_answer_text_is_what_is_spoken() =
        runTest(dispatcher) {
            val (g, _) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            // A plain scope on the test dispatcher, not `backgroundScope`: the collector launched in the
            // background scope was never started by `advanceUntilIdle` here, and an empty event list reads
            // as "nothing was spoken" whatever the code does.
            val watching = CoroutineScope(dispatcher)
            watching.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            val spoken = events.filterIsInstance<AskEvent.Speak>().single()
            assertEquals("It is in the cellar, in the red box.", spoken.text)
            assertEquals(
                vm.state.value.turns
                    .last()
                    .id,
                spoken.turnId,
            )
            watching.cancel()
            g.close()
        }

    /**
     * A new question silences the last answer BEFORE the request goes out, not after it comes back: otherwise
     * the phone reads the previous answer for the whole of the wait, over a question the person has just asked.
     * Mutation: emit `StopSpeaking` in the `Ok` branch -> the first event is `Speak`, not `StopSpeaking`.
     */
    @Test
    fun a_new_question_silences_the_last_answer_before_it_is_sent() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            // A plain scope on the test dispatcher, not `backgroundScope`: the collector launched in the
            // background scope was never started by `advanceUntilIdle` here, and an empty event list reads
            // as "nothing was spoken" whatever the code does.
            val watching = CoroutineScope(dispatcher)
            watching.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.setTyped("where is the drill?")
            vm.send()
            advanceUntilIdle()
            // The second ask is HELD at the server, so what follows is what the screen does between the tap
            // and the answer -- which is the whole question here. With the stop moved into the `Ok` branch
            // the last event at this moment is still the FIRST answer's `Speak`.
            val held = g.server.gate("POST", "/inventories/$inv/ai/ask")
            vm.setTyped("and the bits?")
            vm.send()
            advanceUntilIdle()
            assertEquals(AskEvent.StopSpeaking, events.last())
            held.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, events.filterIsInstance<AskEvent.Speak>().size)
            watching.cancel()
            g.close()
        }

    /**
     * And so does leaving the conversation for a new one.
     * Mutation: drop the `StopSpeaking` from `newConversation` -> this fails.
     */
    @Test
    fun a_new_conversation_silences_it_too() =
        runTest(dispatcher) {
            val (g, _) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            // A plain scope on the test dispatcher, not `backgroundScope`: the collector launched in the
            // background scope was never started by `advanceUntilIdle` here, and an empty event list reads
            // as "nothing was spoken" whatever the code does.
            val watching = CoroutineScope(dispatcher)
            watching.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            vm.newConversation()
            advanceUntilIdle()
            assertTrue(events.contains(AskEvent.StopSpeaking))
            watching.cancel()
            g.close()
        }

    /**
     * An answer that carries an OPEN proposal is followed by "Tap Do it to confirm." -- and only then: nothing is
     * confirmed by voice (ruling D1), so the spoken line says where the decision is.
     * Mutation: append the line whatever the proposal's state -> the expired case fails.
     */
    @Test
    fun the_speak_suffix_comes_only_with_a_proposed_proposal() =
        runTest(dispatcher) {
            val (g, inv) = rig(testScheduler)
            g.graph.preferences.setSpeakAnswers(true)
            val vm = g.graph.askViewModel(null)
            val events = mutableListOf<AskEvent>()
            val watching = CoroutineScope(dispatcher)
            watching.launch { vm.events.collect { events += it } }
            advanceUntilIdle()
            for (state in listOf(ProposalState.PROPOSED, ProposalState.EXPIRED)) {
                val body = askAnswerBody("t-1", "I can move the drill.")
                g.server.respondOnce(
                    "POST",
                    "/inventories/$inv/ai/ask",
                    200,
                    JsonObject(body + ("proposal" to ProposalFixtures.json(ProposalFixtures.view(state = state)))),
                )
                vm.setTyped("move the drill")
                vm.send()
                advanceUntilIdle()
            }
            val spoken = events.filterIsInstance<AskEvent.Speak>().map { it.text }
            assertEquals(listOf("I can move the drill. Tap Do it to confirm.", "I can move the drill."), spoken)
            watching.cancel()
            g.close()
        }
}
