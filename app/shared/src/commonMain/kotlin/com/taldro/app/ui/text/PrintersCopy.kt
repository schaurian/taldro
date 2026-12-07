package com.taldro.app.ui.text

/**
 * The printers screen's words that the web does not have. `PrintCopy` is the web's table mapped one to one;
 * these are the app's own: the hub tile, and the confirmation the web skips before a removal (the app asks,
 * because a phone's tap lands where a mouse's click would not).
 */
object PrintersCopy {
    const val HUB_SENTENCE = "Label printers, their settings and the labels waiting."

    /** Settings' door into the Printers screen; the web's settings card links the same page. */
    const val OPEN_PRINTERS = "Open printers"
    const val KEEP = "Keep"
    const val SAVE_NAME = "Save name"
    const val LOADING = "Looking for printers…"

    fun confirmRemovePrinter(name: String) = "Remove $name? Its waiting labels go with it."

    fun confirmRemoveAgent(name: String) =
        "Remove $name? It stops printing at once, and its printers and their waiting labels go with it."

    fun agentLine(
        name: String,
        version: String,
    ) = "$name · taldro-print $version"

    fun queueLine(
        queue: String,
        makeModel: String?,
    ) = if (makeModel.isNullOrEmpty()) queue else "$queue · $makeModel"
}
