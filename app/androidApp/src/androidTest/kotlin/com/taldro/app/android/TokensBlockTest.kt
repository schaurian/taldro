package com.taldro.app.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.TokenSecret
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.TokensActions
import com.taldro.app.ui.screens.TokensBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.TokenExpiry
import com.taldro.app.vm.TokensUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Settings › *Devices and tokens* on a device, and the one surface in this app that carries `FLAG_SECURE`.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class TokensBlockTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = Instant.parse("2026-09-18T12:00:00Z")

    @Suppress("LongParameterList") // One argument per field a row can differ in; every call site names them.
    private fun row(
        id: String,
        name: String,
        kind: TokenKind = TokenKind.SESSION,
        current: Boolean = false,
        readOnly: Boolean = false,
        expiresAt: Instant? = null,
    ) = TokenDto(
        createdAt = now - 30.days,
        current = current,
        id = id,
        name = name,
        expiresAt = expiresAt,
        kind = kind,
        lastUsedAt = null,
        readOnly = readOnly,
    )

    private fun flag(): Int = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE

    private val taps = mutableListOf<String>()
    private var clipboard: ClipboardManager? = null

    private fun actions() =
        TokensActions(
            revoke = { taps += "revoke:$it" },
            openCreate = { taps += "openCreate" },
            cancelCreate = { taps += "cancelCreate" },
            setName = {},
            setExpiry = {},
            setReadOnly = {},
            create = { taps += "create" },
            markCopied = { taps += "markCopied" },
            dismissSecret = { taps += "dismissSecret" },
        )

    /**
     * The block takes lambdas rather than the view model, like `SignInScreen` does, so these cases can drive
     * it on a device without a graph, an engine or a session: they are about what it RENDERS for a state.
     */
    private fun show(state: TokensUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                clipboard = LocalClipboardManager.current
                // fillMaxWidth, and not a bare `Column`: a token row lays its text column out with
                // `Modifier.weight(1f)` beside a full-width hold control, so in a container that wraps its
                // content that column measures at zero width and every word in it wraps to one character a
                // line. The row is then composed, enormously tall, and displayed nowhere.
                Column(Modifier.fillMaxWidth()) {
                    TokensBlock(state = state, actions = actions(), clipboard = LocalClipboardManager.current)
                }
            }
        }
    }

    /**
     * Every row says which credential it is, whether it may write and when it stops working -- in words.
     * Mutation: render only `token.name` on a row -> `onNodeWithText("Read-only")` fails.
     */
    @Test
    fun everyRowNamesItsKindItsExpiryAndItsFlag() {
        show(
            TokensUiState(
                tokens =
                    listOf(
                        row("t-1", "phone", current = true),
                        row("t-2", "backup", kind = TokenKind.API, readOnly = true, expiresAt = now + 6.days),
                    ),
            ),
        )
        compose.onNodeWithTag(Tags.settingsTokenBadges("t-1")).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.BADGE_THIS_DEVICE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.settingsTokenBadges("t-2")).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.BADGE_API_TOKEN).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.BADGE_READ_ONLY).assertIsDisplayed()
    }

    /**
     * Four presets and nothing else: `expires_in_days` is bounded 1…3650, so a free number field would offer
     * a value the server refuses.
     * Mutation: drop the `Year` preset -> its node does not exist.
     */
    @Test
    fun theCreatePanelOffersTheFourExpiriesAndTheReadOnlySwitch() {
        show(TokensUiState(creating = true))
        TokenExpiry.entries.forEach { compose.onNodeWithTag(Tags.settingsTokenExpiry(it)).assertIsDisplayed() }
        compose.onNodeWithTag(Tags.SETTINGS_TOKEN_READ_ONLY).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.READ_ONLY_HELP).assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.TOKEN_NAME_HELP).assertIsDisplayed()
    }

    /**
     * The secret is on screen in the clear, once, with the sentence that says so and a one-tap copy.
     * Mutation: render `state.secret.toString()` instead of `.reveal()` -> the value is not on screen and
     * "TokenSecret(hidden)" is.
     */
    @Test
    fun theSecretIsShownOnceWithACopyControlAndTheWarning() {
        show(TokensUiState(secret = TokenSecret("tal_abcdefgh"), secretName = "backup"))
        compose.onNodeWithTag(Tags.SETTINGS_TOKEN_SECRET).assertIsDisplayed()
        compose.onNodeWithText("tal_abcdefgh").assertIsDisplayed()
        compose.onNodeWithText(AuthCopy.TOKEN_CREATED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_TOKEN_SECRET_COPY).performClick()
        compose.waitForIdle()
        assertEquals(
            "tal_abcdefgh",
            compose.runOnIdle {
                clipboard
                    ?.getText()
                    ?.text
            },
        )
        assertEquals(listOf("markCopied"), taps)
    }

    /**
     * Dismissed means gone: no node holds the value, and no listing can bring it back.
     * Mutation: leave the secret node composed under the list -> `assertDoesNotExist` fails.
     */
    @Test
    fun dismissingTheSecretRemovesItAndTheListIsBackWithoutIt() {
        show(TokensUiState(tokens = listOf(row("t-1", "phone", current = true))))
        compose.onNodeWithTag(Tags.SETTINGS_TOKEN_SECRET).assertDoesNotExist()
        compose.onNodeWithText("tal_abcdefgh").assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_TOKEN_CREATE).assertIsDisplayed()
    }

    /**
     * `FLAG_SECURE` belongs to the secret panel and to nothing above it. A whole screen marked secure would
     * blank every screenshot of Settings -- `AuthShotsTest`'s among them -- and would stay set for as long as
     * Settings is open.
     * Mutation: hoist `SecureSurface()` to the block's top level -> `assertEquals(0, flag())` fails.
     */
    @Test
    fun theSecretPanelIsTheOnlyOneThatIsSecured() {
        show(TokensUiState(tokens = listOf(row("t-1", "phone", current = true))))
        compose.waitForIdle()
        assertEquals(0, flag())
    }

    /** The other half of the same rule: with a secret on screen, the window IS secure. */
    @Test
    fun theSecretPanelSecuresTheWindow() {
        show(TokensUiState(secret = TokenSecret("tal_abcdefgh"), secretName = "backup"))
        compose.waitForIdle()
        assertEquals(WindowManager.LayoutParams.FLAG_SECURE, flag())
    }
}
