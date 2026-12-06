@file:OptIn(ExperimentalForeignApi::class)

package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryAmbient
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.outputVolume
import platform.AVFAudio.setActive
import platform.Foundation.NSLog
import platform.darwin.NSObject

/** The Apple side of [IosSpeaker], behind a seam so the speaking state is driven in `iosTest`. */
internal interface Synthesis {
    /** True where the system has a voice for the app's language. */
    fun hasVoice(): Boolean

    /** False when nothing would be heard: the output volume is at zero. */
    fun audible(): Boolean

    /** Replaces whatever is being said. [finished] runs once, when this utterance ends or is cut off. */
    fun speak(
        utteranceId: String,
        text: String,
        finished: (String) -> Unit,
    )

    fun stop()
}

/**
 * `AVSpeechSynthesizer`, the iOS twin of `AndroidSpeaker`, with the same [speaking] state.
 *
 * QUIET PHONES. Android reads the ringer mode; iOS has no public read of the ring/silent switch. Instead the
 * audio session category is `.ambient`, which the SYSTEM silences when the switch is on silent -- so somebody
 * who has asked for no sound gets none, without this app guessing. The other Android check carries over as is:
 * an output volume of zero speaks nothing and draws no "Tap to stop" line.
 *
 * LANGUAGE: the voice of the app's language ([appLanguageTag]), falling back to the language subtag; where
 * the system has neither, [available] is false and the setting is not offered, as on Android.
 */
internal class IosSpeaker(
    private val synthesis: Synthesis,
) : Speaker {
    private val mutableAvailable = MutableStateFlow(synthesis.hasVoice())
    override val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    private val mutableSpeaking = MutableStateFlow<String?>(null)
    override val speaking: StateFlow<String?> = mutableSpeaking.asStateFlow()

    override fun speak(
        turnId: String,
        text: String,
    ) {
        if (!mutableAvailable.value || !synthesis.audible()) return
        mutableSpeaking.value = turnId
        synthesis.speak(turnId, text, ::clear)
    }

    override fun stop() {
        synthesis.stop()
        mutableSpeaking.value = null
    }

    /** Only the utterance that is still current clears the flag: a stale finish must not silence the line. */
    private fun clear(utteranceId: String) {
        if (mutableSpeaking.value == utteranceId) mutableSpeaking.value = null
    }
}

private class AvSynthesis : Synthesis {
    private val synthesizer = AVSpeechSynthesizer()

    /** Held strongly here: the synthesizer's `delegate` is weak. */
    private val delegate = Delegate()

    private val voice: AVSpeechSynthesisVoice? by lazy {
        val tag = appLanguageTag()
        AVSpeechSynthesisVoice.voiceWithLanguage(tag)
            ?: AVSpeechSynthesisVoice.voiceWithLanguage(tag.replace('_', '-').substringBefore('-'))
    }

    init {
        synthesizer.delegate = delegate
    }

    override fun hasVoice(): Boolean = voice != null

    override fun audible(): Boolean {
        val volume = AVAudioSession.sharedInstance().outputVolume
        NSLog("taldro speaker: output volume $volume, voice ${voice?.language}")
        return volume > 0f
    }

    override fun speak(
        utteranceId: String,
        text: String,
        finished: (String) -> Unit,
    ) {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryAmbient, error = null)
        session.setActive(true, error = null)
        if (synthesizer.isSpeaking()) synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        val utterance = AVSpeechUtterance(string = text).apply { voice = this@AvSynthesis.voice }
        delegate.pending[utterance] = { finished(utteranceId) }
        synthesizer.speakUtterance(utterance)
    }

    override fun stop() {
        synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
    }

    private class Delegate :
        NSObject(),
        AVSpeechSynthesizerDelegateProtocol {
        val pending = mutableMapOf<AVSpeechUtterance, () -> Unit>()

        @ObjCSignatureOverride
        override fun speechSynthesizer(
            synthesizer: AVSpeechSynthesizer,
            didStartSpeechUtterance: AVSpeechUtterance,
        ) {
            NSLog("taldro speaker: started")
        }

        @ObjCSignatureOverride
        override fun speechSynthesizer(
            synthesizer: AVSpeechSynthesizer,
            didFinishSpeechUtterance: AVSpeechUtterance,
        ) {
            NSLog("taldro speaker: finished")
            pending.remove(didFinishSpeechUtterance)?.invoke()
        }

        @ObjCSignatureOverride
        override fun speechSynthesizer(
            synthesizer: AVSpeechSynthesizer,
            didCancelSpeechUtterance: AVSpeechUtterance,
        ) {
            NSLog("taldro speaker: cancelled")
            pending.remove(didCancelSpeechUtterance)?.invoke()
        }
    }
}

@Composable
actual fun rememberSpeaker(): Speaker {
    val speaker = remember { IosSpeaker(AvSynthesis()) }
    DisposableEffect(speaker) { onDispose { speaker.stop() } }
    return speaker
}
