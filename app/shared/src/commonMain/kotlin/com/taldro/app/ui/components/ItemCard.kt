package com.taldro.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.itemName

/**
 * The 2-up grid cell (redesign spec 3.3, 3.9): the app's ONE photo-first item rendering, used by a Place, by
 * Item's "Inside" grid and by Home in cards mode. There is deliberately NO locate line on it — a card belongs
 * to a SINGLE-location list, where the header already said where you are, and repeating the place on every
 * cell is the noise §1(c) exists to remove. A mixed-location list gets [LocateRow] instead.
 *
 * Exactly two targets, both tagged: the card body ([rowTag]) opens the item, and "7 inside" ([enterTag]) is
 * its own 34 dp control that descends. A leaf composes no count control at all, so a box and a thing are
 * distinguishable at a glance even with no photograph.
 */
@Composable
@Suppress("LongParameterList")
fun ItemCard(
    item: ItemDto,
    rowTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(
                onClick = onOpen,
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(CARD_PAD_DP.dp),
                modifier = Modifier.fillMaxWidth().testTag(rowTag),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // The reserved square: painted whether or not there is an image, so nothing jumps when
                    // bytes land and a photoless item is a deliberate empty box rather than a hole.
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        val ref = item.thumbRef()
                        if (ref != null) {
                            AsyncImage(
                                model = ref,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                            )
                        }
                    }
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.itemName,
                        // The card body is a TextButton, whose content colour is `primary`: a name is not a link.
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val meta = cardMetaLine(item)
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TagBadges(tags = item.tags, modifier = Modifier.fillMaxWidth())
                }
            }
            if (onEnter != null) {
                TextButton(
                    onClick = onEnter,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .padding(horizontal = CARD_PAD_DP.dp, vertical = 0.dp)
                            .heightIn(min = COMPACT_TARGET_DP.dp)
                            .testTag(enterTag),
                ) {
                    Icon(TaldroIcons.Box, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text = "  ${item.childCount} inside",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Box(modifier = Modifier.size(CARD_PAD_DP.dp))
        }
    }
}

/** "3×" only — the count is its own control on a card, so it is not repeated in the text (3.3). */
fun cardMetaLine(item: ItemDto): String = if (item.quantity != 1) "${item.quantity}×" else ""

/** docs/design-tokens.md, Control sizes: a compact button inside a list row is 34 px. */
const val COMPACT_TARGET_DP: Int = 34

private const val CARD_PAD_DP = 10
