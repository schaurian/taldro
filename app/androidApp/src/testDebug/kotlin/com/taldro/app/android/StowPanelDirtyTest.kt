package com.taldro.app.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.StowPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Spec 5.9 on the one screen that has to hold it: a rename field holding unsaved text keeps `ScanContext` dirty,
 * so a scan queues rather than racing the keyboard, and **saving or clearing that field is what releases it**.
 * `commonTest` composes nothing, so the two ways a field can leave the screen without being settled — the
 * `LazyColumn` recycling a scrolled-out row, and Undo taking a row out of `Done` — exist nowhere but here.
 *
 * They pull in opposite directions, which is why both are pinned: a row that scrolled away is still in the
 * session and must stay dirty (its text is still there, and the user can scroll back to it), while a row whose
 * Undo removed the field can never be settled again, so the panel has to settle it or the session stays dirty
 * with nothing on screen to clean.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class StowPanelDirtyTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val box = BoxRef(id = "box-1", name = "Blue box", path = emptyList())

    /** Every report the panel made, oldest first; written from composition on the main thread. */
    private val reports = mutableListOf<Boolean>()

    private val rows = mutableStateOf(emptyList<TapeRow>())
    private val queued = mutableStateOf(false)

    /** The keyboard cannot be driven from here; dropping focus is how a test puts it away. */
    private lateinit var focus: FocusManager

    /**
     * Touch mode is the premise the scrolling case rests on, and it is device state, not test state: a device
     * stays out of touch mode from the last hardware key it saw until the next touch, and `app/e2e/lib.sh` ends
     * every boot with `input keyevent 82`. Out of touch mode Android insists on a focused view, so Compose hands
     * focus straight to the next focusable the instant [FocusManager.clearFocus] takes it — measured: focus goes
     * from `tape.row.rename.0` to `tape.row.undo.0`, one row up, and `clearFocus(force = true)` does the same.
     * Both are inside row 0, the `LazyColumn` pins the row that holds focus, and row 0 then survives a scroll to
     * index 20 as a pinned row at the top edge of the viewport — which is the node `assertDoesNotExist` found.
     *
     * So the mode is pinned here rather than inherited. This is not `@FixMethodOrder` in disguise: nothing about
     * the order of these three cases matters once each one starts from a device in a known input mode.
     */
    @Before
    fun theDeviceIsInTouchMode() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.setInTouchMode(true)
        instrumentation.waitForIdleSync()
    }

    private fun row(
        n: Int,
        created: Boolean,
        status: RowStatus = RowStatus.Done,
    ) = TapeRow(
        id = RowId(n),
        session = SessionId(1),
        at = Instant.DISTANT_PAST,
        tag = "tag-$n",
        inventoryId = "inv-1",
        itemId = "item-$n",
        label = "Untitled",
        thumbUrl = null,
        job = JobRef.Stow(box),
        status = status,
        effects = if (created) listOf(RowEffect.Created("item-$n")) else emptyList(),
    )

    private fun show() {
        compose.setContent {
            focus = LocalFocusManager.current
            StowPanel(
                state = ScanState.Stowing(box = box, session = SessionId(1), activeRow = null),
                rows = rows.value,
                count = rows.value.size,
                queued = queued.value,
                renameError = null,
                holderName = { null },
                onDone = {},
                onUndo = {},
                onRetry = {},
                onOpen = {},
                onRename = { _, _ -> },
                onSwitch = {},
                onDirtyChanged = { reports += it },
            )
        }
    }

    /** The Tape's `LazyColumn`: the one scrollable with [anchor]'s row under it. */
    private fun tape(anchor: Int) =
        compose
            .onAllNodes(hasScrollAction())
            .filterToOne(hasAnyDescendant(hasTestTag(Tags.tapeRow(anchor))))

    private fun lastReport(): Boolean = compose.runOnIdle { reports.last() }

    /** The test tags of everything the tree currently reports as focused; empty is what lets a row be recycled. */
    private fun focusedTags(): List<String?> =
        compose
            .onAllNodes(isFocused(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.TestTag) }

    /**
     * Drops focus and waits for the tree to agree, because "the keyboard went away" is a premise and not a step:
     * a `LazyColumn` keeps the row that holds focus composed however far it is scrolled away, so a case that
     * wants a row recycled proves the focus is gone first, by name, rather than finding out through a later
     * assertion that cannot say why it failed.
     */
    private fun clearFocusAndSettle() {
        compose.runOnIdle { focus.clearFocus() }
        try {
            compose.waitUntil(FOCUS_SETTLE_MS) { focusedTags().isEmpty() }
        } catch (timeout: ComposeTimeoutException) {
            fail(
                "focus is still held by ${focusedTags()} ${FOCUS_SETTLE_MS}ms after clearFocus(), so the " +
                    "LazyColumn will pin whatever row holds it and recycle nothing. Out of touch mode Compose " +
                    "re-takes focus the instant it is cleared -- check that @Before's setInTouchMode(true) " +
                    "still reaches this window (was: ${timeout.message}).",
            )
        }
    }

    /** How far the tape has scrolled and how far it can: the shape of the case, asserted rather than assumed. */
    private fun tapeScroll(anchor: Int): ScrollAxisRange =
        tape(anchor)
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]

    @Test
    fun undoTakingARowOutOfDoneSettlesTheFieldItRemoved() {
        rows.value = listOf(row(1, created = true))
        show()
        compose.onNodeWithTag(Tags.tapeRowRename(0)).performTextInput("Blue drill")
        compose.runOnIdle { queued.value = true }
        assertEquals("unsaved text in a rename field is what queues the next scan", true, lastReport())

        // `ScanPipeline.undo` calls `tape.beginUndo` before anything is sent, so the row leaves `Done` — and
        // its field leaves the screen — on the tap itself.
        compose.runOnIdle { rows.value = listOf(rows.value.single().copy(status = RowStatus.Undoing)) }
        compose.onNodeWithTag(Tags.tapeRowRename(0)).assertDoesNotExist()
        assertEquals("no field is left to settle, so the panel is what reports clean", false, lastReport())
    }

    @Test
    fun aRowScrolledOutOfTheViewportKeepsItsTextAndTheSessionDirty() {
        rows.value = listOf(row(1, created = true)) + (2..24).map { row(it, created = false) }
        show()
        compose.onNodeWithTag(Tags.tapeRowRename(0)).performTextInput("Blue drill")
        compose.runOnIdle { queued.value = true }
        assertEquals(true, lastReport())

        // A `LazyColumn` pins the item that holds focus, so the keyboard has to go before the row can be
        // recycled at all — which is the order a phone does it in: the IME closes, then the list scrolls.
        clearFocusAndSettle()
        tape(anchor = 0).performScrollToIndex(20)

        // The other premise, stated so a layout change fails here and not on the cryptic assertion below: 24 rows
        // have to be taller than the tape's viewport. A tape that fits recycles nothing, and this case would then
        // pass for the wrong reason — it did the opposite, but the same blind spot.
        val scrolled = tapeScroll(anchor = 20)
        assertTrue(
            "the tape has to overflow its viewport for row 0 to be recycled: it reports maxValue=" +
                "${scrolled.maxValue()} and offset=${scrolled.value()} after scrollToIndex(20). A list that " +
                "fits, or one that did not move, proves nothing here — give the panel taller rows or more of them.",
            scrolled.maxValue() > 0f && scrolled.value() > 0f,
        )
        compose.onNodeWithTag(Tags.tapeRowRename(0)).assertDoesNotExist()
        assertEquals("a recycled row is still in the session, and its scan still waits", true, lastReport())

        tape(anchor = 20).performScrollToIndex(0)
        compose.onNodeWithTag(Tags.tapeRowRename(0)).assertTextContains("Blue drill")
    }

    @Test
    fun backWithAScanWaitingAndNoFieldLeftToDiscardStillReportsClean() {
        rows.value = listOf(row(1, created = true))
        show()
        compose.onNodeWithTag(Tags.tapeRowRename(0)).performTextInput("Blue drill")
        compose.runOnIdle { queued.value = true }
        compose.runOnIdle { rows.value = listOf(rows.value.single().copy(status = RowStatus.Undoing)) }
        val before = compose.runOnIdle { reports.size }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(
            "4.3's Back is never a dead key with a scan waiting",
            listOf(false),
            compose.runOnIdle { reports.drop(before) },
        )
    }

    private companion object {
        /** Long enough for a focus change to land and for the IME to finish leaving; short enough to fail fast. */
        const val FOCUS_SETTLE_MS = 2_000L
    }
}
