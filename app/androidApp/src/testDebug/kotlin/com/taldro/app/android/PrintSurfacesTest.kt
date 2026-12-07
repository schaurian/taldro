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
import com.taldro.app.ui.screens.LabelsScreen
import com.taldro.app.ui.screens.PrintContents
import com.taldro.app.ui.screens.PrintersRow
import com.taldro.app.ui.text.PrintersCopy
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.LabelsUiState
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

    /**
     * Parity #5: more than one printer composes the chooser, and a tap picks one.
     * MUTATION (MU1): the `state.printers.size > 1` block dropped -> no chooser node.
     */
    @Test
    fun two_printers_compose_the_chooser() {
        var picked: String? = null
        val second = printer.copy(id = "q", name = "Büro", isDefault = false)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SendToPanel(
                    state = SendState(printers = listOf(printer, second)),
                    onContent = {},
                    onShowName = {},
                    onLarge = {},
                    onSend = {},
                    onPrinter = { picked = it },
                )
            }
        }
        compose.onNodeWithTag(Tags.LABELS_SEND_PRINTER).assertIsDisplayed()
        compose.onNodeWithText("Büro").performClick()
        compose.waitForIdle()
        assertEquals("q", picked)
    }

    @Test
    fun one_printer_composes_no_chooser() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SendToPanel(
                    state = SendState(printers = listOf(printer)),
                    onContent = {},
                    onShowName = {},
                    onLarge = {},
                    onSend = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.LABELS_SEND_PRINTER).assertDoesNotExist()
    }

    /**
     * Parity #2: a viewer is offered no **Print labels for contents**; an editor is.
     * MUTATION (MU2, must-run): `!editable ||` dropped from `PrintContents` -> the viewer sees the entry.
     */
    @Test
    fun a_viewer_sees_no_print_contents_entry() {
        var editable by mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = false) { PrintContents(editable = editable, childIds = listOf("a"), onOpen = {}) }
        }
        compose.onNodeWithTag(Tags.ITEM_PRINT_CONTENTS).assertDoesNotExist()
        editable = true
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.ITEM_PRINT_CONTENTS).assertIsDisplayed()
    }

    /**
     * Parity #2: until **Create** is pressed the sheet offers Create, not Print, and the press is the only way
     * to mint. MUTATION (MU3): the `!state.started` branch dropped -> no create node.
     */
    @Test
    fun the_sheet_asks_before_it_mints() {
        var created = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LabelsScreen(
                    state = LabelsUiState(count = 2),
                    onBack = {},
                    onStartAt = {},
                    onPrint = {},
                    onCreate = { created++ },
                )
            }
        }
        compose.onNodeWithTag(Tags.LABELS_PRINT).assertDoesNotExist()
        compose.onNodeWithText("Create 2 tags").performClick()
        compose.waitForIdle()
        assertEquals(1, created)
    }

    /**
     * Parity #9: the printers row is an owner's, and it opens the app's own Printers screen -- no longer the web.
     * MUTATION (MU4): `if (!isOwner) return` dropped from `PrintersRow` -> the editor sees the row.
     * MUTATION (MU5): `onClick = onOpen` replaced by `onClick = {}` -> the tap opens nothing.
     */
    @Test
    fun printers_row_is_an_owners_and_opens_the_printers_screen() {
        var owner by mutableStateOf(false)
        var opened = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) { PrintersRow(isOwner = owner, onOpen = { opened++ }) }
        }
        compose.onNodeWithText(PrintersCopy.HUB_SENTENCE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_PRINTERS_OPEN).assertDoesNotExist()
        owner = true
        compose.waitForIdle()
        compose.onNodeWithText(PrintersCopy.HUB_SENTENCE).assertIsDisplayed()
        compose.onNodeWithText("on the web", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_PRINTERS_OPEN).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
    }
        compose.onNodeWithText("Printers are set up in taldro on the web.").assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_PRINTERS_OPEN).assertDoesNotExist()
        owner = true
        compose.waitForIdle()
        compose.onNodeWithText("Printers are set up in taldro on the web.").assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_PRINTERS_OPEN).assertIsDisplayed()
    }
}
