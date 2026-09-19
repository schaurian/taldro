package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS is parked. This actual exists so the shared code compiles for the Apple targets and so the ask screen
 * composes there with no microphone at all -- which is the same rendering an Android 12 phone gets, and is
 * honest on both.
 *
 * What it would be: `SFSpeechRecognizer` with `requiresOnDeviceRecognition = true` and
 * `supportsOnDeviceRecognition` as the availability check, plus `NSSpeechRecognitionUsageDescription` and
 * `NSMicrophoneUsageDescription` in `Info.plist`. A follow-up when iOS is unparked; not a stub to fill in
 * absent-mindedly, because the on-device flag is the whole promise.
 */
private object UnavailableSpeechRecogniser : SpeechRecogniser {
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override suspend fun listen(): SpeechResult = SpeechResult.Unavailable

    override fun cancel() = Unit
}

@Composable
actual fun rememberSpeechRecogniser(): SpeechRecogniser = remember { UnavailableSpeechRecogniser }
