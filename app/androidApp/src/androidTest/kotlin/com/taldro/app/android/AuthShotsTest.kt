package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.VerificationState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.screens.EmailBlock
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import com.taldro.app.vm.SignInMode
import com.taldro.app.vm.SignInUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Light and dark captures of every surface this lane adds, saved the way `BrandMarkTest` saves its own --
 * `compose.onRoot().captureToImage()` into the debug app's `files/brand-screenshots`. They are evidence for
 * `docs/brand/validation.md`, not assertions: nothing in the repository compares them, and a diff is read by
 * a person.
 */
@RunWith(AndroidJUnit4::class)
class AuthShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun noActions() = SignInActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test
    fun the_forgot_mode_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                SignInScreen(
                    state =
                        SignInUiState(
                            baseUrl = "https://ui.taldro.com",
                            email = "k@example.com",
                            mode = SignInMode.Forgot,
                            forgotSent = true,
                            errorMessage = AuthCopy.FORGOT_SENT,
                            capability = AuthCapability(email = true, registration = Registration.INVITE),
                        ),
                    notice = null,
                    actions = noActions(),
                )
            }
        }
        save("android-signin-forgot-light")
        compose.runOnIdle { dark.value = true }
        save("android-signin-forgot-dark")
    }

    @Test
    fun the_invite_only_register_form_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                SignInScreen(
                    state =
                        SignInUiState(
                            baseUrl = "https://ui.taldro.com",
                            email = "k@example.com",
                            displayName = "Kim",
                            mode = SignInMode.Register,
                            capability = AuthCapability(email = true, registration = Registration.INVITE),
                        ),
                    notice = null,
                    actions = noActions(),
                )
            }
        }
        save("android-signin-invite-light")
        compose.runOnIdle { dark.value = true }
        save("android-signin-invite-dark")
    }

    @Test
    fun the_account_email_block_is_captured_light_and_dark() {
        val dark = mutableStateOf(false)
        val state =
            SettingsUiState(
                email = "k@example.com",
                savedDisplayName = "Kim",
                emailVerified = false,
                newEmail = "new@example.com",
                emailPassword = "correct horse",
                verification = VerificationState(show = true, email = "k@example.com", busy = false, notice = null),
            )
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Column {
                    VerificationBanner(
                        state = state.verification,
                        onResend = {},
                        bannerTag = Tags.HOME_VERIFY_BANNER,
                        resendTag = Tags.HOME_VERIFY_RESEND,
                        noticeTag = Tags.HOME_VERIFY_NOTICE,
                    )
                    EmailBlock(state = state, onNewEmail = {}, onPassword = {}, onSubmit = {}, onResend = {})
                }
            }
        }
        save("android-account-email-light")
        compose.runOnIdle { dark.value = true }
        save("android-account-email-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
