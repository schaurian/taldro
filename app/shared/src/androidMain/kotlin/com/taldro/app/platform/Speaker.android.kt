package com.taldro.app.platform

import android.content.Context
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * `TextToSpeech` on the MEDIA stream, which is the volume this app asks to respect. `KEY_PARAM_STREAM` is set
 * explicitly rather than relied on: the default is already `STREAM_MUSIC`, and a default that changes under
 * the app is a default this app would not notice changing.
 *
 * TWO CHEAP CHECKS BEFORE EVERY UTTERANCE, and no permission for either:
 *  - `AudioManager.getRingerMode() == RINGER_MODE_NORMAL`. A phone on silent or vibrate is somebody who has
 *    asked for no sound, and this app does not argue with that.
 *  - `getStreamVolume(STREAM_MUSIC) > 0`. Speaking into a muted stream is a battery cost with no output.
 *
 * DO NOT DISTURB IS DELIBERATELY NOT READ. `NotificationManager.getCurrentInterruptionFilter()` returns a
 * useful value only to an app granted notification-policy access, which has its own system screen; asking
 * somebody for notification-policy access so the app can decide whether to be quiet is absurd. The ringer
 * mode covers the case people actually mean.
 *
 * A NON-NETWORK VOICE IS PREFERRED where the engine has one for this language. Not as a privacy claim -- the
 * text is the answer the person is already reading -- but so that speaking works on a phone with no signal,
 * which is a plausible place to be looking for a drill.
 */
internal class AndroidSpeaker(
    private val context: Context,
) : Speaker {
    private val mutableAvailable = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    private val mutableSpeaking = MutableStateFlow<String?>(null)
    override val speaking: StateFlow<String?> = mutableSpeaking.asStateFlow()

    private val engine: TextToSpeech =
        TextToSpeech(context) { status ->
            mutableAvailable.value = status == TextToSpeech.SUCCESS && configureLanguage()
        }

    private fun configureLanguage(): Boolean {
        val locale = Locale.getDefault()
        val result = engine.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return false
        engine.voices
            ?.firstOrNull { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
            ?.let { engine.voice = it }
        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    clear(utteranceId)
                }

                override fun onStop(
                    utteranceId: String?,
                    interrupted: Boolean,
                ) {
                    clear(utteranceId)
                }

                @Deprecated("Deprecated in Java", ReplaceWith("onError(utteranceId, errorCode)"))
                override fun onError(utteranceId: String?) {
                    clear(utteranceId)
                }

                override fun onError(
                    utteranceId: String?,
                    errorCode: Int,
                ) {
                    clear(utteranceId)
                }
            },
        )
        return true
    }

    /** Only the utterance that is still current clears the flag: a stale `onDone` must not silence the line. */
    private fun clear(utteranceId: String?) {
        if (utteranceId == null || mutableSpeaking.value == utteranceId) mutableSpeaking.value = null
    }

    override fun speak(
        turnId: String,
        text: String,
    ) {
        if (!mutableAvailable.value || !audible()) return
        val params =
            android.os.Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
        mutableSpeaking.value = turnId
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, turnId)
    }

    override fun stop() {
        engine.stop()
        mutableSpeaking.value = null
    }

    internal fun shutdown() {
        engine.stop()
        engine.shutdown()
        mutableSpeaking.value = null
    }

    private fun audible(): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
    }
}

@Composable
actual fun rememberSpeaker(): Speaker {
    val context = LocalContext.current
    val speaker = remember(context) { AndroidSpeaker(context.applicationContext) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
    return speaker
}
