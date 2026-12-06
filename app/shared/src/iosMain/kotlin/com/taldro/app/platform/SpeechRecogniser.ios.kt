@file:OptIn(ExperimentalForeignApi::class)

package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDuckOthers
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSLocale
import platform.Foundation.NSLog
import platform.Foundation.localeIdentifier
import platform.Foundation.preferredLanguages
import platform.Speech.SFSpeechAudioBufferRecognitionRequest
import platform.Speech.SFSpeechRecognitionTask
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus

/** What the system says about one of the two permissions a recognition needs. */
internal enum class Access { GRANTED, DENIED, UNDETERMINED }

/** One running recognition: the microphone is open until [stop] is called. */
internal interface RecognitionSession {
    /** No more audio: the recogniser finishes on what it has and delivers a final transcript. */
    fun endAudio()

    /** Closes the microphone and drops the task. Idempotent. */
    fun stop()
}

/** Callbacks of one [RecognitionSession]. Each may arrive on any thread. */
internal interface RecognitionEvents {
    fun onTranscript(
        text: String,
        final: Boolean,
    )

    fun onError(
        domain: String,
        code: Long,
    )
}

/** The Apple side of [IosSpeechRecogniser], behind a seam so the state machine is driven in `iosTest`. */
internal interface RecognitionEngine {
    /** True only where THIS device can recognise the app's language ON THE DEVICE, right now. */
    fun onDeviceAvailable(): Boolean

    fun microphoneAccess(): Access

    fun requestMicrophone(done: (Boolean) -> Unit)

    fun recognitionAccess(): Access

    fun requestRecognition(done: (Boolean) -> Unit)

    /** Opens the microphone and starts an on-device task, or null if the audio could not be started. */
    fun start(events: RecognitionEvents): RecognitionSession?
}

/**
 * On-device speech to text, or nothing -- the iOS twin of `AndroidSpeechRecogniser`, with the same states.
 *
 * WHAT DECIDES [available]: an `SFSpeechRecognizer` exists for the app's language (exact tag first, then any
 * region of the same language -- the Android actual matches on the language subtag for the same reason) AND
 * its `supportsOnDeviceRecognition` is true. Every request sets `requiresOnDeviceRecognition = true`, so the
 * audio is never sent to Apple's servers; where the device cannot do that, the microphone is not composed.
 *
 * ENDPOINTING. Android's recogniser ends an utterance on silence by itself; a buffer request on iOS does not.
 * So this class ends it: [FIRST_WORDS_MS] of nothing at all is [SpeechResult.NoSpeech] (Android's
 * `ERROR_SPEECH_TIMEOUT`), and [SILENCE_MS] after the last partial transcript the audio is ended and the final
 * transcript awaited for at most [FINAL_GRACE_MS].
 *
 * PERMISSIONS. Two, both asked on the first tap, microphone first: `NSMicrophoneUsageDescription` and
 * `NSSpeechRecognitionUsageDescription` are the alerts' text. A refusal of either is
 * [SpeechResult.PermissionDenied], exactly like Android's `RECORD_AUDIO` refusal; once refused, iOS does not
 * ask again and the answer is immediate.
 */
