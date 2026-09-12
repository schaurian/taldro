package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.itemName

/** API section 10: a quantity never leaves 0…1 000 000, so neither does the stepper. */
const val MIN_QUANTITY = 0

const val MAX_QUANTITY = 1_000_000

/**
 * The ± stepper of spec 4.4. The caller passes the three testTags (the sheet's are `resolve.qty*`), so the control
 * names no screen of its own and each of its nodes carries exactly one tag.
 */
@Composable
fun QuantityStepper(
    value: Int,
    onDelta: (Int) -> Unit,
    minusTag: String,
    plusTag: String,
    valueTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
            onClick = { onDelta(-1) },
            enabled = enabled && value > MIN_QUANTITY,
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "One fewer" }
                    .testTag(minusTag),
        ) {
            Text("−")
        }
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.itemName,
            modifier = Modifier.padding(horizontal = 16.dp).testTag(valueTag),
        )
        FilledTonalButton(
            onClick = { onDelta(1) },
            enabled = enabled && value < MAX_QUANTITY,
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "One more" }
                    .testTag(plusTag),
        ) {
            Text("+")
        }
    }
}
