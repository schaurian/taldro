package com.taldro.app.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanReceiver
import com.taldro.app.ui.Tags
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second form (spec 9.3): sign in against the canned engine, then resolve one broadcast scan as
 * `Resolved.Unknown`. Task 8 adds `resolve.sheet`, and with it the four sheet behaviours that exist nowhere but
 * on a device — the `resolve.handle` drag, Back, the queued chip over a dirty name field, and the latch that
 * keeps **Create** from writing twice. Flow 06 asserts the same four against staging; these run without it.
 *
 * The engine must be installed *before* `MainActivity` exists, because `TaldroApplication.graph(extras)`
 * reads `DebugGraph.engineOverride` while it builds the graph. JUnit4 runs `@Rule`s **outside** `@Before`
 * (`withRules(withAfters(withBefores(method)))`), so task 1's `createAndroidComposeRule<MainActivity>()` would
 * launch the Activity first and the app would talk to the real OkHttp engine at `BaseUrl.DEFAULT`.
 * `createEmptyComposeRule()` plus an explicit `ActivityScenario.launch` in `@Before` is the order that works —
 * the pattern task 14's `TestTagAuditTest` uses for the same reason.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launchAgainstTheCannedApi() {
        DebugGraph.engineOverride = SmokeApi.engine()
        // A base_url no earlier launch has used does two things. It matches no stored session, so the
        // `tal_smoke` token the last run left in DataStore is dropped and this test always starts on SignIn
        // (spec 9.3); without it the second connectedDebugAndroidTest restores that session, opens straight on
        // Scan and never sees signin.root. And it differs from every earlier launch's extras, so
        // TaldroApplication.graph builds a fresh graph over the engine installed above, even when another class
        // (DebugInjectorTest) launched MainActivity first in this process.
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("base_url", "https://smoke-${System.nanoTime()}.taldro.test")
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        // Never leave a gated request suspended: the next test's graph shares this process.
        SmokeApi.createGate?.complete(Unit)
        SmokeApi.createGate = null
        SmokeApi.createRefused = false
        scenario.close()
        DebugGraph.engineOverride = null
    }

    @Test
    fun signs_in_and_a_broadcast_scan_resolves_as_unknown() {
        signIn()
        scan("smoke-unknown-tag")
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).assertIsDisplayed()
        // The state in English since redesign step 5; `scan.state` still carries the machine's own name.
        compose.onNodeWithTag(Tags.RESOLVE_VARIANT).assertTextEquals("This tag is not used yet")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).assertIsDisplayed()
    }

    /** Spec 3.3's drag and 4.3's Back, the two behaviours the sheet has that no unit test can reach. */
    @Test
    fun the_handle_drag_expands_the_sheet_and_back_dismisses_it() {
        signIn()
        scan("smoke-handle-tag")
        awaitState("Resolved.Unknown")
        // The `Unknown` variant asks for focus as it opens, so on an AVD that shows a soft keyboard the sheet
        // is already at full height when this arrives — and since #72 the handle advertises the height the
        // sheet renders rather than the drag flag, so what it offers there is `collapse`. Come down first, by
        // that action (it clears focus, the keyboard goes, and the inset falling to zero is what brings the
        // sheet back to 45 %), and the drag below starts from the collapsed height whichever way this
        // environment renders the field. This class cannot infer that no keyboard is up from [back] reaching
        // the sheet: that call goes straight to the dispatcher, which never gives an IME the first refusal.
        collapseIfTheKeyboardHasTheSheetAtFullHeight()
        compose
            .onNodeWithTag(Tags.RESOLVE_HANDLE)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).performTouchInput { swipeUp() }
        compose.waitForIdle()
        // The sheet is at full height now, which is what the `collapse` action replacing `expand` records.
        compose
            .onNodeWithTag(Tags.RESOLVE_HANDLE)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).assertIsDisplayed()

        // 4.3: Back with the sheet open dismisses the sheet, and the state returns to Idle.
        back()
        awaitState("Idle")
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SCAN_ROOT).assertIsDisplayed()
    }

    /** Spec 5.9: a scan over a dirty context waits behind *this* sheet, and the typed name survives it. */
    @Test
    fun a_scan_while_the_name_field_has_text_waits_behind_the_sheet() {
        signIn()
        scan("smoke-queued-tag")
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).performTextInput("queued name")

        scan("smoke-waiting-tag")
        awaitState("Queued")
        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).assertTextContains("queued name")
        // 9f drops every input but Create, Dismiss and Back, so the sheet disables what it drops and keeps the
        // two controls that release the waiting scan live.
        compose.onNodeWithTag(Tags.RESOLVE_ATTACH).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).assertIsEnabled()

        // 4.4: Back on this variant discards the typed name, which releases the scan into a clean context.
        back()
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertDoesNotExist()
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
    }

    /**
     * Spec 5.9, the other half of the case above: **Create** must send the write AND let the waiting scan
     * through, "in the same transition". The reducer always did (`ScanMachineTest.createWhileAScanIsQueued…`);
     * what did not was the sheet, which kept reporting `ScanContext.dirty` for the whole POST because the name
     * was still in the field. The released scan was then reduced against a dirty context, `resolved × Scanned`
     * queued it again, and the chip came straight back — e2e flow 06 failed on exactly this, 15 s later.
     */
    @Test
    fun create_releases_the_scan_waiting_behind_the_sheet() {
        signIn()
        scan("smoke-release-tag")
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).performTextInput("drill")

        scan("smoke-release-waiting")
        awaitState("Queued")
        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertIsDisplayed()

        compose.onNodeWithTag(Tags.RESOLVE_CREATE).performClick()

        // The waiting tag is not the one just created on, so it resolves as an `Unknown` of its own — and the
        // chip is gone, because nothing is waiting any more.
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodesWithTag(Tags.SCAN_QUEUED_CHIP)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertDoesNotExist()
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
    }

    /**
     * The sheet stays on `Unknown` for the whole POST, so nothing but this latch stops a second tap from
     * opening a second row — whose write the first one has already beaten to the tag (409 `tag_taken`), leaving
     * a refused row for a create that succeeded. The gate holds the POST open so the latch can be seen.
     */
    @Test
    fun create_cannot_be_tapped_twice_while_its_write_is_running() {
        signIn()
        scan("smoke-create-tag")
        awaitState("Resolved.Unknown")
        val gate = CompletableDeferred<Unit>()
        SmokeApi.createGate = gate

        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).performTextInput("drill")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).assertIsEnabled()
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).performClick()

        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodesWithTag(Tags.RESOLVE_PROGRESS)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).assertIsNotEnabled()
        gate.complete(Unit)
    }

    /**
     * A refusal is an ANSWER. `SheetModel.error` was built from `RowStatus.Failed` alone, so a create the
     * server answered 409 `tag_taken` — what a trashed hit carrying three tags gets when a live item already
     * holds one of them — raised no banner; and since the arrival of an error is the sheet's only reset of its
     * `sent` latch, **Create** stayed dead with the typed name still in the field until the 8 s auto-dismiss
     * threw both away. The person was told nothing and could do nothing.
     */
    @Test
    fun a_refused_create_says_so_and_leaves_the_sheet_usable() {
        signIn()
        SmokeApi.createRefused = true
        scan("smoke-refused-tag")
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).performTextInput("drill")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).performClick()

        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.RESOLVE_ERROR).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.RESOLVE_ERROR).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_ERROR_CODE).assertTextEquals("tag_taken")
        // And the name is still there to send somewhere else, on a button that will take it.
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).assertTextContains("drill")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE).assertIsEnabled()
    }

    /**
     * 4.3 and 5.9: the scrim, **Dismiss** and Back are one gesture as far as a WAITING scan is concerned.
     * `Queued × Dismiss` and `Queued × Back` both answer `Idle`, so a queued scan survives only the settle
     * `sheetBack` tries first — and the Dismiss button did not go through it, so tapping it threw the waiting
     * scan away in silence while Back performed it.
     */
    @Test
    fun dismiss_does_not_throw_away_the_scan_waiting_behind_the_sheet() {
        signIn()
        scan("smoke-dismiss-tag")
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).performTextInput("queued name")

        scan("smoke-dismiss-waiting")
        awaitState("Queued")
        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertIsDisplayed()

        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).performClick()

        // The waiting scan is performed, not dropped: the sheet comes back on the tag that was waiting.
        awaitState("Resolved.Unknown")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_QUEUED_CHIP).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
    }

    // --- the steps every case above is built from ---

    private fun signIn() {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SIGNIN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        // The brand lockup, mark and wordmark, opens the screen on every client (web AuthPanel does the same).
        compose.onNodeWithText("taldro").assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextInput("smoke@taldro.test")
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextInput("correct horse")
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()

        // One inventory, so the Main graph opens straight on Scan (4.2).
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")
    }

    /**
     * A no-op where no soft keyboard appears, so this reads the same on a hardware-keyboard AVD as on one that
     * pops an IME for the auto-focused name field. `SheetHandleTest` pins the collapse itself, with `imeVisible`
     * as a parameter; here it is only the precondition of the drag.
     */
    private fun collapseIfTheKeyboardHasTheSheetAtFullHeight() {
        if (!handleOffers(SemanticsActions.Collapse)) return
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).performSemanticsAction(SemanticsActions.Collapse)
        compose.waitUntil(TIMEOUT_MS) { handleOffers(SemanticsActions.Expand) }
    }

    private fun handleOffers(action: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>>): Boolean =
        compose
            .onNodeWithTag(Tags.RESOLVE_HANDLE)
            .fetchSemanticsNode()
            .config
            .getOrNull(action) != null

    private fun scan(tag: String) {
        InstrumentationRegistry.getInstrumentation().targetContext.sendBroadcast(
            Intent(DebugScanReceiver.ACTION)
                .setPackage(context.packageName)
                .putExtra(DebugScanReceiver.EXTRA_TAG, tag),
        )
    }

    /** `scan.state` is the debug node that renders `ScanState.name` verbatim (5.2). */
    private fun awaitState(name: String) {
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodesWithTag(Tags.SCAN_STATE)
                .fetchSemanticsNodes()
                .any { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == name } == true
                }
        }
    }

    /** The system Back gesture, through the dispatcher the sheet's `BackHandler` registers with. */
    private fun back() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        /**
         * Generous, because the e2e AVD is a software-rendered emulator that shares its host: one run of this
         * class timed out at 10 s inside the first `awaitState` — before any assertion — and passed unchanged
         * on the next run. A wait that is too short here reports a starved emulator as a defect.
         */
        const val TIMEOUT_MS = 20_000L
    }
}
