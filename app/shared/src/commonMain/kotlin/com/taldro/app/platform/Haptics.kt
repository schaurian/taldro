package com.taldro.app.platform

/** The only haptic vocabulary the UI has (spec 3.4). Every one of these has a visible twin. */
enum class Feedback { RESOLVED, ADDED, CORRECTED, REFUSED, NEUTRAL, ERROR }

interface Haptics {
    /** `Settings › Haptics` (task 13) writes this; a disabled Haptics plays nothing and never makes a sound. */
    var enabled: Boolean

    /** `intensity` scales ADDED with the Stow session count (3.4); every other feedback ignores it. */
    fun play(
        feedback: Feedback,
        intensity: Float = 1f,
    )
}

expect fun haptics(): Haptics
