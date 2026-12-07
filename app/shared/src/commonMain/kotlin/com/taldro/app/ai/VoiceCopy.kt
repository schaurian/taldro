package com.taldro.app.ai

import com.taldro.app.platform.SpeechResult

/**
 * The words that exist only in the apps (Android and iOS): the microphone, and reading an answer aloud.
 *
 * A SEPARATE object from [AiCopy], deliberately. `AiCopy` is the file a reader compares line for line with the
 * web's `ui/web/src/ai/copy.ts`, and every difference between those two files is a defect. Android has voice
 * because `SpeechRecognizer` can be made to run on the device and the audio genuinely stays there; the browser
 * cannot make that promise, so the web makes none and says nothing. iOS has it for the same reason
 * (`requiresOnDeviceRecognition`). Eight strings with no counterpart, mixed
 * into the shared file, would make that comparison permanently useless.
 */
object VoiceCopy {
    /** The microphone's accessible name. There is no visible word: it is an icon in a text field. */
    const val MIC_ACTION: String = "Speak your question"
    const val MIC_CANCEL: String = "Stop listening"
    const val MIC_LISTENING: String = "Listening…"

    /** The recogniser heard nothing, or gave up waiting. Not a failure: a plain fact, and try again. */
    const val MIC_NO_SPEECH: String = "No speech heard"

    /**
     * The runtime permission was refused. It names the way back AND the way around, because a person who
     * refused by accident wants the first and a person who meant it wants the second.
     */
    const val MIC_DENIED: String =
        "Without the microphone taldro cannot hear you. You can turn it on in the phone's settings, " +
            "or type your question."

    /** Every other recogniser failure. One sentence, for the reason `AiCopy.noticeForAsk` gives. */
    const val MIC_FAILED: String = "Could not turn that into words"

    /** The Settings switch, beside slice 1's. Off by default: a phone that starts talking was not asked to. */
    const val SPEAK_SWITCH: String = "Speak answers"

    /** Under an answer while it is being spoken. The word is the affordance; a silent tap target is a lie. */
    const val SPEAK_TAP_TO_STOP: String = "Tap to stop"

    /**
     * One line for every way an attempt at speech can end, or null for the two that say nothing: words (they
     * are in the box, which is the answer) and a cancel (the person had just decided; a sentence about it
     * would be the app commenting on their decision).
     *
     * [SpeechResult.Unavailable] shares [MIC_FAILED] with an ordinary failure on purpose. From where somebody
     * is standing, "this phone turns out not to be able to do that" and "that did not work" are one fact, and
     * the control is about to disappear anyway.
     */
    fun micNoticeFor(result: SpeechResult): String? =
        when (result) {
            is SpeechResult.Text, SpeechResult.Cancelled -> null
            SpeechResult.NoSpeech -> MIC_NO_SPEECH
            SpeechResult.PermissionDenied -> MIC_DENIED
            SpeechResult.Unavailable, SpeechResult.Failed -> MIC_FAILED
        }
}
