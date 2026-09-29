package com.taldro.app.vm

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
}
