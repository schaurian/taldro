package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AccountDangerBlock
import com.taldro.app.ui.screens.DELETE_ACCOUNT_LABEL
import com.taldro.app.ui.screens.DELETE_ACCOUNT_REFUSED
import com.taldro.app.ui.screens.DELETE_ACCOUNT_WHAT
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review r2, P1-3: the native account delete says what the web's says, and its hold is always on screen --
 * disabled until there is a password, never absent.
 */
@RunWith(RobolectricTestRunner::class)
class AccountDeleteBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private var deletes = 0

    @Before
    fun composeResources() = installComposeResourcesContext()

    private fun show(state: SettingsUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column(Modifier.fillMaxWidth()) {
                    AccountDangerBlock(state, onPassword = {}, onDelete = { deletes++ })
                }
            }
        }
    }

    /** A press held past the ring: the idle wait between down and up lets the hold's tween run out. */
    private fun hold() {
        compose.onNodeWithTag(Tags.SETTINGS_DELETE_ACCOUNT).performTouchInput { down(center) }
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.SETTINGS_DELETE_ACCOUNT).performTouchInput { up() }
        compose.waitForIdle()
    }

    /** The web's two paragraphs: what goes, what stays, and the one refusal. */
    @Test
    fun theBlockExplainsWhatDeletingDoes() {
        show(SettingsUiState())
        compose.onNodeWithText(DELETE_ACCOUNT_WHAT).assertIsDisplayed()
        compose.onNodeWithText(DELETE_ACCOUNT_REFUSED).assertIsDisplayed()
    }

    /**
     * With no password the hold is there, labelled as on the web, and a full hold calls nothing.
     *
     * MUST-RUN mutation: `enabled = !state.deleteAccountBusy` (drop the password condition) -> the hold calls
     * `deleteAccount` with an empty password, "expected:<0> but was:<1>".
     * Second mutation: compose the hold only `if (state.deleteAccountPassword.isNotEmpty())` (the old shape) ->
     * `assertIsDisplayed` on `settings.deleteAccount` fails.
     */
    @Test
    fun withoutAPasswordTheHoldIsShownButDoesNothing() {
        show(SettingsUiState())
        compose.onNodeWithTag(Tags.SETTINGS_DELETE_ACCOUNT).assertIsDisplayed()
        compose.onNodeWithText(DELETE_ACCOUNT_LABEL).assertIsDisplayed()
        hold()
        assertEquals(0, deletes)
    }

    /** The other half: with a password the same hold deletes, once. */
    @Test
    fun withAPasswordTheHoldDeletes() {
        show(SettingsUiState(deleteAccountPassword = "correct horse"))
        hold()
        assertEquals(1, deletes)
    }

    /** In flight, the hold is off again, so a second hold cannot send a second `DELETE /me`. */
    @Test
    fun whileDeletingTheHoldIsOff() {
        show(SettingsUiState(deleteAccountPassword = "correct horse", deleteAccountBusy = true))
        hold()
        assertEquals(0, deletes)
        compose.onNodeWithTag(Tags.SETTINGS_DELETE_ACCOUNT).assertIsDisplayed()
    }
}
