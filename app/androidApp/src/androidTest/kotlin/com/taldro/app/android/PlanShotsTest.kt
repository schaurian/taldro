package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AllowanceDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanKey
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SettingsPlanBlock
import com.taldro.app.ui.screens.VoiceState
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.PlanUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime

/**
 * `PL01`--`PL11`, light and dark: the eleven surfaces the web captures in `ui/web/scripts/plans-screenshots.mjs`,
 * in the same states, so `web-parity-shots/` holds each pair side by side (plans plan, decided question 14).
 * Evidence, not assertions. Every case composes a STATELESS half from fixed state -- no view model, no server,
 * no account, and a key that is a key's shape and nothing more.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlanShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val plain = PlanActions(onBack = {}, onRetry = {})

    private fun shoot(
        name: String,
        scrollTo: String? = null,
        content: @Composable () -> Unit,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent { TaldroTheme(darkTheme = dark.value) { content() } }
        scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
        save("$name-android-light")
        compose.runOnIdle { dark.value = true }
        scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
        save("$name-android-dark")
    }

    private fun plan(
        state: PlanUiState,
        scrollTo: String? = null,
        name: String,
    ) = shoot(name, scrollTo) { PlanScreen(state = state, actions = plain, now = PlanSamples.NOW) }

    /** Free: the About line, the items with a bar, no seats, no AI, and **Enter a plan key** with the free hint. */
    @Test
    fun pl01_free() = plan(PlanUiState(plan = PlanSamples.free()), name = "PL01")

    /** Teams: seats, items at 92 %, the AI line; scrolled to the key held and the renewal hint. */
    @Test
    fun pl02_teams() = plan(PlanUiState(plan = PlanSamples.teams()), scrollTo = Tags.PLAN_KEY_HINT, name = "PL02")

    /** In grace: "— expired, grace until …", "it renews when the invoice is paid", no "until" on the AI line. */
    @Test
    fun pl03_grace() = plan(PlanUiState(plan = PlanSamples.grace()), name = "PL03")

    /** Lapsed: Free, whose plan expired, what changed, the key "(expired)". */
    @Test
    fun pl04_lapsed() = plan(PlanUiState(plan = PlanSamples.lapsed()), scrollTo = Tags.planHeld(0), name = "PL04")

    /** Over the limit: the bar full and the read-only warning. */
    @Test
    fun pl05_over() = plan(PlanUiState(plan = PlanSamples.over()), scrollTo = Tags.PLAN_ITEMS_WARNING, name = "PL05")

    /** A claimed key: the refusal in its own words, the code beside it, the key still in the field. */
    @Test
    fun pl06_claimed() =
        plan(
            PlanUiState(
                plan = PlanSamples.free(),
                key = PlanKey(PlanSamples.PLAN_KEY),
                keyRefusal = PlanCopy.KEY_CLAIMED,
                keyRefusalCode = "conflict",
            ),
            scrollTo = Tags.PLAN_KEY_REFUSAL_CODE,
            name = "PL06",
        )

    /** Removing a key: the inline confirmation, the sentence that says it can be pasted back, the hold. */
    @Test
    fun pl07_removing() =
        plan(
            PlanUiState(plan = PlanSamples.teams(), confirmingKeyId = PlanSamples.KEY_ID),
            scrollTo = Tags.planHeldConfirm(0),
            name = "PL07",
        )

    /** Instance mode: the operator's note, no field, no keys. */
    @Test
    fun pl08_instance() = plan(PlanUiState(plan = PlanSamples.instance()), scrollTo = Tags.PLAN_INSTANCE, name = "PL08")

    /** Settings' Plan group: the web's account card, word for word. */
    @Test
    fun pl09_settings_group() =
        shoot("PL09") {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    SettingsPlanBlock(PlanSamples.teams(), onOpen = {}, now = PlanSamples.NOW)
                }
            }
        }

    /** **New item** refused at the limit on Home: the plan's sentence, the code, **See your plan**, no Retry. */
    @Test
    fun pl10_refused_create() =
        shoot("PL10") {
            CompositionLocalProvider(LocalOpenPlan provides {}) {
                ErrorBanner(
                    error =
                        TaldroError.PlanRefused(
                            PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000L, used = 2000L),
                            403,
                            "limit",
                            "req-7f3a",
                        ),
                    tag = Tags.HOME_ERROR,
                    codeTag = Tags.HOME_ERROR_CODE,
                    retryTag = Tags.HOME_ERROR_RETRY,
                    onRetry = {},
                )
            }
        }

    /** **Ask** with the plan's allowance spent: "No AI actions left until …" where the counter stands. */
    @Test
    fun pl11_ask_spent() =
        shoot("PL11") {
            AskScreen(
                state =
                    AskUiState(
                        canAsk = true,
                        myAi =
                            MyAi(
                                access = AiAccess.TASTE,
                                plan = PlanName.TEAMS,
                                planStatus = PlanStatus.ACTIVE,
                                allowance =
                                    AllowanceDto(
                                        periodEnd = PlanSamples.at("2026-11-14T12:00:00Z"),
                                        periodStart = PlanSamples.at("2026-10-14T12:00:00Z"),
                                        pooled = true,
                                        granted = 2400L,
                                        remaining = 0L,
                                        resetsAt = PlanSamples.at("2026-11-14T12:00:00Z"),
                                        rolledOver = 300L,
                                    ),
                            ),
                    ),
                actions =
                    AskActions(
                        onBack = {},
                        onTyped = {},
                        onSend = {},
                        onNewConversation = {},
                        onThreads = {},
                        onOpenItem = {},
                    ),
                voice = VoiceState(micAvailable = false),
            )
        }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
