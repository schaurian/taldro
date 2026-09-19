package com.taldro.app.platform

/**
 * Whether an answer is read aloud, remembered per device.
 *
 * Shaped like [ThemePreference] and [HomePreference]: one synchronous read at construction, one synchronous
 * write per tap, its own store that no sign-out wipe reaches. How somebody likes to be told an answer is not a
 * credential and has nothing to do with the session record spec 6.2 pins.
 *
 * A plain Boolean, not slice 1's tri-state [AiPreference]: that one defaults ON where the server has AI and
 * OFF where it does not, so "never chosen" is a third fact. This one is off everywhere until it is turned on.
 */
interface SpeakPreference {
    fun read(): Boolean

    fun write(on: Boolean)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: Boolean = false,
    ) : SpeakPreference {
        override fun read(): Boolean = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "ai_speak_answers"
        const val ON: String = "on"
        const val OFF: String = "off"

        /** Anything this version does not recognise -- including a value a later one wrote -- is off. */
        fun fromWire(wire: String?): Boolean = wire == ON

        fun toWire(on: Boolean): String = if (on) ON else OFF
    }
}

expect fun speakPreference(): SpeakPreference
