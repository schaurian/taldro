package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.vm.PurchaseCopy

/**
 * Settings › **Default warranty** (#377, owners): the term a receipt's item gets when the receipt states none,
 * one of the web's `WARRANTY_TERMS`, and **Save default warranty**.
 *
 * A dropdown, as on the web (review r2): one field naming the current term, which opens the list of terms in
 * place. It replaced fifteen chips whose selected state was hard to see in dark. The list is composed in THIS
 * composition and not in a `DropdownMenu`, for the reason Home's sort menu gives: a `Popup` is a second Compose
 * root that Maestro's `id:` selectors never reach. Save is the outlined secondary every other Save on Settings
 * is (review r2: it was the one filled one).
 */
@Composable
fun WarrantyBlock(
    months: Int,
    canSave: Boolean,
    onPick: (Int) -> Unit,
    onSave: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag(Tags.SETTINGS_WARRANTY), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            PurchaseCopy.DEFAULT_WARRANTY,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = { open = !open },
            shape = MaterialTheme.shapes.medium,
            border = accountOutlineBorder(),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .semantics {
                        contentDescription = PurchaseCopy.DEFAULT_WARRANTY
                        stateDescription = PurchaseCopy.term(months)
                    }.testTag(Tags.SETTINGS_WARRANTY_FIELD),
        ) {
            Text(
                PurchaseCopy.term(months),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            // Pointing down while closed and up while open: the one sign that the field opens choices.
            Icon(
                TaldroIcons.Chevron,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(CHEVRON_SIZE_DP.dp).rotate(if (open) -QUARTER_TURN_DEG else QUARTER_TURN_DEG),
            )
        }
        if (open) {
            WarrantyTerms(months) { term ->
                open = false
                onPick(term)
            }
        }
        Text(
            PurchaseCopy.DEFAULT_HINT,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onSave,
            enabled = canSave,
            shape = MaterialTheme.shapes.medium,
            border = accountOutlineBorder(enabled = canSave),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_WARRANTY_SAVE),
        ) { Text(PurchaseCopy.SAVE_DEFAULT) }
    }
}

/** The open list: one row per term, the current one checked, read as one choice out of many. */
@Composable
private fun WarrantyTerms(
    months: Int,
    onPick: (Int) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.selectableGroup().padding(vertical = 4.dp)) {
            (PurchaseCopy.TERMS + months).distinct().sorted().forEach { term ->
                val chosen = term == months
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .selectable(selected = chosen, role = Role.RadioButton) { onPick(term) }
                            .padding(horizontal = 16.dp)
                            .testTag(Tags.settingsWarrantyOption(term)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(CHECK_SIZE_DP.dp)) {
                        if (chosen) {
                            Icon(
                                TaldroIcons.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Text(PurchaseCopy.term(term), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private const val CHECK_SIZE_DP = 20
private const val CHEVRON_SIZE_DP = 16
private const val QUARTER_TURN_DEG = 90f
