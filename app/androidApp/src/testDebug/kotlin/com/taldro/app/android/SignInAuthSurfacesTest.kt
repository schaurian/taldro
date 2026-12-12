package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Sign-in's three modes on a device, and the one rule that matters most: a control the server cannot honour
 * is HIDDEN, never disabled (app spec 3.2). A greyed "Forgot password?" on a mail-less instance would be a
 * promise the operator never made.
 */
@RunWith(RobolectricTestRunner::class)
class SignInAuthSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private fun actions() =
        SignInActions(
            setBaseUrl = {},
            setPlainHttpAccepted = { taps += "setPlainHttpAccepted($it)" },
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

    /** The screen over a state the test can change after the first frame, the way `GET /server` changes it. */
    private var live by mutableStateOf(SignInUiState())

    private fun showLive(initial: SignInUiState) {
        live = initial
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                SignInScreen(state = live, notice = null, actions = actions())
            }
        }
    }

    private fun boundsOf(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** What `GET /server` answers on staging: mail on, invite-only. */
    private val answered = AuthCapability(email = true, registration = Registration.INVITE)

    /** A server that has ANSWERED and sends no mail. */
    private val noMail = AuthCapability(email = false, registration = Registration.INVITE)

    /**
     * MUST-RUN mutation: `offersReset` returns true (drop `email ||` and `!answered`, i.e. show the link
     * always) -> `assertDoesNotExist` fails with "Failed: assertDoesNotExist... signin.forgot".
     */
    @Test
    fun theForgotLinkIsAbsentWhereTheServerSaidNoMail() {
        show(SignInUiState(capability = noMail))
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
    }

    /**
     * Review r2: before `GET /server` has answered -- or after the ask failed -- the link is THERE. A cold start
     * with a slow answer used to show an empty gap where it belongs.
     *
     * MUST-RUN mutation: `offersReset = email` (the old shy reading) -> `assertIsDisplayed` fails on
     * `signin.forgot`.
     */
    @Test
    fun theForgotLinkIsShownBeforeTheServerAnswers() {
        show(SignInUiState(capability = AuthCapability.UNKNOWN))
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertIsDisplayed()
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
     * THE ANSWER TO `GET /server` MOVES NOTHING THAT WAS ALREADY ON SCREEN. Flow 02 failed on exactly this in
     * nightly `20260922T071633Z`: Maestro located "Have an invite?" before the answer, at [63,1129][1017,1255];
     * the answer landed (staging logged it at 09:23:43.164) and composed "Forgot password?" in that place, pushing
     * the toggle 60 dp down; the tap at the old centre, (540,1192) at 09:23:43.165, opened the forgot mode. A
     * person whose thumb is already on its way does the same. This is that tap, made deterministic: note where
     * the toggle is drawn while the server has said nothing, let the answer land, tap there.
     *
     * Since review r2 the link is there BEFORE the answer, so the answer that moves things is now "no mail": the
     * link goes, and without its kept place the toggle would move UP into it.
     *
     * MUST-RUN mutation: drop `else { ForgotLinkPlace() }` in `PasswordAndChoices` -> the toggle's bounds
     * differ by the link's height, and the tap at its first-frame centre misses it.
     */
    @Test
    fun aTapWhereTheToggleWasDrawnStillTogglesAfterTheAnswerLands() {
        showLive(SignInUiState(capability = AuthCapability.UNKNOWN))
        val firstFrame = boundsOf(Tags.SIGNIN_REGISTER_TOGGLE)
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertIsDisplayed()

        live = live.copy(capability = noMail)
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(firstFrame.center) }

        assertEquals(listOf("toggleRegister"), taps)
        assertEquals(firstFrame, boundsOf(Tags.SIGNIN_REGISTER_TOGGLE))
    }

    /**
     * In the register mode the answer arrives as the note UNDER the invite field, so everything a person may
     * already be aiming at above it -- the address, the password, the display name and the invite field itself --
     * stays where it was first drawn. (The note may push what follows it; flow 02 waits for that note before it
     * taps anything below it.)
     *
     * Mutation: compose the note above the invite field -> the invite field's bounds move by the note's height.
     */
    @Test
    fun inTheRegisterModeTheAnswerMovesNothingAboveTheNote() {
        showLive(SignInUiState(mode = SignInMode.Register, capability = AuthCapability.UNKNOWN))
        val name = boundsOf(Tags.SIGNIN_DISPLAY_NAME)
        val invite = boundsOf(Tags.SIGNIN_INVITE_CODE)

        live = live.copy(capability = answered)
        compose.onNodeWithTag(Tags.SIGNIN_INVITE_NOTE).assertIsDisplayed()

        assertEquals(name, boundsOf(Tags.SIGNIN_DISPLAY_NAME))
        assertEquals(invite, boundsOf(Tags.SIGNIN_INVITE_CODE))
    }

    /**
     * Review r2, P1-2: the register mode is the register form and ONE way back -- no **Sign in** button, no
     * "Forgot password?", even where the server sends mail -- in the web's order and words: Email, Password with
     * its rule, Display name, Invite code, **Create account**, "Already have an account? Sign in".
     *
     * MUST-RUN mutation: compose `PasswordAndChoices` in the register mode again (the old
     * `if (state.mode != SignInMode.Forgot)`) -> the `signin.submit` `assertDoesNotExist` fails.
     */
    @Test
    fun theRegisterModeIsTheRegisterFormAndOneWayBack() {
        show(SignInUiState(mode = SignInMode.Register, capability = answered))
        compose.onNodeWithText(AuthCopy.REGISTER_TITLE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
        compose.onNodeWithText(AuthCopy.FORGOT_LINK).assertDoesNotExist()
        compose.onNodeWithText(AuthCopy.PASSWORD_RULE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.DISPLAY_NAME_LABEL).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertTextEquals(AuthCopy.REGISTER_SUBMIT)
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER_TOGGLE).assertTextEquals(AuthCopy.REGISTER_BACK).performClick()
        assertEquals(listOf("toggleRegister"), taps)

        val order =
            listOf(
                Tags.SIGNIN_EMAIL,
                Tags.SIGNIN_PASSWORD,
                Tags.SIGNIN_PASSWORD_RULE,
                Tags.SIGNIN_DISPLAY_NAME,
                Tags.SIGNIN_INVITE_CODE,
                Tags.SIGNIN_REGISTER,
                Tags.SIGNIN_REGISTER_TOGGLE,
            ).map { boundsOf(it).top }
        assertEquals("the web's field order", order.sorted(), order)
    }

    /**
     * The kept place offers nothing where the server said it sends no mail: no node carries the link's words or
     * its tag, and a tap where the link was calls nothing. "Hidden, never disabled" still holds; only the height stays.
     *
     * Mutation: fill the place with the real link at alpha 0 (`TextButton(onClick = actions.openForgot,
     * modifier = Modifier.fillMaxWidth().alpha(0f))`) -> the FORGOT_LINK `assertDoesNotExist` fails.
     */
    @Test
    fun theKeptPlaceIsEmptyToAFingerAndToAReader() {
        showLive(SignInUiState(capability = answered))
        val link = boundsOf(Tags.SIGNIN_FORGOT)
        val toggle = boundsOf(Tags.SIGNIN_REGISTER_TOGGLE)

        live = live.copy(capability = noMail)
        compose.onNodeWithTag(Tags.SIGNIN_FORGOT).assertDoesNotExist()
        compose.onNodeWithText(AuthCopy.FORGOT_LINK).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(link.center) }

        assertEquals(emptyList<String>(), taps)
        assertEquals(toggle, boundsOf(Tags.SIGNIN_REGISTER_TOGGLE))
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
     * An invite-only server says so in a sentence -- and leaves Register ON with the field empty, which is the
     * whole of the fix. The API admits the very first account of an empty instance without a code, which is
     * exactly the account a freshly self-hosted server exists to take; the button used to be disabled in that
     * one state, so that account could not be asked for from a phone at all. Every later one is refused by the
     * 403 the note already describes, which is a sentence rather than a dead control.
     *
     * MUST-RUN mutation: restore `enabled = !state.busy && !state.registerBlocked` -> `assertIsEnabled` fails
     * with "Failed to assert the following: (is enabled)".
     */
    @Test
    fun theInviteFieldIsRequiredWhereTheServerSaidInviteAndRegisterStaysOn() {
        show(
            SignInUiState(
                mode = SignInMode.Register,
                capability = AuthCapability(email = true, registration = Registration.INVITE),
            ),
        )
        compose.onNodeWithTag(Tags.SIGNIN_INVITE_NOTE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.INVITE_REQUIRED_NOTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER).assertIsEnabled()
    }

    /**
     * A plain `http` address on a private network: the warning and the switch are there, and the switch is the
     * only way past `SignInViewModel.applyBaseUrl`. The manifest no longer refuses cleartext, so this control
     * is what a person meets instead of a connection that silently never happens. The Server field opens BY
     * ITSELF for it: behind "Use another server" the only way past the refusal would be hidden.
     * Mutation: drop the `PlainOnAPrivateNetwork` arm of `PlainHttpNotice` -> `assertIsDisplayed` fails with
     * "Failed: assertIsDisplayed... signin.plainHttp".
     * MUST-RUN mutation: open the Server field only when tapped (`if (opened)`) -> the warning is not found.
     */
    @Test
    fun aPlainHttpAddressOnYourOwnNetworkOffersTheSwitch() {
        show(SignInUiState(baseUrl = "http://192.168.1.50:8081"))
        compose.onNodeWithText(AuthCopy.PLAIN_HTTP_WARNING).performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithTag(Tags.SIGNIN_PLAIN_HTTP)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf("setPlainHttpAccepted(true)"), taps)
    }

    /**
     * The same address on the open internet: the refusal, and NO switch. There is no version of this the app
     * will do, so a control that implied otherwise would be the lie.
     * Mutation: give the public arm the same switch -> `assertDoesNotExist` fails.
     */
    @Test
    fun aPlainHttpAddressOnTheInternetOffersNothingToTurnOn() {
        show(SignInUiState(baseUrl = "http://taldro.example.com"))
        compose.onNodeWithText(AuthCopy.PLAIN_HTTP_REFUSED).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_PLAIN_HTTP).assertDoesNotExist()
    }

    /**
     * Review r2: an `https` address -- the ordinary case -- keeps the Server field behind "Use another server",
     * which opens it in place.
     *
     * MUST-RUN mutation: start `opened` at true -> the first `signin.baseUrl` `assertDoesNotExist` fails.
     */
    @Test
    fun anEncryptedServerSitsBehindUseAnotherServer() {
        show(SignInUiState(baseUrl = "https://api.taldro.com"))
        compose.onNodeWithTag(Tags.SIGNIN_BASE_URL).assertDoesNotExist()
        compose.onNodeWithText(AuthCopy.USE_ANOTHER_SERVER).assertExists()
        compose.onNodeWithTag(Tags.SIGNIN_USE_ANOTHER_SERVER).performScrollTo().performClick()
        compose.onNodeWithTag(Tags.SIGNIN_BASE_URL).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_USE_ANOTHER_SERVER).assertDoesNotExist()
    }

    /** The same in the forgot and register modes: the field never leads any of the three. */
    @Test
    fun theOtherModesHideTheServerFieldToo() {
        show(SignInUiState(baseUrl = "https://api.taldro.com", mode = SignInMode.Forgot))
        compose.onNodeWithTag(Tags.SIGNIN_BASE_URL).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_USE_ANOTHER_SERVER).assertExists()
    }

    /** An `https` address is the ordinary case and says nothing at all. */
    @Test
    fun anEncryptedAddressSaysNothing() {
        show(SignInUiState(baseUrl = "https://api.taldro.com"))
        compose.onNodeWithTag(Tags.SIGNIN_PLAIN_HTTP).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SIGNIN_PLAIN_HTTP_WARNING).assertDoesNotExist()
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
