package com.taldro.app.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * On-device speech to text, or nothing.
 *
 * WHAT DECIDES [available], and why each part of it is required:
 *  - **API 33.** `createOnDeviceSpeechRecognizer` and `isOnDeviceRecognitionAvailable` arrived in Android 13.
 *    `minSdk` here is 28, so on Android 9 to 12 this app has no microphone at all. There is no fallback: the
 *    fallback would be `createSpeechRecognizer`, which on most phones is Google's service and sends the audio
 *    away.
 *  - **An on-device recogniser exists**, which `isOnDeviceRecognitionAvailable` answers.
 *  - **This phone's language is INSTALLED on it.** `checkRecognitionSupport` distinguishes
 *    `installedOnDeviceLanguages` from `supportedOnDeviceLanguages`, and only the first is usable now. This
 *    class deliberately does NOT call `triggerModelDownload`: fetching a speech model onto somebody's phone
 *    because they tapped a microphone is a surprise, and a silent one. Matching is on the LANGUAGE subtag, not
 *    the full tag: a device with `en-US` installed hears English spoken by somebody whose phone is `en-GB`.
 *  - **No network error has come back.** `EXTRA_PREFER_OFFLINE` is set as well, and it is a request rather
 *    than a guarantee -- which is exactly why the decision does not rest on it. If an on-device recogniser
 *    answers `ERROR_NETWORK`, `ERROR_NETWORK_TIMEOUT`, `ERROR_SERVER` or `ERROR_SERVER_DISCONNECTED`, then it
 *    was not doing the recognition on the device, and [available] goes false for the rest of the process
 *    rather than trying again.
 *
 * The permission request lives in [rememberSpeechRecogniser], not here: a launcher needs a composition, and
 * this object outlives any one call.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class AndroidSpeechRecogniser(
    private val context: Context,
) : SpeechRecogniser {
    private val mutable = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = mutable.asStateFlow()

    /** The composition holds the launcher; this is how a `listen` asks it to run. */
    internal val permissionRequests = Channel<Unit>(Channel.CONFLATED)
    private var permission: CompletableDeferred<Boolean>? = null

    /** Set by [cancel] so the `ERROR_CLIENT` a cancel produces is not reported as a failure. */
    @Volatile
    private var cancelling = false

    private var active: SpeechRecognizer? = null

    internal fun onPermissionResult(granted: Boolean) {
        permission?.complete(granted)
    }

    /** Called once from the composition. Asynchronous, so the control is absent until this has answered. */
    internal suspend fun resolveAvailability() {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            mutable.value = false
            return
        }
        mutable.value = withContext(Dispatchers.Main) { languageIsInstalled() }
    }

    override suspend fun listen(): SpeechResult {
        if (!mutable.value) return SpeechResult.Unavailable
        if (!granted() && !requestPermission()) return SpeechResult.PermissionDenied
        cancelling = false
        return withContext(Dispatchers.Main) { listenOnMain() }
    }

    override fun cancel() {
        cancelling = true
        Handler(Looper.getMainLooper()).post { active?.cancel() }
    }

    private fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private suspend fun requestPermission(): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        permission = deferred
        permissionRequests.trySend(Unit)
        return deferred.await()
    }

    private suspend fun languageIsInstalled(): Boolean {
        val recogniser = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        return try {
            val language = Locale.getDefault().language
            suspendCancellableCoroutine { continuation ->
                recogniser.checkRecognitionSupport(
                    intent(),
                    context.mainExecutor,
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                            val installed =
                                recognitionSupport.installedOnDeviceLanguages.any {
                                    Locale.forLanguageTag(it).language == language
                                }
                            continuation.resume(installed)
                        }

                        override fun onError(error: Int) = continuation.resume(false)
                    },
                )
            }
        } finally {
            recogniser.destroy()
        }
    }

    private suspend fun listenOnMain(): SpeechResult {
        val recogniser = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        active = recogniser
        return try {
            suspendCancellableCoroutine { continuation ->
                recogniser.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onResults(results: Bundle) {
                            val words =
                                results
                                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    .orEmpty()
                            continuation.resume(
                                if (words.isBlank()) SpeechResult.NoSpeech else SpeechResult.Text(words),
                            )
                        }

                        override fun onError(error: Int) = continuation.resume(resultOf(error))

                        override fun onReadyForSpeech(params: Bundle?) = Unit

                        override fun onBeginningOfSpeech() = Unit

                        override fun onRmsChanged(rmsdB: Float) = Unit

                        override fun onBufferReceived(buffer: ByteArray?) = Unit

                        override fun onEndOfSpeech() = Unit

                        override fun onPartialResults(partialResults: Bundle) = Unit

                        override fun onEvent(
                            eventType: Int,
                            params: Bundle?,
                        ) = Unit
                    },
                )
                continuation.invokeOnCancellation { recogniser.cancel() }
                recogniser.startListening(intent())
            }
        } finally {
            active = null
            recogniser.destroy()
        }
    }

    private fun resultOf(error: Int): SpeechResult =
        when {
            cancelling -> SpeechResult.Cancelled
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                SpeechResult.NoSpeech

            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechResult.PermissionDenied
            error in OFF_DEVICE -> {
                // An ON-DEVICE recogniser cannot have a network problem. If it reports one it was not doing
                // the recognition here, and the honest answer is to stop offering the control.
                mutable.value = false
                SpeechResult.Unavailable
            }

            error in NOT_ON_DEVICE -> {
                mutable.value = false
                SpeechResult.Unavailable
            }

            else -> SpeechResult.Failed
        }

    private fun intent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            // A request, not a guarantee -- see the class KDoc. Set anyway, because it costs nothing and is
            // the documented way to ask.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

    private companion object {
        val OFF_DEVICE =
            setOf(
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            )
        val NOT_ON_DEVICE =
            setOf(
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
            )
    }
}

/** Below API 33 there is no on-device recogniser to ask for, so this app has no microphone there at all. */
private object NoSpeechRecogniser : SpeechRecogniser {
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    override suspend fun listen(): SpeechResult = SpeechResult.Unavailable

    override fun cancel() = Unit
}

@Composable
actual fun rememberSpeechRecogniser(): SpeechRecogniser {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return NoSpeechRecogniser
    val context = LocalContext.current
    val recogniser = remember(context) { AndroidSpeechRecogniser(context) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            recogniser.onPermissionResult(granted)
        }
    LaunchedEffect(recogniser) {
        recogniser.resolveAvailability()
        recogniser.permissionRequests.receiveAsFlow().collect {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    return recogniser
}
