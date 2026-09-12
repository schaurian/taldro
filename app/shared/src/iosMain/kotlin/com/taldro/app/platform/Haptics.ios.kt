package com.taldro.app.platform

/** Stub until 7.5's IosHaptics over UIImpactFeedbackGenerator / UINotificationFeedbackGenerator. */
private object NoHaptics : Haptics {
    override var enabled: Boolean = false

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) = Unit
}

actual fun haptics(): Haptics = NoHaptics
