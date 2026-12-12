package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.nav.Sections
import com.taldro.app.ui.screens.AccountBlock
import com.taldro.app.ui.screens.AccountBlockActions
import com.taldro.app.ui.screens.SettingsPart
import com.taldro.app.ui.screens.settingsGroups
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review r2: Account reads in the same order on the app and the web (`AccountPage.tsx`). */
@RunWith(RobolectricTestRunner::class)
class AccountOrderTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private val none =
        AccountBlockActions(
            setDisplayName = {},
            saveDisplayName = {},
            setNewEmail = {},
            setEmailPassword = {},
            changeEmail = {},
            resendVerification = {},
            setCurrentPassword = {},
            setNewPassword = {},
            savePassword = {},
        )

    private val signedIn =
        SettingsUiState(email = "robin@taldro.test", displayName = "Robin", savedDisplayName = "Robin")

    private fun top(tag: String): Float {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return node.boundsInRoot.top
    }

    /**
     * Display name, then email, then password -- the web's three cards in the web's order.
     *
     * Mutation: move the `EmailBlock(...)` call back above the display-name field -> the order assertion fails.
     */
    @Test
    fun theFormsReadNameEmailPasswordLikeTheWeb() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { AccountBlock(signedIn, none) }
            }
        }
        val order =
            listOf(Tags.SETTINGS_DISPLAY_NAME_FIELD, Tags.SETTINGS_NEW_EMAIL, Tags.SETTINGS_PASSWORD_CURRENT).map(::top)
        assertEquals(order.sorted(), order)
    }

    /** Nothing typed, nothing to save: every Save on the block is off, as on the web since review r2. */
    @Test
    fun everySaveIsOffUntilSomethingChanged() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { AccountBlock(signedIn, none) }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_DISPLAY_NAME_SAVE).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.SETTINGS_PASSWORD_SAVE).assertIsNotEnabled()
    }

    /**
     * The groups: the account's forms, plan, devices, AI, appearance, deletion, about -- the web's order, with
     * Devices (a page of its own on the web) where the web links to it.
     * Mutation: move `APPEARANCE` above `PLAN` -> assertEquals fails.
     */
    @Test
    fun theGroupsFollowTheWebOrder() {
        assertEquals(
            listOf(
                SettingsPart.ACCOUNT,
                SettingsPart.PLAN,
                SettingsPart.DEVICES,
                SettingsPart.AI,
                SettingsPart.APPEARANCE,
                SettingsPart.DELETE_ACCOUNT,
                SettingsPart.ABOUT,
            ),
            settingsGroups(Sections.ACCOUNT),
        )
    }
}
