package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.print.AutoPrintState
import com.taldro.app.print.ItemPrintNote
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.print.PrintNote
import com.taldro.app.print.SendToPanel
import com.taldro.app.ui.Tags
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SendState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Label printing's three surfaces (#420): the switch, the item's note, Send to. */
@RunWith(RobolectricTestRunner::class)
class PrintSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val printer =
        Printer(
            agentId = "a",
            content = LabelContent.QR_AND_NUMBER,
            fits = true,
            id = "p",
            isDefault = true,
            name = "Werkstatt",
            online = true,
            queue = "QL700",
            showName = true,
            waiting = 0,
        )

    /** Mutation: `if (!state.showSwitch) return` dropped from `PrintLabelSwitch` -> the switch node exists. */
    @Test
    fun no_printer_composes_no_switch() {
        compose.setContent { TaldroTheme(darkTheme = false) { PrintLabelSwitch(AutoPrintState(), onToggle = {}) } }
        compose.onNodeWithTag(Tags.PRINT_SWITCH).assertDoesNotExist()
    }

    @Test
    fun a_printer_shows_print_label_and_the_switch_toggles() {
        var toggled: Boolean? = null
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                PrintLabelSwitch(AutoPrintState(printerName = "Werkstatt", on = true), onToggle = { toggled = it })
            }
        }
        compose.onNodeWithText("Print label").assertIsDisplayed()
        compose.onNodeWithTag(Tags.PRINT_SWITCH).performClick()
        compose.waitForIdle()
        assertEquals(false, toggled)
    }

    /** Mutation (MA7's screen half): the `is PrintNote.Failed` button dropped -> no Print again node. */
    @Test
    fun a_failed_note_offers_print_again_and_a_sent_one_does_not() {
        var again = 0
        var note: PrintNote by mutableStateOf<PrintNote>(PrintNote.Failed("Label not printed: out of labels"))
        compose.setContent { TaldroTheme(darkTheme = false) { ItemPrintNote(note, onPrintAgain = { again++ }) } }
        compose.onNodeWithTag(Tags.ITEM_PRINT_NOTE).assertIsDisplayed()
        compose.onNodeWithText("Label not printed: out of labels").assertIsDisplayed()
        compose.onNodeWithTag(Tags.ITEM_PRINT_AGAIN).performClick()
        compose.waitForIdle()
        assertEquals(1, again)
        note = PrintNote.Sent("Label sent to Werkstatt")
        compose.waitForIdle()
        compose.onNodeWithText("Label sent to Werkstatt").assertIsDisplayed()
        compose.onNodeWithTag(Tags.ITEM_PRINT_AGAIN).assertDoesNotExist()
    }

    @Test
    fun send_to_names_the_printer_and_counts_what_went_out() {
        var sent = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SendToPanel(
                    state = SendState(printers = listOf(printer), sent = 3),
                    onContent = {},
                    onShowName = {},
                    onLarge = {},
                    onSend = { sent++ },
                )
            }
        }
        compose.onNodeWithText("Send to Werkstatt").performClick()
        compose.waitForIdle()
        assertEquals(1, sent)
        compose.onNodeWithText("3 labels sent to Werkstatt").assertIsDisplayed()
    }

    @Test
    fun no_printer_composes_no_send_to() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SendToPanel(state = SendState(), onContent = {}, onShowName = {}, onLarge = {}, onSend = {})
            }
        }
        compose.onNodeWithTag(Tags.LABELS_SEND_TO).assertDoesNotExist()
    }
}
