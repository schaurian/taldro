package com.taldro.app.vm

import com.taldro.app.api.generated.models.MediaSource
import com.taldro.app.print.PrintCopy
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of label printing (#420), pinned character for character against the web's
 * `ui/web/src/routes/printers/printCopy.ts` -- THE table. If a string here has to change, it changes
 * there first, in the same wave.
 */
class PrintCopyMappingTest {
    /** Mutation (MA4, must-run): change one word of `PrintCopy.SWITCH` -> the first assertion fails. */
    @Test
    fun every_word_of_printing_is_the_web_s_word() {
        assertEquals("Print label", PrintCopy.SWITCH)
        assertEquals("Label sent to Werkstatt", PrintCopy.labelSent("Werkstatt"))
        assertEquals("Waiting for Werkstatt", PrintCopy.waitingFor("Werkstatt"))
        assertEquals("Label not printed: out of labels", PrintCopy.notPrinted("out of labels"))
        assertEquals("Print again", PrintCopy.PRINT_AGAIN)
        assertEquals("Send to Werkstatt", PrintCopy.sendTo("Werkstatt"))
        assertEquals("1 label sent to Werkstatt", PrintCopy.sentCount(1, "Werkstatt"))
        assertEquals("3 labels sent to Werkstatt", PrintCopy.sentCount(3, "Werkstatt"))
        assertEquals("Show name", PrintCopy.SHOW_NAME)
        assertEquals("Large", PrintCopy.LARGE)
        assertEquals("QR code and number", PrintCopy.CONTENT_QR_AND_NUMBER)
        assertEquals("QR code only", PrintCopy.CONTENT_QR_ONLY)
        assertEquals("Number only", PrintCopy.CONTENT_NUMBER_ONLY)
        assertEquals(
            "These labels are too small for a readable QR code. Choose Number only, or load larger labels.",
            PrintCopy.TOO_SMALL,
        )
        assertEquals(
            "500 labels are already waiting for this printer. Cancel some, or bring the printer back online.",
            PrintCopy.QUEUE_FULL,
        )
        assertEquals("Printers are set up in taldro on the web.", PrintCopy.SETUP_ON_WEB)
        assertEquals("Open printer settings", PrintCopy.OPEN_ON_WEB)
        assertEquals("out of labels", PrintCopy.reasonWords("media-empty"))
        assertEquals("labels jammed", PrintCopy.reasonWords("media-jam"))
        assertEquals("the cover is open", PrintCopy.reasonWords("cover-open"))
        assertEquals("the printer is offline", PrintCopy.reasonWords("offline"))
        assertEquals("the labels kept changing", PrintCopy.reasonWords("media_changed"))
        assertEquals("the labels are too small", PrintCopy.reasonWords("label_too_small"))
        assertEquals("nobody has said which labels are loaded", PrintCopy.reasonWords("media_unknown"))
        assertEquals("no printer is set up", PrintCopy.reasonWords("no_printer"))
        assertEquals("toner-low", PrintCopy.reasonWords("toner-low"))
        assertEquals("unknown", PrintCopy.reasonWords(null))
    }

    /**
     * The printers screen's words (the web's `PrintersPage` block of the same table), and `mediaLine`'s
     * millimetres printed the way JavaScript prints them.
     * MUTATION (MP6): `mm` returns `value.toString()` -> "62.0 mm continuous" and the mediaLine assertion fails.
     */
    @Test
    fun every_word_of_the_printers_page_is_the_web_s_word() {
        assertEquals("Printers", PrintCopy.PRINTERS_TITLE)
        assertEquals(
            "No printers yet. taldro-print, a small program on a computer next to the printer, " +
                "fetches the labels and prints them.",
            PrintCopy.PRINTERS_EMPTY,
        )
        assertEquals("Add printer", PrintCopy.ADD_PRINTER)
        assertEquals("Pairing code", PrintCopy.PAIRING_TITLE)
        assertEquals(
            "Run this on the computer the printer is connected to. The code works once, for 10 minutes.",
            PrintCopy.PAIRING_HELP,
        )
        assertEquals("taldro-print pair https://api.x ABCD2345", PrintCopy.pairCommand("https://api.x", "ABCD2345"))
        assertEquals("taldro-print pair <api url> ABCD2345", PrintCopy.pairCommand(null, "ABCD2345"))
        assertEquals("Replace <api url> with the address the taldro app uses.", PrintCopy.PAIRING_NO_URL)
        assertEquals("Use this printer", PrintCopy.USE_PRINTER)
        assertEquals("Remove printer", PrintCopy.REMOVE_PRINTER)
        assertEquals("Remove agent", PrintCopy.REMOVE_AGENT)
        assertEquals("Default", PrintCopy.DEFAULT_BADGE)
        assertEquals("Make default", PrintCopy.MAKE_DEFAULT)
        assertEquals("Online", PrintCopy.ONLINE)
        assertEquals("Offline", PrintCopy.OFFLINE)
        assertEquals("Test print", PrintCopy.TEST_PRINT)
        assertEquals("On the label", PrintCopy.CONTENT_LABEL)
        assertEquals("Loaded labels", PrintCopy.MEDIA_LABEL)
        assertEquals("Which labels are loaded?", PrintCopy.MEDIA_QUESTION)
        assertEquals("Other size", PrintCopy.MEDIA_OTHER)
        assertEquals("Waiting labels", PrintCopy.WAITING_JOBS)
        assertEquals("Cancel", PrintCopy.CANCEL)
        assertEquals("Cancel all", PrintCopy.CANCEL_ALL)
        assertEquals("Name", PrintCopy.NAME_LABEL)
        val roll = PrintCopy.STOCKS.first { it.id == "dk-62" }.media
        val die = PrintCopy.STOCKS.first { it.id == "dk-29x90" }.media
        assertEquals("62 mm continuous, read from the printer", PrintCopy.mediaLine(roll, MediaSource.PRINTER))
        assertEquals("29 × 90 mm, chosen here", PrintCopy.mediaLine(die, MediaSource.MANUAL))
        assertEquals("62 mm continuous, set on that computer", PrintCopy.mediaLine(roll, MediaSource.CUPS))
        assertEquals(
            listOf(
                "Brother DK 62 mm continuous",
                "Brother DK 29 × 90 mm",
                "Brother DK 12 mm continuous",
                "Dymo 11354, 57 × 32 mm",
                "Dymo 99012, 36 × 89 mm",
                "Dymo 99014, 54 × 101 mm",
                "12 mm tape",
                "19 mm tape",
                "24 mm tape",
            ),
            PrintCopy.STOCKS.map { it.label },
        )
        assertEquals("dk-29x90", PrintCopy.stockOf(die)?.id)
    }
}
