package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.LegalLinks
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SignInUiState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The privacy policy, reachable from inside the app (the Play Store asks for it before an account exists). The
 * link must open the marketing site's page in the browser and be the only legal link, and the sign-in screen
 * must carry it. Settings' About carries the same composable; flow 12 asserts it there.
 */
@RunWith(RobolectricTestRunner::class)
class LegalLinksTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private val uriHandler =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    @Before
    fun composeResources() = installComposeResourcesContext()

    /**
     * Mutation: point `PRIVACY_URL` elsewhere -> "expected:<[https://taldro.com/privacy]>"; add a second
     * `TextButton` to `LegalLinks` -> "Expected '1' nodes but found '2'".
     */
    @Test
    fun theOnlyLinkOpensThePrivacyPageOnTaldroCom() {
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                TaldroTheme(darkTheme = false) { LegalLinks() }
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithTag(Tags.LEGAL_PRIVACY).performClick()
        assertEquals(listOf("https://taldro.com/privacy"), opened)
    }

    /** Mutation: drop `LegalLinks(...)` from `SignInScreen` -> "Failed to perform performScrollTo... legal.privacy". */
    @Test
    fun theSignInScreenCarriesThePrivacyLink() {
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                TaldroTheme(darkTheme = false) {
                    SignInScreen(state = SignInUiState(), notice = null, actions = noActions)
                }
            }
        }
        compose
            .onNodeWithTag(Tags.LEGAL_PRIVACY)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf("https://taldro.com/privacy"), opened)
    }

    private val noActions =
        SignInActions(
            setBaseUrl = {},
            setPlainHttpAccepted = {},
            setEmail = {},
            setPassword = {},
            setDisplayName = {},
            setInviteCode = {},
            submit = {},
            register = {},
            toggleRegister = {},
            openForgot = {},
            closeForgot = {},
            sendReset = {},
        )
}
