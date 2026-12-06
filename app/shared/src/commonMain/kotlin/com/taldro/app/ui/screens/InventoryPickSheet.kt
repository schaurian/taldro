package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.ReceiptCopy

/**
 * **Which inventory?** before a shared receipt is read (#377): the writable inventories, the last-used one
 * preselected; select, then confirm, as every picker in this app does. In the screen's own composition, not a
 * dialog, because Maestro selects by id in one Compose root.
 */
@Composable
fun InventoryPickSheet(
    choices: List<InventorySummary>,
    preselected: String,
    onPick: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var picked by remember(choices, preselected) { mutableStateOf(preselected) }
    Surface(Modifier.fillMaxSize().testTag(Tags.SHARE_PICK)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                ReceiptCopy.WHICH_INVENTORY,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(choices, key = { _, inv -> inv.id }) { index, inv ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .selectable(
                                selected = picked == inv.id,
                                onClick = { picked = inv.id },
                                role = Role.RadioButton,
                            ).testTag(Tags.sharePickRow(index)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Unchecked: the `--input` control edge; checked: the foreground (monochrome.md section 4).
                        RadioButton(
                            selected = picked == inv.id,
                            onClick = null,
                            colors =
                                RadioButtonDefaults.colors(
                                    selectedColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedColor = MaterialTheme.colorScheme.outline,
                                ),
                        )
                        Text(
                            inv.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    shape = MaterialTheme.shapes.medium,
                    onClick = onCancel,
                    modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp),
                ) { Text(PlaceCopy.PICK_CANCEL) }
                Button(
                    shape = MaterialTheme.shapes.medium,
                    onClick = { onPick(picked) },
                    modifier =
                        Modifier
                            .weight(
                                1f,
                            ).heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.SHARE_PICK_CONFIRM),
                ) { Text(PlaceCopy.PICK_CONFIRM) }
            }
        }
    }
}
