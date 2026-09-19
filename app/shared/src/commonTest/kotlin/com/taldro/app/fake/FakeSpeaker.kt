package com.taldro.app.fake

import com.taldro.app.platform.Speaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The speaker every test uses. A real `TextToSpeech` in a test would be an audible test suite. */
class FakeSpeaker(
    available: Boolean = true,
) : Speaker {
    private val mutableAvailable = MutableStateFlow(available)
    override val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    private val mutableSpeaking = MutableStateFlow<String?>(null)
    override val speaking: StateFlow<String?> = mutableSpeaking.asStateFlow()

    /** Everything it was ever asked to say, in order. */
    val spoken: MutableList<String> = mutableListOf()

    var stops: Int = 0
        private set

    override fun speak(
        turnId: String,
        text: String,
    ) {
        spoken += text
        mutableSpeaking.value = turnId
    }

    override fun stop() {
        stops += 1
        mutableSpeaking.value = null
    }
}
