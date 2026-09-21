package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanView
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.PlanViewModel
import kotlin.time.Clock
import kotlin.time.Instant

/** Every control the plan screen offers, as lambdas: the screen decides nothing, as `AskActions`. */
@Suppress("LongParameterList") // One lambda per control; a data class of lambdas is the same list with a name.
class PlanActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onKey: (String) -> Unit = {},
    val onRedeem: () -> Unit = {},
    val onAskRemove: (String) -> Unit = {},
    val onCancelRemove: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
)

/**
 * **Your plan** (#186): the About line and the status, the seats, the items, the AI, the keys held and the key
 * form, in the web page's order (plans plan, decided question 3). Stateless: [PlanDestination] holds the view
 * model, and `PlanShotsTest` composes this from fixed state.
 *
 * No `ThumbBar`: the one primary action on this screen belongs beside the field it acts on. The column ends in
 * [Tags.PLAN_END], a spacer that is the Maestro anchor under the last control -- flow 17 (#295) measured what
 * happens to a tap aimed at a control with nothing under it.
 */
@Composable
fun PlanScreen(
    state: PlanUiState,
    actions: PlanActions,
    modifier: Modifier = Modifier,
    now: Instant = Clock.System.now(),
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.PLAN_ROOT),
    ) {
        ScreenHeader(title = PlanCopy.PLAN_TITLE, backTag = Tags.PLAN_BACK, onBack = actions.onBack)
        ProgressHairline(visible = state.loading, modifier = Modifier.testTag(Tags.PLAN_PROGRESS))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(SECTION_GAP_DP.dp),
        ) {
            if (state.unavailable) {
                Text(
                    PlanCopy.PLAN_UNAVAILABLE,
                    Modifier.testTag(Tags.PLAN_UNAVAILABLE),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            val error = state.loadError
            if (error != null && state.plan == null) {
                ErrorBanner(
                    error = error,
                    tag = Tags.PLAN_ERROR,
                    codeTag = Tags.PLAN_ERROR_CODE,
                    retryTag = Tags.PLAN_ERROR_RETRY,
                    onRetry = actions.onRetry,
                )
            }
            state.plan?.let { plan -> PlanBody(plan, state, actions, now) }
            Spacer(Modifier.fillMaxWidth().height(END_DP.dp).testTag(Tags.PLAN_END))
        }
    }
}

/** The sections of a plan that has been read. Tasks 6 to 8 of the plans plan add the rest in this order. */
@Suppress("UnusedParameter") // Tasks 7 and 8 of the plans plan render the key form and the keys held from these.
@Composable
private fun PlanBody(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
    now: Instant,
) {
    val view = PlanCopy.planView(plan, now)
    AboutSection(view)
}

@Composable
private fun AboutSection(view: PlanView) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(view.about, Modifier.testTag(Tags.PLAN_ABOUT), style = MaterialTheme.typography.titleMedium)
        view.aboutNote?.let {
            Text(
                it,
                Modifier.testTag(Tags.PLAN_ABOUT_NOTE),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        view.status?.let {
            Text(it, Modifier.testTag(Tags.PLAN_STATUS), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The stateful host: the view model, and a read each time the screen is shown (decided question 13). */
@Composable
fun PlanDestination(
    vm: PlanViewModel,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.refresh() }
    PlanScreen(state = state, actions = PlanActions(onBack = onBack, onRetry = vm::refresh))
}

private const val GUTTER_DP = 16
private const val SECTION_GAP_DP = 24
private const val END_DP = 48
