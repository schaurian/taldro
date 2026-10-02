package com.taldro.app.print

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ToggleRow

/** **Print label** in a create form; nothing at all without a printer. */
@Composable
fun PrintLabelSwitch(
    state: AutoPrintState,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.showSwitch) return
    ToggleRow(
        label = PrintCopy.SWITCH,
        checked = state.on,
        onCheckedChange = onToggle,
        tag = Tags.PRINT_SWITCH,
        modifier = modifier,
    )
}
