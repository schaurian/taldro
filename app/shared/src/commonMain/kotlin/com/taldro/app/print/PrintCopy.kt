package com.taldro.app.print

import com.taldro.app.api.generated.models.Media
import com.taldro.app.api.generated.models.MediaKind
import com.taldro.app.api.generated.models.MediaSource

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

    const val PRINTERS_TITLE = "Printers"
    const val PRINTERS_EMPTY =
        "No printers yet. taldro-print, a small program on a computer next to the printer, fetches the labels and hands them to CUPS."
    const val ADD_PRINTER = "Add printer"
    const val PAIRING_TITLE = "Pairing code"
    const val PAIRING_HELP =
        "Run this on the computer the printer is connected to. The code works once, for 10 minutes."
    const val PAIRING_NO_URL = "Replace <api url> with the address the taldro app uses."
    const val USE_PRINTER = "Use this printer"
    const val REMOVE_PRINTER = "Remove printer"
    const val REMOVE_AGENT = "Remove agent"
    const val DEFAULT_BADGE = "Default"
    const val MAKE_DEFAULT = "Make default"
    const val ONLINE = "Online"
    const val OFFLINE = "Offline"
    const val TEST_PRINT = "Test print"
    const val CONTENT_LABEL = "On the label"
    const val MEDIA_LABEL = "Loaded labels"
    const val MEDIA_QUESTION = "Which labels are loaded?"
    const val MEDIA_OTHER = "Other size"
    const val SOURCE_PRINTER = "read from the printer"
    const val SOURCE_CUPS = "set in CUPS"
    const val SOURCE_MANUAL = "chosen here"
    const val WAITING_JOBS = "Waiting labels"
    const val CANCEL = "Cancel"
    const val CANCEL_ALL = "Cancel all"

    /** The web's literal `label="Name"` on the printer's name field. */
    const val NAME_LABEL = "Name"

    fun pairCommand(
        apiUrl: String?,
        code: String,
    ) = "taldro-print pair ${apiUrl ?: "<api url>"} $code"

    /** `62 mm continuous, read from the printer` / `29 × 90 mm, chosen here`; `62`, never Kotlin's `62.0`. */
    fun mediaLine(
        media: Media,
        source: MediaSource,
    ): String {
        val length = media.lengthMm
        val size = if (length == null) "${mm(media.widthMm)} mm continuous" else "${mm(media.widthMm)} × ${mm(length)} mm"
        val from =
            when (source) {
                MediaSource.PRINTER -> SOURCE_PRINTER
                MediaSource.CUPS -> SOURCE_CUPS
                MediaSource.MANUAL -> SOURCE_MANUAL
            }
        return "$size, $from"
    }

    /** A millimetre value as JavaScript prints it: whole numbers without a decimal point. */
    private fun mm(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else value.toString()

    /** One loadable stock of the spec's list (*Automatic label fit*, 3). */
    data class Stock(
        val id: String,
        val label: String,
        val media: Media,
    )

    private fun roll(w: Float) = Media(kind = MediaKind.CONTINUOUS, widthMm = w, lengthMm = null)

    private fun die(
        w: Float,
        l: Float,
    ) = Media(kind = MediaKind.DIE_CUT, widthMm = w, lengthMm = l)

    /** The web's `STOCKS`, in its order: what an owner may say is loaded when the agent reports nothing. */
    val STOCKS: List<Stock> =
        listOf(
            Stock("dk-62", "Brother DK 62 mm continuous", roll(62f)),
            Stock("dk-29x90", "Brother DK 29 × 90 mm", die(29f, 90f)),
            Stock("dk-12", "Brother DK 12 mm continuous", roll(12f)),
            Stock("dymo-11354", "Dymo 11354, 57 × 32 mm", die(57f, 32f)),
            Stock("dymo-99012", "Dymo 99012, 36 × 89 mm", die(36f, 89f)),
            Stock("dymo-99014", "Dymo 99014, 54 × 101 mm", die(54f, 101f)),
            Stock("tape-12", "12 mm tape", roll(12f)),
            Stock("tape-19", "19 mm tape", roll(19f)),
            Stock("tape-24", "24 mm tape", roll(24f)),
        )

    /** The stock an owner's choice matches, by width and length as the web's `MediaChoice` compares them. */
    fun stockOf(media: Media?): Stock? =
        media?.let { m -> STOCKS.firstOrNull { it.media.widthMm == m.widthMm && it.media.lengthMm == m.lengthMm } }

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
