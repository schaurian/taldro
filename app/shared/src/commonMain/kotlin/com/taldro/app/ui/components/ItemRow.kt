package com.taldro.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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

private val THUMB_DP = 56.dp
private val ENTER_DP = 48.dp

/**
 * One item as a full-width row — the MIXED-LOCATION idiom (redesign spec 3.9), and the rows half of a Place's
 * rows/cards toggle. A reserved 56 dp square thumbnail on `surfaceVariant`, the name, an optional [subtitle],
 * the meta line, and — when [onEnter] is given — a trailing **Open** target. The body and the enter target are
 * separate nodes with separate testTags; a disabled row ([enabled] false) is inert and dimmed, a [selected] row
 * is filled with the secondary container.
 *
 * Three things the redesign fixed here, all of them §3.9's "ItemRow (keep, fix)":
 *  - the 44 dp thumbnail is now a RESERVED 56 dp square, painted whether or not there is an image, so a row
 *    does not jump when the bytes land and a photoless item is a deliberate empty box rather than a hole;
 *  - the bare "›" `Text` is a chevron icon whose content description says what it opens (design review r2 took
 *    the visible word **Open** off it again: it cut names short on a phone);
 *  - the naked child-count integer in a 28 dp `Box` reads "7 inside", and the bare "#" is a real [TagBadges].
 *
 * And the one behaviour change: **[onEnter] is composed whenever the caller passes one, `child_count` zero
 * included.** `ItemRow` used to compose no chevron at all for a childless item (the old `ItemRow.kt:66`), which
 * made an EMPTY box the one thing in the app you could not open — its level was reachable only through `Item`'s
 * last `item {}`, a text button at the bottom of a long scroll (redesign spec §5). Whether a row descends is the
 * caller's decision now, not this component's.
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
            TaldroTextButton(
                onClick = onOpen,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag(rowTag),
            ) {
                RowBody(item = item, subtitle = subtitle, dimmed = !enabled)
            }
            trailing?.invoke(this)
            if (onEnter != null) {
                // A plain chevron, as on Home's rows (design review r2); its word is the screen reader's.
                TaldroTextButton(
                    onClick = onEnter,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = ENTER_DP).widthIn(min = ENTER_DP).testTag(enterTag),
                ) {
                    Icon(
                        TaldroIcons.Chevron,
                        contentDescription = enterLabel(item.name),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/**
 * The WHOLE body dims, not the name alone. A pick that cannot take this row — the item being moved, or one of
 * its own descendants — used to grey the name and leave the 56 dp photograph, the "7 inside" meta line and the
 * tag badges at full strength beside it, which read as a live row with an oddly faint title rather than as an
 * unavailable one (step 6 review, and the `step6-*-pick-mode` shots). One `alpha` on the content is the whole
 * fix: every explicitly coloured child — the thumbnail's `surfaceVariant` fill and the badges included — goes
 * with it, which per-`Text` colours could not do.
 *
 * The ink is restored to full strength under that alpha ON PURPOSE. The enclosing button already fades its own
 * content when it is disabled (to `--disabled-foreground`), so the name would otherwise be faded twice, which is
 * not "unavailable", it is illegible. Restoring it means the ONE layer does all the dimming, and the row's
 * own [dimmed] flag — not the button's `enabled` — is what decides how faint the row gets.
 */
@Composable
private fun RowBody(
    item: ItemDto,
    subtitle: String?,
    dimmed: Boolean,
) {
    // The ink, not the button's faded label colour: a disabled `TaldroTextButton` writes its label in
    // `--disabled-foreground`, so restoring `LocalContentColor` at full strength would still start lighter than
    // the ink, and the row's alpha would dim a grey rather than the name.
    val ink = if (dimmed) MaterialTheme.colorScheme.onSurface else LocalContentColor.current
    CompositionLocalProvider(LocalContentColor provides ink) {
        RowBodyContent(item = item, subtitle = subtitle, dimmed = dimmed)
    }
}

@Composable
private fun RowBodyContent(
    item: ItemDto,
    subtitle: String?,
    dimmed: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // `.then(...)` and not `alpha(1f)`: a live row is the common case and it should not pay for a graphics
        // layer per row in a list of forty.
        modifier = Modifier.fillMaxWidth().then(if (dimmed) Modifier.alpha(DIM) else Modifier),
    ) {
        Box(
            modifier =
                Modifier
                    .size(THUMB_DP)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val thumb = item.thumbRef()
            if (thumb != null) {
                AsyncImage(
                    model = thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = item.name,
                // A row's name: the system sans at 600, as the web's item list draws it (release polish).
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MetaLine(item)
        }
    }
}

/** `7 inside · 3×` plus up to two tag badges. Words and values, never a bare integer and never a bare "#". */
@Composable
private fun MetaLine(item: ItemDto) {
    val parts =
        buildList {
            if (item.childCount > 0) add("${item.childCount} inside")
            if (item.quantity != 1) add("${item.quantity}×")
        }
    if (parts.isEmpty() && item.tags.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (parts.isNotEmpty()) {
            Text(
                text = parts.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        TagBadges(tags = item.tags, max = DEFAULT_MAX)
    }
}

private const val DIM = 0.38f
