package com.taldro.app.print

/**
 * Label printing's words (#420), mapped one to one from the web's
 * `ui/web/src/routes/printers/printCopy.ts`, THE table. Nothing here is written anew;
 * `PrintCopyMappingTest` pins every literal.
 */
object PrintCopy {
    const val SWITCH = "Print label"
    const val PRINT_AGAIN = "Print again"
    const val SHOW_NAME = "Show name"
    const val LARGE = "Large"
    const val CONTENT_QR_AND_NUMBER = "QR code and number"
    const val CONTENT_QR_ONLY = "QR code only"
    const val CONTENT_NUMBER_ONLY = "Number only"
    const val TOO_SMALL =
        "These labels are too small for a readable QR code. Choose Number only, or load larger labels."
    const val QUEUE_FULL =
        "500 labels are already waiting for this printer. Cancel some, or bring the printer back online."
    const val SETUP_ON_WEB = "Printers are set up in taldro on the web."
    const val OPEN_ON_WEB = "Open printer settings"

    fun labelSent(printer: String) = "Label sent to $printer"

    fun waitingFor(printer: String) = "Waiting for $printer"

    fun notPrinted(reason: String) = "Label not printed: $reason"

    fun sendTo(printer: String) = "Send to $printer"

    fun sentCount(
        n: Int,
        printer: String,
    ) = if (n == 1) "1 label sent to $printer" else "$n labels sent to $printer"

    private val REASONS =
        mapOf(
            "media-empty" to "out of labels",
            "media-jam" to "labels jammed",
            "cover-open" to "the cover is open",
            "offline" to "the printer is offline",
            "media_changed" to "the labels kept changing",
            "label_too_small" to "the labels are too small",
            "media_unknown" to "nobody has said which labels are loaded",
            "no_printer" to "no printer is set up",
        )

    /** A CUPS reason (without its severity) or a server reason, in words; unknown ones as they are. */
    fun reasonWords(reason: String?): String = if (reason.isNullOrEmpty()) "unknown" else REASONS[reason] ?: reason
}
