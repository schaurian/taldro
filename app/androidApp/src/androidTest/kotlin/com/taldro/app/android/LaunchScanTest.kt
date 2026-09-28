package com.taldro.app.android

import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.ui.Tags
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The OS launch path on a device (spec 7.1): a `TECH_DISCOVERED` Intent reaching the singleTask `MainActivity`
 * through `onNewIntent`, exactly as the NFC service delivers one. No emulator can mint the `Tag` parcel the real
 * dispatch carries, so these Intents carry `EXTRA_ID` — the same bytes the service puts beside the `Tag` — which
 * `NfcTagIntents` reads when the parcel is absent. What is *not* covered here, and cannot be on an AVD: that the
 * system dispatches to this filter at all, and that reader mode and the filter never both fire. That is the
 * Xperia's to show.
 *
 * Same launch order as `SmokeTest`, for the same reason: the canned engine must be installed before the Activity
 * exists, and a fresh `base_url` keeps the last run's session from restoring.
 */
@RunWith(AndroidJUnit4::class)
class LaunchScanTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launchAgainstTheCannedApi() {
        DebugGraph.engineOverride = SmokeApi.engine()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("base_url", "https://launch-${System.nanoTime()}.taldro.test")
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        scenario.close()
        DebugGraph.engineOverride = null
    }

    /** Order one: the tag arrives on SignIn, waits through the sign-in, then lands once — and only once. */
    @Test
    fun a_tag_waved_on_sign_in_is_held_and_resolves_once_after_sign_in() {
        awaitSignIn()
        wave(UID_A)
        // Still SignIn, and nothing has moved: the gate holds it.
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onAllNodesWithTag(Tags.RESOLVE_SHEET).assertCountEquals(0)

        signIn()
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
        // The state in English since redesign step 5; `scan.state` still carries the machine's own name.
        compose.onNodeWithTag(Tags.RESOLVE_VARIANT).assertTextEquals("This tag is not used yet")
        compose.onNodeWithText(UID_A_HEX).assertIsDisplayed()

        back()
        awaitState("Idle")
        // Once: with the sheet gone the pipeline stays Idle; nothing re-delivers the tag.
        Thread.sleep(SETTLE_MS)
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")
        compose.onAllNodesWithTag(Tags.RESOLVE_SHEET).assertCountEquals(0)
    }

    /** Order two: signed in and on Scan, a launch Intent resolves at once, like a reader-mode read. */
    @Test
    fun a_tag_waved_while_signed_in_on_scan_resolves_at_once() {
        awaitSignIn()
        signIn()
        wave(UID_B)
        awaitState("Resolved.Unknown")
        compose.onNodeWithText(UID_B_HEX).assertIsDisplayed()
    }

    /**
     * Over an inert screen the router pops to Scan first, and the answer opens there (7.1). Since redesign step 4
     * Settings is two pushes deep — Home › Hub › Settings — so the pop has two inert entries to clear, not one.
     */
    @Test
    fun a_tag_waved_over_settings_opens_the_answer_on_scan() {
        awaitSignIn()
        signIn()
        compose.onNodeWithTag(Tags.HOME_HUB).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.HUB_SETTINGS).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.HUB_SETTINGS).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SETTINGS_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        wave(UID_A)
        awaitState("Resolved.Unknown")
        compose.onNodeWithTag(Tags.SCAN_ROOT).assertIsDisplayed()
        compose.onNodeWithText(UID_A_HEX).assertIsDisplayed()
    }

    // --- steps ---

    /**
     * What the NFC service sends: the Activity's component, the dispatch action, `FLAG_ACTIVITY_NEW_TASK`, and
     * the tag's id. singleTask routes it to the running instance's `onNewIntent`.
     *
     * It returns only once that delivery is over. Android pauses the Activity around `onNewIntent` and resumes
     * it afterwards, and the compose test rule counts only RESUMED roots (`ComposeRootRegistry.resumedRoots`):
     * a `fetchSemanticsNodes` that lands inside that pause does not return an empty list, it THROWS "No compose
     * hierarchies found", and `waitUntil` passes the throw straight out instead of polling again. That is how
     * `a_tag_waved_while_signed_in_on_scan_resolves_at_once` failed on 2026-09-28 (PAUSED and RESUMED at
     * 01:15:07.619, the throw in `awaitState`'s first poll). `startActivity` is asynchronous, so the latch is
     * armed BEFORE the Intent is sent, and `waitForIdle` lets the resume's own main-thread message finish,
     * which is where the root is registered again.
     */
    private fun wave(uid: ByteArray) {
        val paused = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val callback =
            ActivityLifecycleCallback { activity, stage ->
                if (activity is MainActivity) {
                    when (stage) {
                        Stage.PAUSED -> paused.countDown()
                        Stage.RESUMED -> if (paused.count == 0L) resumed.countDown()
                        else -> Unit
                    }
                }
            }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .setAction(NfcAdapter.ACTION_TECH_DISCOVERED)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(NfcAdapter.EXTRA_ID, uid),
            )
            check(resumed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                "the waved Intent never paused and resumed MainActivity"
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
        }
        compose.waitForIdle()
    }

    private fun awaitSignIn() {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SIGNIN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun signIn() {
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextInput("launch@taldro.test")
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextInput("correct horse")
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
    }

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

    private fun back() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L

        /** Longer than the pipeline's 1.5 s dedupe window and its 150 ms skeleton, so a second delivery would show. */
        const val SETTLE_MS = 2_000L

        val UID_A = byteArrayOf(0x04, 0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte())
        const val UID_A_HEX = "04a1b2c3"
        val UID_B = byteArrayOf(0x04, 0xD4.toByte(), 0xE5.toByte(), 0xF6.toByte())
        const val UID_B_HEX = "04d4e5f6"
    }
}
