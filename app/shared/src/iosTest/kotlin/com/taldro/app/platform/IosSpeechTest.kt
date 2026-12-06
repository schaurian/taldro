package com.taldro.app.platform

import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeEngine(
    var onDevice: Boolean = true,
    var mic: Access = Access.GRANTED,
    var recognition: Access = Access.GRANTED,
    var micAnswer: Boolean = true,
    var recognitionAnswer: Boolean = true,
    var startFails: Boolean = false,
) : RecognitionEngine {
    var micRequests = 0
    var recognitionRequests = 0
    var starts = 0
    var events: RecognitionEvents? = null
    var endedAudio = 0
    var stopped = 0

    override fun onDeviceAvailable() = onDevice

    override fun microphoneAccess() = mic

    override fun requestMicrophone(done: (Boolean) -> Unit) {
        micRequests++
        done(micAnswer)
    }

    override fun recognitionAccess() = recognition

    override fun requestRecognition(done: (Boolean) -> Unit) {
        recognitionRequests++
        done(recognitionAnswer)
    }

    override fun start(events: RecognitionEvents): RecognitionSession? {
        starts++
        if (startFails) return null
        this.events = events
        return object : RecognitionSession {
            override fun endAudio() {
                endedAudio++
            }

            override fun stop() {
                stopped++
            }
        }
    }
}

class IosSpeechRecogniserTest {
    @Test
    fun noOnDeviceRecogniserIsUnavailableAndNeverOpensTheMicrophone() =
        runTest {
            val engine = FakeEngine(onDevice = false)
            val recogniser = IosSpeechRecogniser(engine)
            assertFalse(recogniser.available.value)
            assertEquals(SpeechResult.Unavailable, recogniser.listen())
            assertEquals(0, engine.starts)
            assertEquals(0, engine.micRequests)
        }

    @Test
    fun aRefusedMicrophoneIsPermissionDenied() =
        runTest {
            val engine = FakeEngine(mic = Access.UNDETERMINED, micAnswer = false)
            assertEquals(SpeechResult.PermissionDenied, IosSpeechRecogniser(engine).listen())
            assertEquals(1, engine.micRequests)
            assertEquals(0, engine.starts)
        }

    @Test
    fun anEarlierRefusalIsPermissionDeniedWithoutAsking() =
        runTest {
            val engine = FakeEngine(mic = Access.DENIED)
            assertEquals(SpeechResult.PermissionDenied, IosSpeechRecogniser(engine).listen())
            assertEquals(0, engine.micRequests)
        }

    @Test
    fun aRefusedRecognitionPermissionIsPermissionDenied() =
        runTest {
            val engine = FakeEngine(recognition = Access.UNDETERMINED, recognitionAnswer = false)
            assertEquals(SpeechResult.PermissionDenied, IosSpeechRecogniser(engine).listen())
            assertEquals(1, engine.recognitionRequests)
            assertEquals(0, engine.starts)
        }

    @Test
    fun bothPermissionsGrantedOnTheFirstTapStartListening() =
        runTest {
            val engine = FakeEngine(mic = Access.UNDETERMINED, recognition = Access.UNDETERMINED)
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            assertEquals(1, engine.starts)
            engine.events!!.onTranscript("where is the drill", final = true)
            assertEquals(SpeechResult.Text("where is the drill"), result.await())
            assertEquals(1, engine.stopped, "the microphone is closed after every listen")
        }

    @Test
    fun anAudioStartFailureIsFailed() =
        runTest {
            assertEquals(SpeechResult.Failed, IosSpeechRecogniser(FakeEngine(startFails = true)).listen())
        }

