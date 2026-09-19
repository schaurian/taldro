package com.taldro.app.ai

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The words that exist only on Android, in their own object and their own test, so that `AiCopy.kt` can be
 * read line for line against `ui/web/src/ai/copy.ts` and every difference between the two files is a defect.
 * Mixing eight microphone strings into `AiCopy` would have made that comparison permanently useless.
 */
class VoiceCopyTest {
    @Test
    fun the_microphone_says_exactly_these_things() {
        assertEquals("Speak your question", VoiceCopy.MIC_ACTION)
        assertEquals("Stop listening", VoiceCopy.MIC_CANCEL)
        assertEquals("Listening…", VoiceCopy.MIC_LISTENING)
        assertEquals("No speech heard", VoiceCopy.MIC_NO_SPEECH)
        assertEquals(
            "Without the microphone taldro cannot hear you. You can turn it on in the phone's settings, " +
                "or type your question.",
            VoiceCopy.MIC_DENIED,
        )
        assertEquals("Could not turn that into words", VoiceCopy.MIC_FAILED)
    }

    @Test
    fun speaking_an_answer_says_exactly_these_things() {
        assertEquals("Speak answers", VoiceCopy.SPEAK_SWITCH)
        assertEquals("Tap to stop", VoiceCopy.SPEAK_TAP_TO_STOP)
    }
}
