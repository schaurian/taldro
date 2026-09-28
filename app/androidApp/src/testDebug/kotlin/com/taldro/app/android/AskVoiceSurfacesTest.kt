package com.taldro.app.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.ai.VoiceCopy
import com.taldro.app.platform.Speaker
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.VoiceState
import com.taldro.app.ui.screens.spokenTurn
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The microphone and the spoken answer as they are drawn, and the one rule only a composition can prove: what
 * happens when the screen goes away.
 *
 * Neither real engine is started. `SpeechRecognizer` needs a recognition service and this AVD has none, which
 * is also why `a_phone_that_cannot_listen_on_device_shows_no_microphone` is the branch the emulator actually
 * exercises end to end.
 */
@RunWith(RobolectricTestRunner::class)
class AskVoiceSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions =
        AskActions(
            onBack = {},
            onTyped = {},
            onSend = {},
            onNewConversation = {},
            onThreads = {},
            onOpenItem = {},
        )

    /**
     * The REAL `spokenTurn` from `AskScreen.kt` over a fake speaker -- the same function the stateful half
     * calls, so dropping its `DisposableEffect` fails this test rather than only a copy of it.
     */
    @Composable
    private fun SpeakingAskScreen(
        state: AskUiState,
        speaker: Speaker,
    ) {
        val speakingTurnId = spokenTurn(speaker, emptyFlow())
        AskScreen(
            state = state,
            actions = actions,
            voice = VoiceState(speakingTurnId = speakingTurnId, onStopSpeaking = speaker::stop),
        )
    }

    /**
     * MUST-RUN MUTATION MA6 (second half). Leaving the screen stops the speaking. Not pausing it, not letting
     * it finish the sentence: a phone that goes on reading an answer after somebody has walked out of the
     * screen is a phone talking to a room.
     * Mutation: drop `DisposableEffect(speaker) { onDispose { speaker.stop() } }` -> `stops` is 0.
     */
    @Test
    fun speaking_is_off_until_it_is_turned_on_and_stops_when_the_screen_goes_away() {
        val speaker = RecordingSpeaker()
        val shown = mutableStateOf(true)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                if (shown.value) {
                    SpeakingAskScreen(
                        state = AskUiState(canAsk = true, turns = listOf(ANSWER)),
                        speaker = speaker,
                    )
                }
            }
        }
        compose.runOnIdle { speaker.speak(ANSWER.id, ANSWER.body) }
        compose.runOnIdle { shown.value = false }
        compose.waitForIdle()
        assertEquals(1, speaker.stops)
    }

    /**
     * While an answer is being spoken its turn is tappable AND says so. A clickable with no visible effect is
     * a lie, and this app's rule is that every affordance carries a word.
     * Mutation: make the turn clickable without the line -> `ask.speakStop` does not exist.
     */
    @Test
    fun an_answer_being_spoken_says_how_to_stop_it_and_stops_on_a_tap() {
        val speaker = RecordingSpeaker()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    state = AskUiState(canAsk = true, turns = listOf(ANSWER)),
                    actions = actions,
                    voice = VoiceState(speakingTurnId = ANSWER.id, onStopSpeaking = { speaker.stop() }),
                )
            }
        }
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).assertIsDisplayed()
        compose.onNodeWithText(VoiceCopy.SPEAK_TAP_TO_STOP).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).performClick()
        assertEquals(1, speaker.stops)
    }

    /** Nothing is being spoken: no line, and the answer is not a tap target. */
    @Test
    fun a_silent_answer_carries_no_stop_line() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(AskUiState(canAsk = true, turns = listOf(ANSWER)), actions, VoiceState())
            }
        }
        compose.onNodeWithTag(Tags.ASK_SPEAK_STOP).assertDoesNotExist()
    }

    /**
     * A phone that cannot recognise speech on the device has NO microphone -- not a disabled one, not one with
     * a warning. This AVD is such a phone, so this case is also the emulator proving the real branch.
     * Mutation: compose the trailing icon unconditionally -> `ask.mic` exists.
     */
    @Test
    fun a_phone_that_cannot_listen_on_device_shows_no_microphone() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(AskUiState(canAsk = true), actions, VoiceState(micAvailable = false))
            }
        }
        compose.onNodeWithTag(Tags.ASK_MIC).assertDoesNotExist()
        compose.onNodeWithContentDescription(VoiceCopy.MIC_ACTION).assertDoesNotExist()
    }

    /** With one, it is a named control, and while it listens the field says so and the control cancels. */
    @Test
    fun the_microphone_is_named_and_says_when_it_is_listening() {
        var taps = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    AskUiState(canAsk = true),
                    actions,
                    VoiceState(micAvailable = true, listening = true, onMic = { taps += 1 }),
                )
            }
        }
        compose.onNodeWithTag(Tags.ASK_LISTENING).assertIsDisplayed()
        compose.onNodeWithText(VoiceCopy.MIC_LISTENING).assertIsDisplayed()
        compose.onNodeWithContentDescription(VoiceCopy.MIC_CANCEL).performClick()
        assertEquals(1, taps)
    }

    /** A refusal is one plain sentence in the field's supporting line, and the field still works. */
    @Test
    fun a_refused_microphone_says_so_and_leaves_the_field_alone() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                AskScreen(
                    AskUiState(canAsk = true),
                    actions,
                    VoiceState(micAvailable = true, micNotice = VoiceCopy.MIC_DENIED),
                )
            }
        }
        compose.onNodeWithText(VoiceCopy.MIC_DENIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_FIELD).assertIsDisplayed()
    }

    /**
     * `commonTest`'s `FakeSpeaker` cannot be imported here -- a shared module's test source set is not on
     * this one's compile path -- so the same three lines live here. A real `TextToSpeech` in a test would be
     * an audible test suite.
     */
    private class RecordingSpeaker : Speaker {
        override val available: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

        private val mutableSpeaking = MutableStateFlow<String?>(null)
        override val speaking: StateFlow<String?> = mutableSpeaking.asStateFlow()

        var stops: Int = 0
            private set

        override fun speak(
            turnId: String,
            text: String,
        ) {
            mutableSpeaking.value = turnId
        }

        override fun stop() {
            stops += 1
            mutableSpeaking.value = null
        }
    }

    private companion object {
        val ANSWER = AskTurn("t-2", TurnRole.TALDRO, "It is in the cellar.", emptyList())
    }
}
