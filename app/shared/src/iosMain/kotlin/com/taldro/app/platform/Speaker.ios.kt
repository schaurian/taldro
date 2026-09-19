package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS is parked, so nothing is ever spoken there and the "Tap to stop" line is never drawn. What it would be:
 * `AVSpeechSynthesizer` with an `AVSpeechUtterance` per answer, the audio session category `.playback` and
 * `AVAudioSession.sharedInstance().secondaryAudioShouldBeSilencedHint` for the quiet-phone check that the
 * Android actual gets from the ringer mode.
 */
private object SilentSpeaker : Speaker {
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override val speaking: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()

    override fun speak(
        turnId: String,
        text: String,
    ) = Unit

    override fun stop() = Unit
}

@Composable
actual fun rememberSpeaker(): Speaker = remember { SilentSpeaker }