internal class IosSpeechRecogniser(
    private val engine: RecognitionEngine,
) : SpeechRecogniser {
    private val mutable = MutableStateFlow(engine.onDeviceAvailable())
    override val available: StateFlow<Boolean> = mutable.asStateFlow()

    private sealed interface Event {
        data class Transcript(
            val text: String,
            val final: Boolean,
        ) : Event

        data class Error(
            val domain: String,
            val code: Long,
        ) : Event

        data object Cancel : Event
    }

    private var events: Channel<Event>? = null

    override suspend fun listen(): SpeechResult {
        if (!mutable.value) return SpeechResult.Unavailable
        if (!permitted(engine.microphoneAccess(), engine::requestMicrophone)) return SpeechResult.PermissionDenied
        if (!permitted(engine.recognitionAccess(), engine::requestRecognition)) return SpeechResult.PermissionDenied
        val channel = Channel<Event>(Channel.UNLIMITED)
        events = channel
        val session =
            engine.start(
                object : RecognitionEvents {
                    override fun onTranscript(
                        text: String,
                        final: Boolean,
                    ) {
                        channel.trySend(Event.Transcript(text, final))
                    }

                    override fun onError(
                        domain: String,
                        code: Long,
                    ) {
                        channel.trySend(Event.Error(domain, code))
                    }
                },
            )
        if (session == null) {
            events = null
            return SpeechResult.Failed
        }
        return try {
            await(channel, session).also { NSLog("taldro speech: result ${it::class.simpleName}") }
        } finally {
            events = null
            session.stop()
        }
    }

    override fun cancel() {
        events?.trySend(Event.Cancel)
    }

    private suspend fun permitted(
        access: Access,
        request: ((Boolean) -> Unit) -> Unit,
    ): Boolean =
        when (access) {
            Access.GRANTED -> true
            Access.DENIED -> false
            Access.UNDETERMINED -> {
                val answer = CompletableDeferred<Boolean>()
                request { answer.complete(it) }
                answer.await()
            }
        }

    private suspend fun await(
        channel: Channel<Event>,
        session: RecognitionSession,
    ): SpeechResult {
        var heard = ""
        var ending = false
        var wait = FIRST_WORDS_MS
        while (true) {
            when (val event = withTimeoutOrNull(wait) { channel.receive() }) {
                null -> {
                    if (ending || heard.isBlank()) return textOrNothing(heard)
                    session.endAudio()
                    ending = true
                    wait = FINAL_GRACE_MS
                }

                is Event.Transcript -> {
                    heard = event.text
                    if (event.final) return textOrNothing(heard)
                    if (!ending) wait = SILENCE_MS
                }

                is Event.Error -> return resultOf(event.domain, event.code, heard)
                Event.Cancel -> return SpeechResult.Cancelled
            }
        }
    }

    private fun textOrNothing(heard: String): SpeechResult =
        if (heard.isBlank()) SpeechResult.NoSpeech else SpeechResult.Text(heard)

    private fun resultOf(
        domain: String,
        code: Long,
        heard: String,
    ): SpeechResult =
        when (recognitionErrorKind(domain, code)) {
            RecognitionErrorKind.NO_SPEECH -> textOrNothing(heard)
            RecognitionErrorKind.NOT_ON_DEVICE -> {
                // Same rule as Android's network errors: a recogniser that cannot run here is not offered again.
                mutable.value = false
                SpeechResult.Unavailable
            }

            RecognitionErrorKind.OTHER -> SpeechResult.Failed
        }

    internal companion object {
        const val FIRST_WORDS_MS: Long = 6_000
        const val SILENCE_MS: Long = 1_500
        const val FINAL_GRACE_MS: Long = 2_000
    }
}

internal enum class RecognitionErrorKind { NO_SPEECH, NOT_ON_DEVICE, OTHER }

/**
 * The Speech framework's errors are not a public enum; these are the codes it is documented and observed to
 * return. `kAFAssistantErrorDomain` 1110 is "No speech detected". `kLSRErrorDomain` is the LOCAL recogniser:
 * 102 (assets not installed), 201 (Siri and Dictation disabled) and 300 (failed to initialise) all mean this
 * device cannot recognise on the device now. A network error cannot come from an on-device task -- if one
 * does, the task was not on the device, and like Android this stops offering the control.
 */
internal fun recognitionErrorKind(
    domain: String,
    code: Long,
): RecognitionErrorKind =
    when {
        domain == "kAFAssistantErrorDomain" && code == 1110L -> RecognitionErrorKind.NO_SPEECH
        domain == "kLSRErrorDomain" && code in setOf(102L, 201L, 300L) -> RecognitionErrorKind.NOT_ON_DEVICE
        domain == "NSURLErrorDomain" -> RecognitionErrorKind.NOT_ON_DEVICE
        else -> RecognitionErrorKind.OTHER
    }

/**
 * The locale identifiers worth trying for [appLanguage], best first: the exact tag, then every supported
 * locale of the same language. `en-GB` on a phone whose recogniser has only `en-US` still hears English.
 */
internal fun recognitionCandidates(
    appLanguage: String,
    supported: List<String>,
): List<String> {
    fun norm(tag: String) = tag.replace('_', '-').lowercase()
    val wanted = norm(appLanguage)
    val language = wanted.substringBefore('-')
    val exact = supported.filter { norm(it) == wanted }
    val sameLanguage = supported.filter { norm(it) != wanted && norm(it).substringBefore('-') == language }
    return exact + sameLanguage
}

