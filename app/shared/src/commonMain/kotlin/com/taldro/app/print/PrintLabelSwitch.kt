package com.taldro.app.print

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags

/** **Print label** in a create form; nothing at all without a printer. */
@Composable
fun PrintLabelSwitch(
    state: AutoPrintState,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.showSwitch) return
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = state.on, onCheckedChange = onToggle, modifier = Modifier.testTag(Tags.PRINT_SWITCH))
        Spacer(Modifier.width(8.dp))
        Text(PrintCopy.SWITCH)
    }
}