    @Test
    fun silenceAfterWordsEndsTheAudioAndTheFinalTranscriptIsTheText() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onTranscript("where is", final = false)
            runCurrent()
            advanceTimeBy(IosSpeechRecogniser.SILENCE_MS + 1)
            assertEquals(1, engine.endedAudio, "the pause after the last word ends the utterance")
            engine.events!!.onTranscript("where is the drill", final = true)
            assertEquals(SpeechResult.Text("where is the drill"), result.await())
        }

    @Test
    fun noFinalTranscriptAfterEndingKeepsTheLastPartial() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onTranscript("the ladder", final = false)
            assertEquals(SpeechResult.Text("the ladder"), result.await())
            assertEquals(1, engine.endedAudio)
        }

    @Test
    fun nothingSaidIsNoSpeech() =
        runTest {
            val engine = FakeEngine()
            assertEquals(SpeechResult.NoSpeech, IosSpeechRecogniser(engine).listen())
            assertEquals(1, engine.stopped)
        }

    @Test
    fun aBlankFinalTranscriptIsNoSpeech() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onTranscript("  ", final = true)
            assertEquals(SpeechResult.NoSpeech, result.await())
        }

    @Test
    fun cancelIsCancelledAndClosesTheMicrophone() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onTranscript("where", final = false)
            recogniser.cancel()
            assertEquals(SpeechResult.Cancelled, result.await())
            assertEquals(1, engine.stopped)
        }

    @Test
    fun theNoSpeechErrorIsNoSpeech() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onError("kAFAssistantErrorDomain", 1110)
            assertEquals(SpeechResult.NoSpeech, result.await())
            assertTrue(recogniser.available.value)
        }

    @Test
    fun aLocalRecogniserThatCannotRunIsUnavailableFromThenOn() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onError("kLSRErrorDomain", 201)
            assertEquals(SpeechResult.Unavailable, result.await())
            assertFalse(recogniser.available.value, "the microphone is withdrawn, as Android does")
            assertEquals(SpeechResult.Unavailable, recogniser.listen())
            assertEquals(1, engine.starts)
        }

    @Test
    fun aNetworkErrorMeansItWasNotOnTheDevice() =
        assertEquals(RecognitionErrorKind.NOT_ON_DEVICE, recognitionErrorKind("NSURLErrorDomain", -1009))

    @Test
    fun anyOtherErrorIsFailed() =
        runTest {
            val engine = FakeEngine()
            val recogniser = IosSpeechRecogniser(engine)
            val result = async { recogniser.listen() }
            runCurrent()
            engine.events!!.onError("kAFAssistantErrorDomain", 1700)
            assertEquals(SpeechResult.Failed, result.await())
            assertTrue(recogniser.available.value)
        }

    /** The real Speech framework request: the audio never leaves the device. */
    @Test
    fun everyRequestIsOnDeviceOnly() {
        val request = onDeviceRequest()
        assertTrue(request.requiresOnDeviceRecognition, "requiresOnDeviceRecognition is the whole privacy promise")
        assertTrue(request.shouldReportPartialResults, "partials drive the end-of-utterance timer")
    }

    @Test
    fun theAppLanguageIsTriedExactlyFirstThenByLanguage() {
        val supported = listOf("de-DE", "en-US", "en_GB", "fr-FR", "en-AU")
        assertEquals(listOf("en_GB", "en-US", "en-AU"), recognitionCandidates("en-GB", supported))
        assertEquals(listOf("de-DE"), recognitionCandidates("de", supported))
        assertEquals(emptyList(), recognitionCandidates("ja-JP", supported))
    }
}

private class FakeSynthesis(
    var voice: Boolean = true,
    var audible: Boolean = true,
) : Synthesis {
    val spoken = mutableListOf<Pair<String, String>>()
    val finishers = mutableMapOf<String, (String) -> Unit>()
    var stops = 0

    override fun hasVoice() = voice

    override fun audible() = audible

    override fun speak(
        utteranceId: String,
        text: String,
        finished: (String) -> Unit,
    ) {
        spoken += utteranceId to text
        finishers[utteranceId] = finished
    }

    override fun stop() {
        stops++
    }

    fun finish(id: String) = finishers.remove(id)!!.invoke(id)
}

class IosSpeakerTest {
    @Test
    fun noVoiceForTheLanguageIsUnavailableAndSaysNothing() {
        val synthesis = FakeSynthesis(voice = false)
        val speaker = IosSpeaker(synthesis)
        assertFalse(speaker.available.value)
        speaker.speak("t1", "On the shelf.")
        assertTrue(synthesis.spoken.isEmpty())
        assertNull(speaker.speaking.value)
    }

    @Test
    fun aMutedPhoneSaysNothingAndDrawsNoStopLine() {
        val synthesis = FakeSynthesis(audible = false)
        val speaker = IosSpeaker(synthesis)
        speaker.speak("t1", "On the shelf.")
        assertTrue(synthesis.spoken.isEmpty())
        assertNull(speaker.speaking.value)
    }

    @Test
    fun speakingMarksTheTurnUntilItFinishes() {
        val synthesis = FakeSynthesis()
        val speaker = IosSpeaker(synthesis)
        speaker.speak("t1", "On the shelf.")
        assertEquals(listOf("t1" to "On the shelf."), synthesis.spoken)
        assertEquals("t1", speaker.speaking.value)
        synthesis.finish("t1")
        assertNull(speaker.speaking.value)
    }

    @Test
    fun aStaleFinishDoesNotClearTheCurrentTurn() {
        val synthesis = FakeSynthesis()
        val speaker = IosSpeaker(synthesis)
        speaker.speak("t1", "First.")
        speaker.speak("t2", "Second.")
        synthesis.finish("t1")
        assertEquals("t2", speaker.speaking.value)
    }

    @Test
    fun stopSilencesAndClears() {
        val synthesis = FakeSynthesis()
        val speaker = IosSpeaker(synthesis)
        speaker.speak("t1", "On the shelf.")
        speaker.stop()
        assertEquals(1, synthesis.stops)
        assertNull(speaker.speaking.value)
    }
}
