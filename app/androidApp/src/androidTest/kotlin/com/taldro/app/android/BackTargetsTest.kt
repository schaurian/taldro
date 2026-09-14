package com.taldro.app.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.ui.Tags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Redesign spec 2.4, on a device: every pushed destination carries a 48 dp back target at the start of its
 * header, and each one pops exactly one entry — Settings › Members › back lands on Settings, hub › Trash ›
 * back lands on the hub. Inventories is the one exception: while an inventory must be picked the target is
 * hidden, never disabled (app spec 3.2), because there is nothing to go back to.
 *
 * "Pops one entry" is a claim about the TARGET, not about the route the walk took to get there. The hub link
 * in Settings' header is not a push at all — `Navigator.openHub` RETURNS to the hub already beneath, dropping
 * the Settings entry, because pushing in both directions grew the stack one entry per tap (step 7; pinned by
 * `NavigatorTest.the_hub_link_pops_back_to_the_hub_instead_of_pushing_a_second_one` and by
 * `five_round_trips_between_the_hub_and_settings_leave_one_of_each`). This test used to walk Settings › hub ›
 * Trash › back › back and expect Settings at the end; after step 7 that stack is Scan › Hub throughout, so the
 * last Back lands on Scan and the old expectation timed out on a device that was behaving correctly.
 *
 * Same launch order as `SmokeTest`: the canned engine is installed before `MainActivity` exists, and a fresh
 * `base_url` extra makes `TaldroApplication.graph` build over it rather than reuse another class's graph.
 */
@RunWith(AndroidJUnit4::class)
class BackTargetsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun launch() {
        DebugGraph.engineOverride = SmokeApi.engine()
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("base_url", "https://back-${System.nanoTime()}.taldro.test")
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        scenario.close()
        SmokeApi.inventoriesOverride = null
        DebugGraph.engineOverride = null
    }

    @Test
    fun every_pushed_destination_has_a_back_target_that_pops_one_entry() {
        launch()
        signIn()
        await(Tags.SCAN_ROOT)

        // Redesign step 4: Settings is reached from Home through the Hub (`scan.settings` retired).
        compose.onNodeWithTag(Tags.HOME_HUB).performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_SETTINGS).performClick()
        await(Tags.SETTINGS_ROOT)
        compose.onNodeWithTag(Tags.SETTINGS_BACK).assertIsDisplayed().performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_BACK).assertIsDisplayed().performClick()
        await(Tags.SCAN_ROOT)

        compose.onNodeWithTag(Tags.HOME_HUB).performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_SETTINGS).performClick()
        await(Tags.SETTINGS_ROOT)
        compose.onNodeWithTag(Tags.SETTINGS_MEMBERS).performClick()
        await(Tags.MEMBERS_ROOT)
        compose.onNodeWithTag(Tags.MEMBERS_BACK).assertIsDisplayed().performClick()
        await(Tags.SETTINGS_ROOT)

        // The hub link RETURNS to the hub this Settings was opened from, so the Settings entry goes with it and
        // the stack under Trash is Scan › Hub — which is why the last Back here lands on Scan and not on the
        // Settings that opened the hub. Both back targets still pop exactly one entry, which is the claim.
        compose.onNodeWithTag(Tags.SETTINGS_HUB).performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_TRASH).assertIsDisplayed().performClick()
        await(Tags.TRASH_ROOT)
        compose.onNodeWithTag(Tags.TRASH_BACK).assertIsDisplayed().performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_BACK).assertIsDisplayed().performClick()
        await(Tags.SCAN_ROOT)

        // With an inventory active, Inventories offers its back target too. Settings is reached the way the
        // reader reaches it, through the hub, because the walk above left nothing on the stack above Scan.
        compose.onNodeWithTag(Tags.HOME_HUB).performClick()
        await(Tags.HUB_ROOT)
        compose.onNodeWithTag(Tags.HUB_SETTINGS).performClick()
        await(Tags.SETTINGS_ROOT)
        compose.onNodeWithTag(Tags.SETTINGS_SWITCH).performClick()
        await(Tags.INVENTORIES_ROOT)
        compose.onNodeWithTag(Tags.INVENTORIES_BACK).assertIsDisplayed().performClick()
        await(Tags.SETTINGS_ROOT)
    }

    @Test
    fun inventories_hides_its_back_target_while_an_inventory_must_be_picked() {
        SmokeApi.inventoriesOverride = "[]"
        launch()
        signIn()
        // Nothing to select: `MainNavHost` keeps Inventories on top (4.2), and there is nothing behind it to
        // return to, so the target is not composed at all — not composed disabled.
        await(Tags.INVENTORIES_ROOT)
        compose.onNodeWithText("Choose an inventory to continue").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag(Tags.INVENTORIES_BACK).fetchSemanticsNodes().size)
    }

    private fun signIn() {
        await(Tags.SIGNIN_ROOT)
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextInput("smoke@taldro.test")
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextInput("correct horse")
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()
    }

    private fun await(tag: String) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    private companion object {
        /** As generous as `SmokeTest`'s: the e2e AVD is software-rendered and shares its host. */
        const val TIMEOUT_MS = 20_000L
    }
}
