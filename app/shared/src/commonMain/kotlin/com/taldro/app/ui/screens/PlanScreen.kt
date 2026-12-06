package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanView
import com.taldro.app.platform.storePolicy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.icons.TaldroIcons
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
    keyEntry: Boolean = storePolicy().planKeyEntry,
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
            state.plan?.let { plan -> PlanBody(plan, state, actions, now, keyEntry) }
            Spacer(Modifier.fillMaxWidth().height(END_DP.dp).testTag(Tags.PLAN_END))
        }
    }
}

/**
 * The sections of a plan that has been read, in the web page's order: About and status, Seats, Items, AI, the
 * keys held, the key form, and the one result line under it. Without [keyEntry] (iOS, see `StorePolicy`) the
 * keys are listed but cannot be removed, and there is no key form.
 */
@Composable
private fun PlanBody(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
    now: Instant,
    keyEntry: Boolean,
) {
    val view = PlanCopy.planView(plan, now)
    AboutSection(view)
    view.seats?.let { seats ->
        Section(PlanCopy.SEATS_HEADING) {
            Line(seats, Tags.PLAN_SEATS)
            view.seatsNote?.let { Note(it, Tags.PLAN_SEATS_NOTE) }
        }
    }
    ItemsSection(view)
    view.ai?.let { ai ->
        Section(PlanCopy.AI_HEADING) {
            Line(ai, Tags.PLAN_AI)
            view.aiNote?.let { Note(it, Tags.PLAN_AI_NOTE) }
        }
    }
    HeldSection(plan, state, actions, now, keyEntry)
    if (keyEntry || !plan.redeemable) KeySection(plan, state, actions)
    state.result?.let {
        Text(
            it,
            Modifier.testTag(Tags.PLAN_RESULT).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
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

/** One section: a 14/600 heading and its lines, as Settings' groups (redesign spec 3.7). */
@Composable
private fun Section(
    heading: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            heading,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

@Composable
private fun Line(
    text: String,
    tag: String,
) {
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Note(
    text: String,
    tag: String,
) {
    Text(
        text,
        Modifier.testTag(tag),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The items: the count, the bar where there is a limit, and the warning. The warning is in the `pending`
 * palette the web uses (on this app `trashedContainer`), because being at or over the limit is a pause and not
 * an error -- and it is a sentence, so it is never carried by the colour alone.
 */
@Composable
private fun ItemsSection(view: PlanView) {
    Section(PlanCopy.ITEMS_HEADING) {
        Line(view.items, Tags.PLAN_ITEMS)
        view.itemsPercent?.let { percent ->
            AccountProgressBar(
                progress = { percent / PERCENT },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = PlanCopy.ITEMS_BAR_LABEL }
                        .testTag(Tags.PLAN_ITEMS_BAR),
            )
        }
        view.itemsWarning?.let { warning ->
            PlanItemsWarning(warning)
        }
    }
}

/**
 * The spec's Warning (section 5): a triangle in `--foreground`, weight 600, on `--muted` with a 1 dp `--foreground`
 * edge. No amber, and no red either: nothing is lost by not acting yet. Public so a pixel test can compose it alone.
 */
@Composable
fun PlanItemsWarning(
    warning: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PlanWarningIcon, contentDescription = null, modifier = Modifier.size(WARNING_ICON_DP.dp))
            Text(
                warning,
                Modifier.testTag(Tags.PLAN_ITEMS_WARNING),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** **Your plan keys**: one row per key, each with **Remove key…**, which opens its own confirmation. */
@Composable
private fun HeldSection(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
    now: Instant,
    removable: Boolean,
) {
    if (plan.held.isEmpty()) return
    Section(PlanCopy.HELD_HEADING, Modifier.testTag(Tags.PLAN_HELD_LIST)) {
        plan.held.forEachIndexed { n, h ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    PlanCopy.heldLine(h, now),
                    Modifier.testTag(Tags.planHeld(n)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                when {
                    // No Remove on iOS: a removed key could only be pasted back on the web (StorePolicy).
                    !removable -> Unit
                    state.confirmingKeyId == h.keyId -> RemoveConfirmation(n, h, state, actions)
                    else ->
                        // Destructive inline (spec section 3): ghost, `--destructive` text AND the trash glyph,
                        // never red alone.
                        TextButton(
                            onClick = { actions.onAskRemove(h.keyId) },
                            enabled = state.removingKeyId == null,
                            shape = MaterialTheme.shapes.medium,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier =
                                Modifier
                                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                                    .semantics { contentDescription = PlanCopy.removeActionLabel(h) }
                                    .testTag(Tags.planHeldRemove(n)),
                        ) {
                            Icon(TaldroIcons.Trash, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(PlanCopy.REMOVE_ACTION)
                        }
                }
            }
        }
    }
}

/**
 * The web's confirmation dialog, inline: this app has no dialogs, and a destructive action here is a 600 ms hold
 * (spec 3.3). The sentence that makes removing safe -- nothing is deleted, it can be pasted back -- stands
 * directly above the hold, so it is read before the hold is pressed.
 */
@Composable
private fun RemoveConfirmation(
    n: Int,
    h: HeldPlanDto,
    state: PlanUiState,
    actions: PlanActions,
) {
    AccountCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PlanCopy.REMOVE_TITLE, style = MaterialTheme.typography.titleSmall)
            Text(
                PlanCopy.removeBody(h),
                Modifier.testTag(Tags.planHeldBody(n)),
                style = MaterialTheme.typography.bodyMedium,
            )
            state.removeFailure?.let {
                Text(
                    it,
                    Modifier.testTag(Tags.PLAN_REMOVE_FAILURE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            HoldToConfirm(
                label = PlanCopy.REMOVE_CONFIRM,
                onConfirm = { actions.onRemove(h.keyId) },
                enabled = state.removingKeyId == null,
                destructive = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.planHeldConfirm(n)),
            )
            TextButton(
                onClick = actions.onCancelRemove,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.planHeldCancel(n)),
            ) { Text("Cancel") }
        }
    }
}

/**
 * **Enter a plan key** (#186), only where `redeemable`; the operator's note in its place otherwise. The field is
 * `PlanUiState.key` and nothing else -- no `rememberSaveable`, which Android may write to disk (plans plan,
 * decided question 8). Multi-line so the whole key can be checked by eye. `KeyboardType.Ascii` with
 * autocorrect off, and deliberately NOT `KeyboardType.Password`: a password field invites the autofill service
 * to offer to SAVE what was typed, which would put the key in a third party's store.
 */
@Composable
private fun KeySection(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
) {
    if (!plan.redeemable) {
        Text(
            PlanCopy.INSTANCE_NOTE,
            Modifier.testTag(Tags.PLAN_INSTANCE),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Section(PlanCopy.KEY_HEADING) {
        Note(if (plan.held.isEmpty()) PlanCopy.KEY_HINT_FREE else PlanCopy.KEY_HINT_RENEWAL, Tags.PLAN_KEY_HINT)
        OutlinedTextField(
            value = state.key.reveal(),
            onValueChange = actions.onKey,
            label = { Text(PlanCopy.KEY_LABEL) },
            placeholder = { Text(PlanCopy.KEY_PLACEHOLDER) },
            supportingText = { Text(PlanCopy.KEY_DESCRIPTION) },
            minLines = KEY_MIN_LINES,
            maxLines = KEY_MAX_LINES,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.PLAN_KEY_FIELD),
        )
        state.keyRefusal?.let { line ->
            Text(
                line,
                Modifier.testTag(Tags.PLAN_KEY_REFUSAL).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                state.keyRefusalCode.orEmpty(),
                Modifier.testTag(Tags.PLAN_KEY_REFUSAL_CODE),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = actions.onRedeem,
            enabled = state.canRedeem,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PLAN_KEY_SUBMIT),
        ) { Text(if (state.redeeming) PlanCopy.KEY_SUBMITTING else PlanCopy.KEY_SUBMIT) }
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
    PlanScreen(
        state = state,
        actions =
            PlanActions(
                onBack = onBack,
                onRetry = vm::refresh,
                onKey = vm::setKey,
                onRedeem = vm::redeem,
                onAskRemove = vm::askRemove,
                onCancelRemove = vm::cancelRemove,
                onRemove = vm::remove,
            ),
    )
}

private const val GUTTER_DP = 16
private const val SECTION_GAP_DP = 24
private const val END_DP = 48
private const val PERCENT = 100f
private const val KEY_MIN_LINES = 3
private const val KEY_MAX_LINES = 6
private const val WARNING_ICON_DP = 20

/**
 * The spec's `TriangleAlert` (section 5), private here because the shared icon set has no warning glyph yet. Filled
 * black and tinted by `Icon()` from `LocalContentColor`, as `TaldroIcons` are. Path: Material "warning" (Apache 2.0).
 */
private val PlanWarningIcon: ImageVector =
    ImageVector
        .Builder(
            name = "warning",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes("M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z"),
            fill = SolidColor(Color.Black),
        ).build()
