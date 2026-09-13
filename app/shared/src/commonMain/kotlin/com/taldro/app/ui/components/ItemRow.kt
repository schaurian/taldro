package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName

private val THUMB_DP = 44.dp
private val ENTER_DP = 48.dp

/**
 * One item in a list (spec 4.7): 44 dp thumbnail, name, `child_count` chip, a tag glyph when `tags` is not
 * empty, and — when [onEnter] is given — the trailing **Enter** chevron. The body and the chevron are separate
 * targets with separate testTags; a disabled row ([enabled] false) is inert and dimmed, a [selected] row is
 * filled with the secondary container. Images come from Coil's singleton loader, which `TaldroApplication`
 * installs from `AppGraph.images` (task 6), exactly as `TapeRowView` draws its thumbnails.
 */
@Composable
@Suppress("LongParameterList")
fun ItemRow(
    item: ItemDto,
    rowTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val background =
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Surface(color = background, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onOpen,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag(rowTag),
            ) {
                RowBody(item = item, subtitle = subtitle, dimmed = !enabled)
            }
            trailing?.invoke(this)
            if (onEnter != null) {
                TextButton(
                    onClick = onEnter,
                    enabled = enabled,
                    modifier = Modifier.size(ENTER_DP).testTag(enterTag),
                ) {
                    Text(text = "›", style = MaterialTheme.typography.itemName)
                }
            }
        }
    }
}

@Composable
private fun RowBody(
    item: ItemDto,
    subtitle: String?,
    dimmed: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        AsyncImage(
            model = item.thumbRef(),
            contentDescription = null,
            modifier = Modifier.size(THUMB_DP),
        )
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.itemName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (dimmed) LocalContentColor.current.copy(alpha = DIM) else Color.Unspecified,
            )
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.body, maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item.childCount > 0) {
                Box(modifier = Modifier.width(28.dp)) {
                    Text(text = item.childCount.toString(), style = MaterialTheme.typography.body)
                }
            }
            if (item.tags.isNotEmpty()) {
                Text(text = "#", style = MaterialTheme.typography.body)
            }
        }
    }
}

private const val DIM = 0.38f
