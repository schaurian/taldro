package com.taldro.app.vm

import com.taldro.app.ai.VoiceCopy
import com.taldro.app.ai.VoiceInput
import com.taldro.app.fake.FakeSpeechRecogniser
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.askAnswerBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The microphone: what it does to the question box, what each way of failing says, and -- the point of the
 * whole seam -- what the API is told about it, which is nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AskVoiceTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * MUST-RUN MUTATION MA5. A spoken question reaches the API as a question and NOTHING else: the recogniser's
     * only output is a `String`, it lands in the box the person can correct, and the request body carries
     * exactly `question` -- no audio, no transcript metadata, no flag saying the words were spoken. The API
     * cannot tell a spoken question from a typed one, which is the whole of this app's claim that it never
     * sees any audio.
     * Mutation: add any third key to the ask body in `AiRepository.ask` -> the key-set assertion fails.
     */
    @Test
    fun a_spoken_question_reaches_the_api_as_text_and_nothing_else() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val user = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(user, "Home")
            val inv = seeded.inventory.id
            g.server.respond("GET", "/server", 200, serverBody(ask = true))
            g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 12))
            g.server.respond("POST", "/inventories/$inv/ai/ask", 200, askAnswerBody("t-1", "In the cellar."))
            g.signedIn(user, inv)
            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()

            val recogniser = FakeSpeechRecogniser(answer = SpeechResult.Text("where is the drill?"))
            val voice = VoiceInput(recogniser, g.scope, vm::setTyped)
            voice.tap()
            advanceUntilIdle()
            assertEquals("where is the drill?", vm.state.value.typed)
            vm.send()
            advanceUntilIdle()

            val asks = g.server.requests.filter { it.path.endsWith("/ai/ask") }
            assertEquals(1, asks.size)
            assertEquals(
                setOf("question"),
                asks
                    .single()
                    .body!!
                    .jsonObject.keys,
            )
            assertEquals(
                "where is the drill?",
                asks
                    .single()
                    .body!!
                    .jsonObject["question"]!!
                    .jsonPrimitive.content,
            )
            // And nothing about an utterance reached any other route either.
            assertTrue(g.server.requests.none { it.path.contains("audio") || it.path.contains("speech") })
            g.close()
        }

    /**
     * The words go into the BOX, never into a request. The person sees them, corrects them and sends them
     * themselves; there is no hold-to-talk-and-send anywhere in this app.
     * Mutation: have `VoiceInput` call `send` instead of `onText` -> a request is recorded before any send.
     */
    @Test
    fun the_recognised_words_land_in_the_box_and_nothing_is_sent() =
        runTest(dispatcher) {
            var written: String? = null
            // A plain scope on the test dispatcher, not `backgroundScope`: work launched in the background
            // scope was not run by `advanceUntilIdle` here, and a recogniser that is never asked reads as a
            // passing test that proves nothing.
            val scope = CoroutineScope(dispatcher)
            val recogniser = FakeSpeechRecogniser(answer = SpeechResult.Text("how many extension leads?"))
            val voice = VoiceInput(recogniser, scope) { written = it }
            assertFalse(voice.state.value.listening)
            voice.tap()
            advanceUntilIdle()
            assertEquals("how many extension leads?", written)
            assertFalse(voice.state.value.listening)
            assertNull(voice.state.value.notice)
            scope.cancel()
        }

    /**
     * While it listens the state says so, and a second tap CANCELS rather than starting a second recogniser.
     * Two live recognisers on one microphone is `ERROR_RECOGNIZER_BUSY` and a control that does nothing.
     * Mutation: make `tap` always start -> `listens` is 2 and `cancels` is 0.
     */
    @Test
    fun a_second_tap_cancels_the_one_that_is_listening() =
        runTest(dispatcher) {
            val scope = CoroutineScope(dispatcher)
            val recogniser = FakeSpeechRecogniser()
            recogniser.gate = CompletableDeferred()
            recogniser.answer = SpeechResult.Cancelled
            val voice = VoiceInput(recogniser, scope) {}
            voice.tap()
            advanceUntilIdle()
            assertTrue(voice.state.value.listening)
            voice.tap()
            advanceUntilIdle()
            assertEquals(1, recogniser.listens)
            assertEquals(1, recogniser.cancels)
            assertFalse(voice.state.value.listening)
            // Cancelling says NOTHING: the person stopped it, and a sentence about it would be the app
            // commenting on a decision they had just made.
            assertNull(voice.state.value.notice)
            scope.cancel()
        }

    /**
     * Every other way it can end gets one plain sentence -- and "no speech heard" is separated from a failure,
     * because saying nothing into a microphone is a thing that happens and is not a fault.
     * Mutation: collapse `micNoticeFor` to `MIC_FAILED` -> the first two assertions fail.
     */
    @Test
    fun every_way_of_not_getting_words_gets_its_sentence() {
        assertEquals(VoiceCopy.MIC_NO_SPEECH, VoiceCopy.micNoticeFor(SpeechResult.NoSpeech))
        assertEquals(VoiceCopy.MIC_DENIED, VoiceCopy.micNoticeFor(SpeechResult.PermissionDenied))
        assertEquals(VoiceCopy.MIC_FAILED, VoiceCopy.micNoticeFor(SpeechResult.Failed))
        assertEquals(VoiceCopy.MIC_FAILED, VoiceCopy.micNoticeFor(SpeechResult.Unavailable))
        assertNull(VoiceCopy.micNoticeFor(SpeechResult.Cancelled))
        assertNull(VoiceCopy.micNoticeFor(SpeechResult.Text("anything")))
    }

    /**
     * A recogniser that says it is unavailable is never asked. That is what makes "the microphone is not
     * offered" a rule rather than a rendering: the control is not composed, and even a stray tap does nothing.
     * Mutation: drop the `available` guard from `VoiceInput.tap` -> `listens` is 1.
     */
    @Test
    fun an_unavailable_recogniser_is_never_asked() =
        runTest(dispatcher) {
            val scope = CoroutineScope(dispatcher)
            val recogniser = FakeSpeechRecogniser(available = false)
            val voice = VoiceInput(recogniser, scope) {}
            voice.tap()
            advanceUntilIdle()
            assertEquals(0, recogniser.listens)
            scope.cancel()
        }
}
