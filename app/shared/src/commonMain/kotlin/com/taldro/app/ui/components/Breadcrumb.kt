package com.taldro.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.theme.body

/**
 * The ancestor chain of the open level or item (spec 4.5, 4.7), root first. [root] is the optional leading
 * crumb — Browse passes the inventory name and `Tags.BROWSE_CRUMB_ROOT`, `Item` passes null — and [tagFor]
 * builds each crumb's testTag from its item id. Every crumb is tappable, including the last one: the caller
 * decides that the crumb of the level it is already showing is a no-op.
 */
@Composable
@Suppress("LongParameterList")
fun Breadcrumb(
    root: String?,
    rootTag: String?,
    crumbs: List<PathEntry>,
    tagFor: (String) -> String,
    onRoot: () -> Unit,
    onCrumb: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (root == null && crumbs.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (root != null) {
            TextButton(
                onClick = onRoot,
                modifier = Modifier.heightIn(min = 48.dp).testTag(rootTag.orEmpty()),
            ) {
                Text(text = root, style = MaterialTheme.typography.body, maxLines = 1)
            }
        }
        crumbs.forEach { entry ->
            Text(text = "›", style = MaterialTheme.typography.body)
            TextButton(
                onClick = { onCrumb(entry.id) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(tagFor(entry.id)),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