/** The app's language: the first of the app's preferred languages, which a per-app language setting changes. */
internal fun appLanguageTag(): String = (NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"

private val NOTIFY_OTHERS = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation

/**
 * Every request this app makes. THE WHOLE PROMISE is the first flag: without it the audio goes to Apple whenever
 * the server is reachable. Its own function so `iosTest` asserts it on the real request.
 */
internal fun onDeviceRequest(): SFSpeechAudioBufferRecognitionRequest =
    SFSpeechAudioBufferRecognitionRequest().apply {
        requiresOnDeviceRecognition = true
        shouldReportPartialResults = true
    }

private class SfRecognitionEngine : RecognitionEngine {
    private val recogniser: SFSpeechRecognizer? by lazy {
        val supported = SFSpeechRecognizer.supportedLocales().mapNotNull { (it as? NSLocale)?.localeIdentifier }
        recognitionCandidates(appLanguageTag(), supported)
            .asSequence()
            .mapNotNull { runCatching { SFSpeechRecognizer(locale = NSLocale(localeIdentifier = it)) }.getOrNull() }
            .firstOrNull { it.supportsOnDeviceRecognition }
            .also { NSLog("taldro speech: language ${appLanguageTag()}, on-device ${it?.locale?.localeIdentifier}") }
    }

    override fun onDeviceAvailable(): Boolean = recogniser?.supportsOnDeviceRecognition == true

    override fun microphoneAccess(): Access =
        when (AVAudioSession.sharedInstance().recordPermission) {
            AVAudioSessionRecordPermissionGranted -> Access.GRANTED
            AVAudioSessionRecordPermissionDenied -> Access.DENIED
            else -> Access.UNDETERMINED
        }.also { NSLog("taldro speech: microphone $it") }

    override fun requestMicrophone(done: (Boolean) -> Unit) {
        AVAudioSession.sharedInstance().requestRecordPermission { granted -> done(granted) }
    }

    override fun recognitionAccess(): Access =
        when (SFSpeechRecognizer.authorizationStatus()) {
            SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized -> Access.GRANTED
            SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusNotDetermined ->
                Access.UNDETERMINED

            else -> Access.DENIED
        }.also { NSLog("taldro speech: recognition $it") }

    override fun requestRecognition(done: (Boolean) -> Unit) {
        SFSpeechRecognizer.requestAuthorization { status ->
            done(status == SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized)
        }
    }

    override fun start(events: RecognitionEvents): RecognitionSession? {
        val recogniser = recogniser ?: return null
        val session = AVAudioSession.sharedInstance()
        if (!session.setCategory(
                AVAudioSessionCategoryRecord,
                mode = AVAudioSessionModeMeasurement,
                options = AVAudioSessionCategoryOptionDuckOthers,
                error = null,
            )
        ) {
            return null
        }
        if (!session.setActive(true, withOptions = NOTIFY_OTHERS, error = null)) {
            return null
        }
        val request = onDeviceRequest()
        val audio = AVAudioEngine()
        val input = audio.inputNode
        val format = input.outputFormatForBus(0u)
        // A tap on a format with no rate or no channels raises an NSException, which Kotlin cannot catch: a
        // device with no usable microphone input is a Failed, not a crash.
        if (format.sampleRate <= 0.0 || format.channelCount == 0u) {
            NSLog("taldro speech: no usable microphone input")
            session.setActive(false, withOptions = NOTIFY_OTHERS, error = null)
            return null
        }
        input.installTapOnBus(0u, bufferSize = 1024u, format = format) { buffer, _ ->
            if (buffer != null) request.appendAudioPCMBuffer(buffer)
        }
        audio.prepare()
        if (!audio.startAndReturnError(null)) {
            input.removeTapOnBus(0u)
            session.setActive(false, withOptions = NOTIFY_OTHERS, error = null)
            return null
        }
        val task: SFSpeechRecognitionTask =
            recogniser.recognitionTaskWithRequest(request) { result, error ->
                if (error != null) {
                    NSLog("taldro speech: error ${error.domain} ${error.code}")
                    events.onError(error.domain ?: "", error.code)
                } else if (result != null) {
                    events.onTranscript(result.bestTranscription.formattedString, result.isFinal())
                }
            }
        return object : RecognitionSession {
            private var stopped = false

            override fun endAudio() {
                audio.stop()
                input.removeTapOnBus(0u)
                request.endAudio()
            }

            override fun stop() {
                if (stopped) return
                stopped = true
                audio.stop()
                input.removeTapOnBus(0u)
                request.endAudio()
                task.cancel()
                session.setActive(false, withOptions = NOTIFY_OTHERS, error = null)
            }
        }
    }
}

@Composable
actual fun rememberSpeechRecogniser(): SpeechRecogniser {
    val recogniser = remember { IosSpeechRecogniser(SfRecognitionEngine()) }
    DisposableEffect(recogniser) { onDispose { recogniser.cancel() } }
    return recogniser
}
