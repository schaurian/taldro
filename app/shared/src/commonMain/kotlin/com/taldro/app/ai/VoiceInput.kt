package com.taldro.app.ai

import com.taldro.app.platform.SpeechRecogniser
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VoiceInputState(
    val listening: Boolean = false,
    /** One plain sentence, or null when there is nothing to say. See [VoiceCopy.micNoticeFor]. */
    val notice: String? = null,
)

/**
 * The microphone control's whole behaviour, as plain Kotlin rather than as composition, so that every branch
 * -- listening, cancelling, a refusal, silence, a failure -- is driven in `commonTest` against a fake and the
 * real engine is never started in a test.
 *
 * [onText] is `AskViewModel::setTyped`. It writes into the BOX and never sends: the person reads what the
 * phone heard, corrects it and asks for it themselves. There is no hold-to-talk-and-send in this app.
 */
class VoiceInput(
    private val recogniser: SpeechRecogniser,
    private val scope: CoroutineScope,
    private val onText: (String) -> Unit,
) {
    val available: StateFlow<Boolean> = recogniser.available

    private val mutable = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = mutable.asStateFlow()

    /**
     * The one control. While it is listening a tap CANCELS rather than starting a second recogniser: two live
     * recognisers on one microphone is `ERROR_RECOGNIZER_BUSY` and a control that appears to do nothing.
     */
    fun tap() {
        if (!recogniser.available.value) return
        if (mutable.value.listening) {
            recogniser.cancel()
            return
        }
        mutable.update { it.copy(listening = true, notice = null) }
        scope.launch {
            val result = recogniser.listen()
            mutable.update { it.copy(listening = false, notice = VoiceCopy.micNoticeFor(result)) }
            if (result is SpeechResult.Text) onText(result.text)
        }
    }
}
