package com.taldro.app.ui.screens

import com.taldro.app.ui.nav.Sections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Review r1, #19: Settings mixed this inventory's settings with the account's and ended at a Sign out pinned under
 * both. The hub's two tiles now open two screens, and neither shows the other's groups.
 */
class SettingsPartsTest {
    /**
     * The account's groups, and no Plan group among them: there are no paid plans (2026-12-22).
     * Mutation: append `SettingsPart.INVENTORY` (or any group) to the account list -> the first assertion fails.
     */
    @Test
    fun account_shows_only_the_account() {
        assertEquals(
            listOf(
                SettingsPart.ACCOUNT,
                SettingsPart.DEVICES,
                SettingsPart.AI,
                SettingsPart.APPEARANCE,
                SettingsPart.DELETE_ACCOUNT,
                SettingsPart.ABOUT,
            ),
            settingsGroups(Sections.ACCOUNT),
        )
    }

    /** Mutation: return the account list for every section -> this fails. */
    @Test
    fun inventory_settings_show_only_the_inventory() {
        assertEquals(listOf(SettingsPart.INVENTORY, SettingsPart.INVENTORY_DANGER), settingsGroups(null))
    }

    /** Mutation: `signsOutHere` = true -> the second assertion fails. */
    @Test
    fun sign_out_is_on_account_only() {
        assertTrue(signsOutHere(Sections.ACCOUNT))
        assertFalse(signsOutHere(null))
    }

    @Test
    fun the_screens_are_named_like_the_tiles_that_open_them() {
        assertEquals("Inventory settings", INVENTORY_SETTINGS_TITLE)
        assertEquals("Account", ACCOUNT_TITLE)
        // Not the chosen theme's name, which the segment under it already shows (review r1, labels).
        assertEquals("Theme", THEME_LABEL)
    }
}
