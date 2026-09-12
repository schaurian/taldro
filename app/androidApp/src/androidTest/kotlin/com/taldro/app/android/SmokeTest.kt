package com.taldro.app.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanReceiver
import com.taldro.app.ui.Tags
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second form (spec 9.3): sign in against the canned engine, then resolve one broadcast scan as
 * `Resolved.Unknown`. Task 8 adds `resolve.sheet`.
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
        scenario.close()
        DebugGraph.engineOverride = null
    }

    @Test
    fun signs_in_and_a_broadcast_scan_resolves_as_unknown() {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SIGNIN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextInput("smoke@taldro.test")
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextInput("correct horse")
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()

        // One inventory, so the Main graph opens straight on Scan (4.2).
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")

        InstrumentationRegistry.getInstrumentation().targetContext.sendBroadcast(
            Intent(DebugScanReceiver.ACTION)
                .setPackage(context.packageName)
                .putExtra(DebugScanReceiver.EXTRA_TAG, "smoke-unknown-tag"),
        )
        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodesWithTag(Tags.SCAN_STATE)
                .fetchSemanticsNodes()
                .any { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Resolved.Unknown" } == true
                }
        }
        // The sheet node is task 8's; this gate asserts the state only.
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
