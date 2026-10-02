package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/** Which control a [ToggleRow] draws. */
enum class ToggleKind { Switch, Checkbox }

/**
 * A switch or checkbox and its words as ONE control: the whole row toggles, and a screen reader reads
 * "Show name, switch, on" instead of an unnamed "Switch, off" followed by a stray line of text. The control
 * itself takes no click (`onCheckedChange = null`), so there is one target, at least 48 dp tall, and [tag]
 * sits on the row -- the node that carries the toggle state and the click.
 *
 * [labelFirst] puts the words before the control (Settings' rows, where the switch sits at the end); otherwise
 * the control leads, as in the create forms.
 *
 * The unchecked switch track is `surfaceContainerHigh`, not M3's `surfaceContainerHighest`: in the dark scheme
 * the unchecked thumb (`outline`) measures 2.90:1 on the latter, under WCAG 1.4.11's 3:1, and 3.32:1 on the
 * former (ColorContrastTest).
 */
@Composable
@Suppress("LongParameterList")
fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String?,
    modifier: Modifier = Modifier,
    kind: ToggleKind = ToggleKind.Switch,
    enabled: Boolean = true,
    labelFirst: Boolean = false,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Row(
        modifier =
            modifier
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = if (kind == ToggleKind.Switch) Role.Switch else Role.Checkbox,
                    onValueChange = onCheckedChange,
                ).let { if (tag != null) it.testTag(tag) else it },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (labelFirst) Text(label, Modifier.weight(1f), style = labelStyle)
        when (kind) {
            ToggleKind.Switch ->
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    colors =
                        SwitchDefaults.colors(uncheckedTrackColor = uncheckedTrackColor(MaterialTheme.colorScheme)),
                )
            ToggleKind.Checkbox -> Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        }
        if (!labelFirst) Text(label, style = labelStyle)
    }
}

/** The unchecked switch track [ToggleRow] paints; ColorContrastTest holds the unchecked thumb to 3:1 on it. */
fun uncheckedTrackColor(scheme: ColorScheme): Color = scheme.surfaceContainerHigh
