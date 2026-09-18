package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SignInMode
import com.taldro.app.vm.SignInUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sign-in's three modes on a device, and the one rule that matters most: a control the server cannot honour
 * is HIDDEN, never disabled (app spec 3.2). A greyed "Forgot password?" on a mail-less instance would be a
 * promise the operator never made.
 */
@RunWith(AndroidJUnit4::class)
class SignInAuthSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()

    private fun actions() =
        SignInActions(
            setBaseUrl = {},
            setEmail = {},
            setPassword = {},
            setDisplayName = {},
            setInviteCode = {},
            submit = {},
            register = { taps += "register" },
            toggleRegister = { taps += "toggleRegister" },
            openForgot = { taps += "openForgot" },
            closeForgot = { taps += "closeForgot" },
            sendReset = { taps += "sendReset" },
        )

    private fun show(state: SignInUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(state = state, notice = null, actions = actions())
            }
        }
    }

    /**
     * Mutation: drop the `if (state.capability.email)` guard around the link -> `assertDoesNotExist` fails
     * with "Failed: assertDoesNotExist... signin.forgot".
     */
    @Test
    fun theForgotLinkIsAbsentWithoutMail() {
        show(SignInUiState(capability = AuthCapability.UNKNOWN))
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
    }

    /** The other half of the same rule: where the server said `email: true`, the link is there and it opens. */
    @Test
    fun theForgotLinkIsPresentWithMailAndOpensTheMode() {
        show(SignInUiState(capability = AuthCapability(email = true, registration = null)))
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_LINK).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).performClick()
        assertEquals(listOf("openForgot"), taps)
    }

    /**
     * The forgot mode is a mode, not a dialog: the password field, the Sign in button and the register toggle
     * are gone while it is on, because none of them means anything in it.
     * Mutation: keep composing the password field in `SignInMode.Forgot` -> the `signin.password`
     * `assertDoesNotExist` fails.
     */
    @Test
    fun theForgotModeShowsOnlyTheAddressAndItsTwoControls() {
        show(
            SignInUiState(
                mode = SignInMode.Forgot,
                capability = AuthCapability(email = true, registration = null),
            ),
        )
        compose.onNodeWithText(AuthCopy.FORGOT_TITLE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_BODY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_SUBMIT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_BACK).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER_TOGGLE).assertDoesNotExist()
    }

    /**
     * The confirmation has its own node, so a flow can assert on the SUCCESS without matching the node that
     * also carries every refusal. Both render the same text field; only this one appears on a 202.
     * Mutation: render `FORGOT_SENT` on `signin.error` alone -> `signin.forgotSent` does not exist.
     */
    @Test
    fun theUniformSentenceLandsOnItsOwnNode() {
        show(
            SignInUiState(
                mode = SignInMode.Forgot,
                forgotSent = true,
                errorMessage = AuthCopy.FORGOT_SENT,
                capability = AuthCapability(email = true, registration = null),
            ),
        )
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT_SENT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.FORGOT_SENT).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.LINK_OPENS_IN_BROWSER).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_ERROR).assertDoesNotExist()
    }

    /**
     * An invite-only server says so and turns Register off until a code is typed.
     * Mutation: use `INVITE_OPTIONAL_NOTE` for both -> the `INVITE_REQUIRED_NOTE` assertion fails.
     */
    @Test
    fun theInviteFieldIsRequiredWhereTheServerSaidInvite() {
        show(
            SignInUiState(
                mode = SignInMode.Register,
                capability = AuthCapability(email = true, registration = Registration.INVITE),
            ),
        )
        compose.onNodeWithTag(Tags.SIGNIN_INVITE_NOTE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.INVITE_REQUIRED_NOTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsNotEnabled()
    }

    /** An open server says the other thing and leaves Register on with the field empty. */
    @Test
    fun theInviteFieldIsOptionalWhereTheServerSaidOpen() {
        show(
            SignInUiState(
                mode = SignInMode.Register,
                capability = AuthCapability(email = true, registration = Registration.OPEN),
            ),
        )
        compose.onNodeWithText(AuthCopy.INVITE_OPTIONAL_NOTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsEnabled()
    }

    /**
     * The toggle names what the server actually offers. "Have an invite?" on an open instance is a question
     * with a wrong premise: you do not need one.
     * Mutation: hard-code `REGISTER_TOGGLE_INVITE` -> the `REGISTER_TOGGLE_OPEN` assertion fails.
     */
    @Test
    fun theRegisterToggleNamesAnOpenServer() {
        show(SignInUiState(capability = AuthCapability(email = false, registration = Registration.OPEN)))
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_OPEN).assertIsDisplayed()
    }

    /** An invite-only server, and an unanswered one: both keep the wording this app already shipped. */
    @Test
    fun theRegisterToggleNamesAnInviteServerAndAnUnansweredOne() {
        show(SignInUiState(capability = AuthCapability(email = false, registration = Registration.INVITE)))
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_INVITE).assertIsDisplayed()
    }

    @Test
    fun theRegisterToggleOnAnUnansweredServerKeepsTodaysWording() {
        show(SignInUiState())
        compose.onNodeWithText(AuthCopy.REGISTER_TOGGLE_INVITE).assertIsDisplayed()
    }
}
