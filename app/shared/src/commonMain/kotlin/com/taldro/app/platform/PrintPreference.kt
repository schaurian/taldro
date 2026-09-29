package com.taldro.app.platform

/**
 * The **Print label** switch's last position on THIS device (spec *Printing*: "the last choice
 * remembered per device"). A tri-state for the reason [AiPreference] is one: `null` is "never
 * chosen", which reads as ON, and a value this version does not recognise degrades to it.
 */
interface PrintPreference {
    fun read(): Boolean?

    fun write(on: Boolean)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk. */
    class InMemory(
        private var stored: Boolean? = null,
    ) : PrintPreference {
        override fun read(): Boolean? = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "print_on_save"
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

expect fun printPreference(): PrintPreference
