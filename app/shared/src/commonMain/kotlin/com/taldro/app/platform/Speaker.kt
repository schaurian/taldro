package com.taldro.app.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/**
 * Reading an answer aloud, on the device.
 *
 * [speaking] carries the id of the turn being spoken, or null. The screen uses it to draw the "Tap to stop"
 * line on exactly that turn -- an affordance that appears where the sound is coming from.
 *
 * No privacy sentence goes with this. The answer has already been to the server and back and is already on
 * the screen; handing it to the phone's own speech engine says nothing new about where anything goes. What
 * needed a promise was the microphone, and [SpeechRecogniser] makes it.
 */
interface Speaker {
    val available: StateFlow<Boolean>

    val speaking: StateFlow<String?>

    /** Replaces whatever is being spoken. Silent where the phone has been asked to be quiet -- see the actual. */
    fun speak(
        turnId: String,
        text: String,
    )

    fun stop()
}

/** Android: `TextToSpeech` on the media stream. iOS: `AVSpeechSynthesizer` (Speaker.ios.kt). */
@Composable
expect fun rememberSpeaker(): Speaker
