package com.taldro.app.fake

import com.taldro.app.platform.SpeechRecogniser
import com.taldro.app.platform.SpeechResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The recogniser every test uses. The real engines are never started in a test: a `SpeechRecognizer` needs a
 * recognition service, an AVD has none, and a test that depended on one would be a test of the emulator image.
 *
 * [gate] makes a listen hang until the test releases it, which is how the "listening" state is observed at
 * all; [answer] is what it then returns.
 */
class FakeSpeechRecogniser(
    available: Boolean = true,
    var answer: SpeechResult = SpeechResult.Text("where is the drill?"),
) : SpeechRecogniser {
    private val mutable = MutableStateFlow(available)
    override val available: StateFlow<Boolean> = mutable.asStateFlow()

    /** Set by a test that wants to observe the listening state before the answer lands. */
    var gate: CompletableDeferred<Unit>? = null

    var listens: Int = 0
        private set

    var cancels: Int = 0
        private set

    fun setAvailable(value: Boolean) {
        mutable.value = value
    }

    override suspend fun listen(): SpeechResult {
        listens += 1
        gate?.await()
        return answer
    }

    override fun cancel() {
        cancels += 1
        gate?.complete(Unit)
    }
}
