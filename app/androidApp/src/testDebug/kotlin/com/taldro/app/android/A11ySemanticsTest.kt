package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.auth.VerificationState
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.HomeScope
import com.taldro.app.print.AutoPrintState
import com.taldro.app.print.ItemPrintNote
import com.taldro.app.print.PrintCopy
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.print.PrintNote
import com.taldro.app.print.SendToPanel
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.LOADING
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.screens.DuplicateRow
import com.taldro.app.ui.screens.FindActions
import com.taldro.app.ui.screens.FindPanel
import com.taldro.app.ui.screens.ItemAddedLine
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.screens.ScopeSortRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AddedLine
import com.taldro.app.vm.HomeUiState
import com.taldro.app.vm.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The accessibility semantics the audit cannot infer from the tree alone: what is a heading, what announces
 * itself when it changes, what says which option is on, and what a screen reader must not land on.
 */
@RunWith(RobolectricTestRunner::class)
class A11ySemanticsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { TaldroTheme(darkTheme = false) { Column(Modifier.fillMaxWidth()) { content() } } }
        compose.waitForIdle()
    }

    /** The node, or the nearest ancestor, that is a live region -- TalkBack reads a live region's whole subtree. */
    private fun SemanticsNodeInteraction.liveRegion(): LiveRegionMode? {
        var node: SemanticsNode? = fetchSemanticsNode()
        while (node != null) {
            node.config.getOrNull(SemanticsProperties.LiveRegion)?.let { return it }
            node = node.parent
        }
        return null
    }

    private fun assertPolite(
        what: String,
        node: SemanticsNodeInteraction,
    ) = assertEquals("$what is not a polite live region", LiveRegionMode.Polite, node.liveRegion())

    /** Mutation: drop `.semantics { heading() }` from ScreenHeader's title -> the node is not a heading. */
    @Test
    fun everyScreenTitleIsAHeading() {
        show { ScreenHeader(title = "Settings", backTag = "back", onBack = {}) }
        compose.onNodeWithText("Settings").assert(isHeading())
    }

    /**
     * A switch and its words are one control: the tagged node carries the role, the state AND the name, and a
     * tap anywhere on it toggles. Mutation: restore PrintLabelSwitch's bare `Switch` beside a `Text` -> the
     * tagged node has no text.
     */
    @Test
    fun aSwitchIsOneNamedControlWithItsState() {
        var toggled: Boolean? = null
        show { PrintLabelSwitch(AutoPrintState(printerName = "Werkstatt", on = true), onToggle = { toggled = it }) }
        val node = compose.onNodeWithTag(Tags.PRINT_SWITCH).fetchSemanticsNode()
        assertEquals(Role.Switch, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.On, node.config.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(PrintCopy.SWITCH, A11yAudit.name(node))
        compose.onNodeWithTag(Tags.PRINT_SWITCH).performClick()
        assertEquals(false, toggled)
    }

    /** Mutation: drop the live region from ItemPrintNote -> "Label not printed" appears in silence. */
    @Test
    fun thePrintNoteAnnouncesItself() {
        show { ItemPrintNote(PrintNote.Failed("Label not printed: out of labels"), onPrintAgain = {}) }
        assertPolite("the print note", compose.onNodeWithTag(Tags.ITEM_PRINT_NOTE, useUnmergedTree = true))
    }

    /** Mutation: drop the live region from SendToPanel's sent line -> the count changes in silence. */
    @Test
    fun whatWentToThePrinterAnnouncesItself() {
        show {
            SendToPanel(
                state = SendState(printers = listOf(PRINTER), sent = 3, error = "The printer is offline"),
                onContent = {},
                onShowName = {},
                onLarge = {},
                onSend = {},
            )
        }
        assertPolite("the sent count", compose.onNodeWithTag(Tags.LABELS_SEND_SENT, useUnmergedTree = true))
        assertPolite("the send error", compose.onNodeWithText("The printer is offline", useUnmergedTree = true))
    }

    /** Mutation: drop the live region from DuplicateRow's text column -> the hint appears in silence. */
    @Test
    fun theDuplicateHintAnnouncesItself() {
        show {
            DuplicateRow(
                AccessibilityAuditTest.DUP,
                addCount = 1,
                failed = true,
                adding = false,
                onOpen = {},
                onAdd = {},
                onDismiss = {},
            )
        }
        assertPolite("the duplicate hint", compose.onNodeWithTag(Tags.DUP_LEAD, useUnmergedTree = true))
        assertPolite("the duplicate where", compose.onNodeWithTag(Tags.DUP_WHERE, useUnmergedTree = true))
        assertPolite("the add failure", compose.onNodeWithTag(Tags.DUP_ADD_FAILED, useUnmergedTree = true))
    }

    @Test
    fun theAddedLineAnnouncesItself() {
        show { ItemAddedLine(AddedLine(n = 2), name = "drill", onUndo = {}) }
        assertPolite("the added line", compose.onNodeWithTag(Tags.ITEM_ADDED, useUnmergedTree = true))
    }

    /** Mutation: drop the live region from ErrorBanner's message -> a failed request is silent. */
    @Test
    fun errorsAnnounceThemselves() {
        val error = TaldroError.Network(IllegalStateException("offline"))
        show {
            ErrorBanner(error, tag = "banner", codeTag = "banner.code")
            ErrorLine(error, tag = "line", codeTag = "line.code", message = "Could not load the trash")
        }
        assertPolite("the error banner", compose.onNodeWithText(error.message, useUnmergedTree = true))
        assertPolite("the error line", compose.onNodeWithTag("line", useUnmergedTree = true))
    }

    @Test
    fun theVerificationNoticeAnnouncesItself() {
        show {
            VerificationBanner(
                state = VerificationState(show = true, email = "a@example.com", busy = false, notice = "Sent again"),
                onResend = {},
                bannerTag = "verify",
                resendTag = "verify.resend",
                noticeTag = "verify.notice",
            )
        }
        assertPolite("the verification notice", compose.onNodeWithTag("verify.notice", useUnmergedTree = true))
    }

    /** Mutation: drop the semantics from ProgressHairline -> loading is a nameless 2 dp bar. */
    @Test
    fun loadingIsNamedAndAnnounced() {
        show { ProgressHairline(visible = true) }
        val bar = compose.onNodeWithContentDescription(LOADING, useUnmergedTree = true)
        assertPolite("the loading bar", bar)
    }

    /** Mutation: drop `selected` from Home's ScopeButton -> both scopes read the same to a screen reader. */
    @Test
    fun theChosenScopeIsAnnouncedAsSelected() {
        show {
            ScopeSortRow(
                state = HomeUiState(scope = HomeScope.EVERYTHING),
                onScope = {},
                onSort = {},
                onLayout = {},
            )
        }
        compose.onNodeWithTag(Tags.HOME_SCOPE_ALL).assertIsSelected()
        compose.onNodeWithTag(Tags.HOME_SCOPE_LEVEL).assertIsNotSelected()
    }

    /** Mutation: drop `hideFromAccessibility()` from the look-up scrim -> a full-screen nameless target. */
    @Test
    fun theScrimsAreNotScreenReaderTargets() {
        show {
            LookupPanel(onSubmit = {}, onCamera = {}, onClose = {}, onDirtyChanged = {})
        }
        assertHidden(Tags.SCAN_LOOKUP_SCRIM)
    }

    @Test
    fun theFindScrimIsNotAScreenReaderTarget() {
        show {
            FindPanel(
                state = FindSamples.sure(),
                actions = FindActions(createFromPhoto = {}, tryAnother = {}),
                imageSource = FindSamples.NO_CAMERA,
                codeScanner = null,
                onDirtyChanged = {},
            )
        }
        assertHidden(Tags.FIND_SCRIM)
    }

    private fun assertHidden(tag: String) {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "$tag is reachable by a screen reader",
            node.config.contains(SemanticsProperties.HideFromAccessibility),
        )
    }

    private companion object {
        val PRINTER =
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
    }
}
