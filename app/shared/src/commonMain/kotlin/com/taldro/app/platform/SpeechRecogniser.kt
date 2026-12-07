package com.taldro.app.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/**
 * What one attempt at turning speech into text produced.
 *
 * **There is no member of this type that carries audio, and there never may be.** The whole promise of the
 * microphone in this app is that the recording happens on the device and only WORDS leave this seam: the text
 * goes into the question box, the person reads it and corrects it, and what reaches the API is a question
 * indistinguishable from a typed one (`AskVoiceTest`). A variant carrying samples, a file or a URI would make
 * that promise unverifiable, and the privacy paragraph in Settings false.
 */
sealed interface SpeechResult {
    data class Text(
        val text: String,
    ) : SpeechResult

    /** The recogniser ran and heard nothing, or gave up waiting. Not a fault. */
    data object NoSpeech : SpeechResult

    /** The person stopped it. Says nothing on screen: they had just decided. */
    data object Cancelled : SpeechResult

    data object PermissionDenied : SpeechResult

    /** No on-device recogniser here, or it stopped being one. See the Android actual. */
    data object Unavailable : SpeechResult

    data object Failed : SpeechResult
}

/**
 * Speech to text, ON THE DEVICE.
 *
 * [available] is false wherever the phone cannot do the recognition itself, and where it is false the
 * microphone is not composed at all -- there is no "offered with a warning" state. This product's privacy
 * paragraph says photographs and questions go to the AI provider and nothing else leaves; a control
 * that shipped somebody's voice to a third party under that paragraph would make it false, and a second
 * sentence explaining that this one control is different is a sentence nobody reads before they talk. The web
 * client drops voice entirely for the same reason, because the browser can make the promise nowhere.
 */
interface SpeechRecogniser {
    val available: StateFlow<Boolean>

    /** One utterance. Suspends until the recogniser finishes, fails, or [cancel] is called. */
    suspend fun listen(): SpeechResult

    fun cancel()
}

/**
 * Android: an on-device `SpeechRecognizer` where there is one. iOS: `SFSpeechRecognizer` with
 * `requiresOnDeviceRecognition` (SpeechRecogniser.ios.kt), "not available" where the device cannot recognise offline.
 */
@Composable
expect fun rememberSpeechRecogniser(): SpeechRecogniser
