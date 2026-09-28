package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.VerificationState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.screens.EmailBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The two places the app says "confirm your address", on a device. Both read one `VerificationState`, so
 * this file is also the proof that neither invents a rule of its own.
 */
@RunWith(RobolectricTestRunner::class)
class AccountEmailTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()

    private fun banner(state: VerificationState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                VerificationBanner(
                    state = state,
                    onResend = { taps += "resend" },
                    bannerTag = Tags.HOME_VERIFY_BANNER,
                    resendTag = Tags.HOME_VERIFY_RESEND,
                    noticeTag = Tags.HOME_VERIFY_NOTICE,
                )
            }
        }
    }

    private fun block(state: SettingsUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column {
                    EmailBlock(
                        state = state,
                        onNewEmail = {},
                        onPassword = {},
                        onSubmit = { taps += "submit" },
                        onResend = { taps += "resend" },
                    )
                }
            }
        }
    }

    /**
     * A hidden state composes nothing at all -- not a collapsed row, not an empty Surface. Home's layout is a
     * column of measured children and a zero-height placeholder is still a child.
     * Mutation: return an empty `Surface` instead of returning early -> `assertDoesNotExist` fails.
     */
    @Test
    fun aHiddenBannerComposesNothing() {
        banner(VerificationState.HIDDEN)
        compose.onNodeWithTag(Tags.HOME_VERIFY_BANNER).assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertDoesNotExist()
    }

    /**
     * The banner names the address, because "we sent a link" with no address beside it cannot be checked
     * against an inbox -- and the address on file may be the typo that caused the whole problem.
     * Mutation: render `AuthCopy.verifyBanner("")` -> the `onNodeWithText` for the full sentence fails.
     */
    @Test
    fun theBannerNamesTheAddressAndOffersResend() {
        banner(VerificationState(show = true, email = "k@example.com", busy = false, notice = null))
        compose.onNodeWithTag(Tags.HOME_VERIFY_BANNER).assertIsDisplayed()
        compose.onNodeWithText("Verify your email — we sent a link to k@example.com").assertIsDisplayed()
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertIsEnabled().performClick()
        assertEquals(listOf("resend"), taps)
    }

    /**
     * While a resend is in flight the button is OFF, not hidden: it is the control the person just pressed,
     * and removing it under their thumb is the flicker that makes people press twice.
     * Mutation: ignore `state.busy` on the button -> `assertIsNotEnabled` fails.
     */
    @Test
    fun theResendIsDisabledWhileItIsInFlight() {
        banner(VerificationState(show = true, email = "k@example.com", busy = true, notice = null))
        compose.onNodeWithTag(Tags.HOME_VERIFY_RESEND).assertIsNotEnabled()
    }

    /** And its answer -- the cooldown above all -- is rendered where the person is looking. */
    @Test
    fun theResendAnswerIsShownOnTheBanner() {
        banner(
            VerificationState(
                show = true,
                email = "k@example.com",
                busy = false,
                notice = AuthCopy.mailRateLimited(37),
            ),
        )
        compose.onNodeWithTag(Tags.HOME_VERIFY_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.mailRateLimited(37)).assertIsDisplayed()
    }

    /**
     * The block says the state in WORDS, not by colour alone (app spec: state is never carried by colour).
     * Mutation: render only a coloured dot -> both `onNodeWithText` assertions fail.
     */
    @Test
    fun theBlockSaysConfirmedInWordsAndOffersNoResend() {
        block(SettingsUiState(email = "k@example.com", emailVerified = true))
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_STATE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.EMAIL_VERIFIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_RESEND).assertDoesNotExist()
    }

    /** The other side of the same rule: unconfirmed says so, and offers the same Resend the banner does. */
    @Test
    fun theBlockSaysNotConfirmedInWordsAndOffersResend() {
        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = false,
                verification = VerificationState(show = true, email = "k@example.com", busy = false, notice = null),
            ),
        )
        compose.onNodeWithText(AuthCopy.EMAIL_UNVERIFIED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_RESEND).assertIsDisplayed()
    }

    /**
     * Change email needs both boxes. An address with no password is a request the API refuses with a 401
     * after spending an argon2 run, and the button being off says so before the tap.
     * Mutation: drop `state.emailDirty` from the enabled expression -> `assertIsNotEnabled` fails.
     */
    @Test
    fun changeEmailIsOffWithoutThePassword() {
        block(SettingsUiState(email = "k@example.com", emailVerified = true, newEmail = "new@example.com"))
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsNotEnabled()
    }

    /** With both boxes it is live, and one tap is one submit. */
    @Test
    fun changeEmailIsOnWithBothBoxes() {
        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = true,
                newEmail = "new@example.com",
                emailPassword = "correct horse",
            ),
        )
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_SAVE).assertIsEnabled().performClick()
        assertEquals(listOf("submit"), taps)
    }

    /**
     * The confirmation says the address has NOT moved yet, and stays on screen. A sentence that faded would
     * be unreadable by anyone who looked away, and unassertable by a flow.
     */
    @Test
    fun theConfirmationSaysTheAddressHasNotMovedYet() {
        block(
            SettingsUiState(
                email = "k@example.com",
                emailVerified = true,
                emailNotice = AuthCopy.changeEmailSent("new@example.com"),
            ),
        )
        compose.onNodeWithTag(Tags.SETTINGS_EMAIL_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.changeEmailSent("new@example.com")).assertIsDisplayed()
    }
}
