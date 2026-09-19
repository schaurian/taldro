package com.taldro.app.platform

/**
 * Whether the person wants a photograph of a new item drafted automatically -- stored as a TRI-STATE.
 *
 * `null` is "never chosen", and it is a different fact from `false`. The spec's default is ON, but only where
 * the server has AI at all (`com.taldro.app.ai.autoDraftEnabled`), so "never chosen" has to survive a launch
 * against a server with no provider and still mean ON when the person points the app at one that has it.
 * A boolean with a default would have answered that first launch and never asked again.
 *
 * It is written as a STRING rather than a boolean for the same reason: an unrecognised value degrades to
 * "never chosen" instead of to `false`, so a store written by a future version does not silently read as a
 * choice this person never made.
 */
interface AiPreference {
    fun read(): Boolean?

    fun write(on: Boolean)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: Boolean? = null,
    ) : AiPreference {
        override fun read(): Boolean? = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "ai_auto_draft"
        const val ON: String = "on"
        const val OFF: String = "off"

        fun fromWire(wire: String?): Boolean? =
            when (wire) {
                ON -> true
                OFF -> false
                else -> null
            }

        fun toWire(on: Boolean): String = if (on) ON else OFF
    }
}

expect fun aiPreference(): AiPreference
