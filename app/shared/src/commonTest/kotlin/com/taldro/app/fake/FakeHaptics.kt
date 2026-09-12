package com.taldro.app.fake

import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics

/** Records every play() in order, whether or not enabled, so pipeline tests (task 7) assert the haptic table. */
class FakeHaptics : Haptics {
    override var enabled: Boolean = true

    private val calls = mutableListOf<Pair<Feedback, Float>>()
    val played: List<Pair<Feedback, Float>> get() = calls.toList()

    fun playedFeedback(): List<Feedback> = calls.map { it.first }

    fun clear() = calls.clear()

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) {
        calls += feedback to intensity
    }
}
