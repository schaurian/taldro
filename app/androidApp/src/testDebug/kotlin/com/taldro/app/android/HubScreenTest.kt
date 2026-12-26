package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.auth.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HubUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * Redesign spec 3.5, on a device. The role gating is the whole point of this file: **People** is composed for
 * every role because `list_members` takes `Member<Viewer>`, and **Invite codes** is the one owner-only tile —
 * hidden, never disabled, so the only node that carries `hub.invites` is a working one (app spec 3.2, 9.3).
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class HubScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Two days before whenever this runs, not a literal date: `formatRelative` is relative to the system clock,
     * and a fixture date would have read "2 days ago" on the day it was written and something else ever after.
     * It stays set although nothing draws it now (app sweep 2, #8): the summary's EXACT text is what proves no
     * "last changed" is drawn. Mutation: put `last changed ${formatRelative(it)}` back in `summaryOf` -> the
     * three `… · 247 items` matches fail.
     */
    private fun state(role: Role) =
        HubUiState(
            inventoryName = "Home",
            role = role,
            itemCount = 247,
            updatedAt = Clock.System.now() - 2.days,
            trashCount = 12,
            memberCount = 3,
            inviteCount = 1,
            inventoryCount = 3,
        )

    private fun show(
        role: Role,
        onTrash: () -> Unit = {},
        onLookup: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                HubScreen(
                    state = state(role),
                    onBack = {},
                    onEverything = {},
                    onTrash = onTrash,
                    onPeople = {},
                    onInvites = {},
                    onSettings = {},
                    onSwitch = {},
                    onAccount = {},
                    onLookup = onLookup,
                )
            }
        }
    }

    @Test
    fun an_owner_sees_every_door_with_its_count_and_its_sentence() {
        show(Role.OWNER)
        compose.onNodeWithTag(Tags.HUB_NAME).assertIsDisplayed()
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithText("You are the owner · 247 items").assertIsDisplayed()
        compose.onNodeWithText("Everything in here").assertIsDisplayed()
        compose.onNodeWithText("Trash (12)").assertIsDisplayed()
        compose.onNodeWithText("People (3)").assertIsDisplayed()
        compose.onNodeWithText("Invite codes (1)").assertIsDisplayed()
        compose.onNodeWithText("You are in 3.").assertIsDisplayed()
        // Every tile carries a sentence saying what is behind it; the icon is redundancy, never the only signal.
        compose.onNodeWithText("Things you removed. Restore them or clear them out.").assertIsDisplayed()
        listOf(
            Tags.HUB_EVERYTHING,
            Tags.HUB_TRASH,
            Tags.HUB_PEOPLE,
            Tags.HUB_INVITES,
            Tags.HUB_SETTINGS,
            Tags.HUB_SWITCH,
            Tags.HUB_ACCOUNT,
        ).forEach { tag ->
            assertEquals("one node for $tag", 1, compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size)
        }
    }

    /**
     * MUTATION that fails this test: move the `People` tile inside the `if (state.isOwner)` block that guards
     * `Invite codes` — the viewer loses `hub.people` and the `list_members` operation becomes unreachable for
     * the role the API grants it to. The mirror mutation, dropping that guard from `Invite codes`, fails the
     * second assertion: the tile appears for a viewer and every tap on it earns a 403.
     */
    @Test
    fun a_viewer_keeps_People_and_loses_only_Invite_codes() {
        show(Role.VIEWER)
        compose.onNodeWithTag(Tags.HUB_PEOPLE).assertIsDisplayed()
        compose.onNodeWithText("People (3)").assertIsDisplayed()
        assertEquals(
            "hidden, never disabled: an owner-only tile is not composed at all",
            0,
            compose.onAllNodesWithTag(Tags.HUB_INVITES).fetchSemanticsNodes().size,
        )
        compose.onNodeWithText("You can view · 247 items").assertIsDisplayed()
    }

    @Test
    fun the_trash_tile_is_the_front_door_of_the_trash_route() {
        var opened = 0
        show(Role.EDITOR, onTrash = { opened++ })
        compose.onNodeWithTag(Tags.HUB_TRASH).performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
        compose.onNodeWithText("You can edit · 247 items").assertIsDisplayed()
    }

    /**
     * Review r1, #18: the tiles came in a different order on each platform and the apps had no Look up. One order,
     * the web overview's, then this app's own Switch and Account.
     * MUTATION that fails this test: move the People tile after Printers -> the order differs.
     */
    @Test
    fun the_tiles_come_in_the_order_every_platform_uses() {
        show(Role.OWNER)
        val order =
            listOf(
                Tags.HUB_EVERYTHING,
                Tags.HUB_LOOKUP,
                Tags.HUB_TRASH,
                Tags.HUB_PEOPLE,
                Tags.HUB_INVITES,
                com.taldro.app.ui.screens.PrintersTags.HUB_TILE,
                Tags.HUB_SETTINGS,
                Tags.HUB_SWITCH,
                Tags.HUB_ACCOUNT,
            )
        val tops =
            order.map {
                compose
                    .onNodeWithTag(it)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        assertEquals("tiles top to bottom", tops.sorted(), tops)
        compose.onNodeWithText("Rename it, export it, delete it.").performScrollTo().assertIsDisplayed()
    }

    /** MUTATION that fails this test: leave `onLookup` unwired in the stateless `HubScreen` -> nothing is opened. */
    @Test
    fun look_up_opens_from_the_hub() {
        var opened = 0
        show(Role.VIEWER, onLookup = { opened++ })
        compose.onNodeWithTag(Tags.HUB_LOOKUP).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
    }
}
