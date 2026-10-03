package com.taldro.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.ProposalLine
import com.taldro.app.ai.ProposalLines
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.OpView
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.ui.Tags
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.body
import com.taldro.app.vm.ProposalCardState
import kotlin.time.Instant

/** The card's taps, as one parameter. Every one of them is a person's tap; none runs on its own. */
data class ProposalCardActions(
    val onPick: (index: Int, itemId: String?, toId: String?) -> Unit,
    val onToggle: (index: Int) -> Unit,
    val onDoIt: () -> Unit,
    val onCancel: () -> Unit,
    val onUndo: () -> Unit,
    val onOpenItem: (String) -> Unit,
)

/**
 * **Do it** in the danger colour: a selected trash, or more than ten items written. Exposed as semantics so a
 * test can read the decision without sampling pixels; the web's twin is `data-danger`.
 */
val ProposalDanger: SemanticsPropertyKey<Boolean> = SemanticsPropertyKey("ProposalDanger")
private var SemanticsPropertyReceiver.proposalDanger by ProposalDanger

/** A box's contents are listed up to this many; the rest behind "and k more". */
private const val SHOWN_CONTENTS = 5

/**
 * What an assistant turn proposes to change, under its answer (#460) -- the web's `ProposalCard.tsx` in Compose.
 *
 * **Nothing changes before the tap.** No effect, no composition-time request: the only writes are [actions]'
 * three buttons, and the view model sends them only from there. The card is drawn from [view] -- fields the
 * SERVER read from the database -- never from the model's prose (spec D11).
 *
 * **One live line.** The outcome -- done, undone, cancelled, or why a tap did not work -- is one polite live
 * region that is always composed, so a change to it is announced.
 */
@Composable
fun ProposalCard(
    view: ProposalView,
    card: ProposalCardState,
    now: Instant,
    actions: ProposalCardActions,
    modifier: Modifier = Modifier,
) {
    val proposed = view.state == ProposalState.PROPOSED
    val lines = ProposalLines.linesOf(view)
    Column(
        modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.medium)
            .padding(12.dp)
            .testTag(Tags.ASK_PROPOSAL),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (proposed) {
            Text(
                AiCopy.ACTION_HEADER,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
            )
        }
        lines.forEach { line ->
            LineRow(
                line = line,
                op = view.ops.first { it.index == line.index },
                proposed = proposed,
                several = view.ops.size > 1,
                card = card,
                actions = actions,
            )
        }
        if (proposed) Buttons(view, card, actions)
        Text(
            listOfNotNull(ProposalLines.stateLine(view), card.notice).joinToString(" "),
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(Tags.ASK_PROPOSAL_OUTCOME),
            style = MaterialTheme.typography.body,
        )
        ProposalLines.leftOf(view).forEach { left ->
            TextButton(
                onClick = { actions.onOpenItem(left.item.id) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp),
            ) {
                Text(ProposalLines.leftLine(left))
            }
        }
        if (ProposalLines.canUndo(view, now)) {
            OutlinedButton(
                onClick = actions.onUndo,
                enabled = !card.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_PROPOSAL_UNDO),
            ) {
                Text(if (card.undoing) AiCopy.ACTION_UNDOING else AiCopy.ACTION_UNDO)
            }
        }
    }
}

@Composable
private fun Buttons(
    view: ProposalView,
    card: ProposalCardState,
    actions: ProposalCardActions,
) {
    val danger = ProposalLines.isDanger(view, card.unchecked)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The theme's danger colour, as the web's `color="danger"`: the same hexes as the M3 error role.
        Button(
            onClick = actions.onDoIt,
            enabled = !card.busy && ProposalLines.canConfirm(view, card.picks, card.unchecked),
            shape = MaterialTheme.shapes.medium,
            colors =
                if (danger) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            modifier =
                Modifier
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .semantics { proposalDanger = danger }
                    .testTag(Tags.ASK_PROPOSAL_DO_IT),
        ) {
            Text(ProposalLines.doItLabel(view, card.unchecked))
        }
        OutlinedButton(
            onClick = actions.onCancel,
            enabled = !card.busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_PROPOSAL_CANCEL),
        ) {
            Text(AiCopy.ACTION_CANCEL)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineRow(
    line: ProposalLine,
    op: OpView,
    proposed: Boolean,
    several: Boolean,
    card: ProposalCardState,
    actions: ProposalCardActions,
) {
    val blocked = line.blocked != null
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (proposed && several && !blocked) {
            ToggleRow(
                label = line.text,
                checked = line.index !in card.unchecked,
                onCheckedChange = { actions.onToggle(line.index) },
                tag = Tags.askProposalOp(line.index),
                kind = ToggleKind.Checkbox,
                enabled = !card.busy,
                labelStyle = MaterialTheme.typography.body,
            )
        } else {
            Text(
                line.text,
                style = MaterialTheme.typography.body,
                color = if (blocked) dim else MaterialTheme.colorScheme.onSurface,
            )
        }
        line.blocked?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = dim) }
        line.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = dim) }
        if (proposed && !blocked) LineChoices(line, card, actions)
        Contents(line.contents)
        // Once it is done, the names become the item chips the answer already uses.
        if (!proposed && op.items.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                op.items.forEach { item ->
                    OutlinedButton(
                        onClick = { actions.onOpenItem(item.id) },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The "which one?" and "where?" chips of one line that is still open. */
@Composable
private fun LineChoices(
    line: ProposalLine,
    card: ProposalCardState,
    actions: ProposalCardActions,
) {
    val picked = card.picks[line.index]
    if (line.choices.isNotEmpty()) {
        Choices(line.choices, picked?.itemId, card.busy, { n -> Tags.askProposalChoice(line.index, n) }) {
            actions.onPick(line.index, it, null)
        }
    }
    if (line.toChoices.isNotEmpty()) {
        Choices(line.toChoices, picked?.toId, card.busy, { n -> Tags.askProposalWhere(line.index, n) }) {
            actions.onPick(line.index, null, it)
        }
    }
}

@Composable
private fun Contents(contents: List<AskItem>) {
    if (contents.isEmpty()) return
    var all by remember(contents) { mutableStateOf(false) }
    val shown = if (all) contents else contents.take(SHOWN_CONTENTS)
    shown.forEach { item ->
        Text(
            item.name,
            Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val more = contents.size - shown.size
    if (more > 0) {
        TextButton(
            onClick = { all = true },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp),
        ) {
            Text(AiCopy.actionMore(more))
        }
    }
}

/**
 * Up to five chips, each the name and where it is, as ONE group of radio buttons: TalkBack reads
 * "Cordless drill · Garage, radio button, selected". Picking is local; nothing is sent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(
    options: List<AskItem>,
    selectedId: String?,
    busy: Boolean,
    tag: (Int) -> String,
    onPick: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { n, item ->
            val selected = item.id == selectedId
            val scheme = MaterialTheme.colorScheme
            Row(
                Modifier
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .background(
                        if (selected) scheme.secondaryContainer else scheme.surface,
                        MaterialTheme.shapes.medium,
                    ).border(
                        BorderStroke(1.dp, if (selected) scheme.primary else scheme.outline),
                        MaterialTheme.shapes.medium,
                    ).selectable(
                        selected = selected,
                        enabled = !busy,
                        role = Role.RadioButton,
                        onClick = { onPick(item.id) },
                    ).padding(horizontal = 12.dp)
                    .testTag(tag(n)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // The tick is the selection's non-colour cue; the screen reader has the selected state.
                if (selected) Icon(TaldroIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    AiCopy.actionChip(item.name, AiCopy.actionPath(item.path)),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                )
            }
        }
    }
}
