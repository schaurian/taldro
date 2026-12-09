package com.taldro.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.theme.extended

/**
 * The app's one item rendering for a SINGLE-LOCATION list (redesign spec 3.3, 3.9): the cell of the 2-up grid
 * inside a Place and of `Item`'s "Inside" grid. The sibling of [ItemRow], which is the mixed-location idiom and
 * carries a locate line; a card carries none, because the header of the screen it sits on already said where
 * you are, and that split is the design's one structural rule (§1c).
 *
 * Exactly two targets, both tagged:
 *  - the card body ([rowTag]) opens the item;
 *  - **"7 inside"** ([enterTag]) is its own 34 dp target that descends one level.
 *
 * A leaf composes no count control at all, which is what makes a box and a thing tell apart at a glance even
 * when neither has a photograph — the count is the word, not a glyph and not a bare integer (§1, "every
 * affordance carries a word"). Pass [onEnter] null for a leaf.
 *
 * The photo box is reserved WHETHER OR NOT there is an image: a square painted on `surfaceVariant` at the `md`
 * radius, so nothing below it jumps when the bytes land and a photoless item reads as a deliberate empty box
 * rather than a hole.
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
    images: ImageLoader? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    val ground =
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    // Spec section 7: a card is `--card` on a 1 dp `--border` edge at the 16 radius, no shadow. Selection is not
    // told by the fill alone: the edge turns to a 2 dp ink line, which survives greyscale and both schemes.
    val edge =
        if (selected) {
            BorderStroke(SELECTED_EDGE_DP.dp, MaterialTheme.colorScheme.onSurface)
        } else {
            BorderStroke(1.dp, MaterialTheme.extended.border)
        }
    Surface(color = ground, shape = MaterialTheme.shapes.large, border = edge, modifier = modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    // The body is the outer target and the count control below is nested inside it. A nested
                    // `clickable` consumes the press before the parent sees it, so the two never both fire —
                    // `ItemCardTest.theCountControlDescendsAndDoesNotOpenTheItem` is what pins that.
                    .clickable(enabled = enabled, onClick = onOpen)
                    .testTag(rowTag)
                    .padding(PAD_DP.dp),
            verticalArrangement = Arrangement.spacedBy(GAP_DP.dp),
        ) {
            PhotoBox(item = item, images = images)
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = NAME_LINES,
                overflow = TextOverflow.Ellipsis,
                color = if (enabled) LocalContentColor.current else MaterialTheme.extended.disabledForeground,
            )
            // Dimmed, directly under the name and above the count control: on a tile the NAME is what is
            // being scanned for, and the number is the thing you check once you have found it.
            ItemNumberLine(item.number)
            MetaRow(item = item, enterTag = enterTag, onEnter = onEnter, enabled = enabled)
            TagBadges(tags = item.tags, max = DEFAULT_MAX)
        }
    }
}

/**
 * The square that is always there. `ContentScale.Crop` because a grid cell is a fixed shape and a letterboxed
 * thumbnail in it is the "flat and empty" complaint in miniature; `Item`'s own 4:3 hero box fits instead.
 */
@Composable
private fun PhotoBox(
    item: ItemDto,
    images: ImageLoader?,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val thumb = item.thumbRef()
        if (thumb != null) {
            AsyncImage(
                model = thumb,
                imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PhotoPlaceholder(container = item.isContainer())
        }
    }
}

/**
 * `3× · 7 inside`. The quantity is composed only when it is not one, because "1×" on every card is noise; the
 * count is composed only for a box, and it is a 34 dp target of its own rather than a label, so descending
 * costs one tap from the grid (redesign spec 3.3).
 */
@Composable
private fun MetaRow(
    item: ItemDto,
    enterTag: String,
    onEnter: (() -> Unit)?,
    enabled: Boolean,
) {
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    // A leaf at quantity one has neither half of this row, and reserving 34 dp for it put a band of dead space
    // under the name of most cards in a grid — and left the tag badges of two cards in the same row sitting at
    // different heights, because only one of them had paid for it.
    if (item.quantity == 1 && onEnter == null) return
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = COMPACT_TARGET_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp),
    ) {
        if (item.quantity != 1) {
            Text(
                text = "${item.quantity}×",
                style = MaterialTheme.typography.bodyMedium,
                color = dimmed,
                maxLines = 1,
            )
        }
        if (onEnter != null) {
            // A clickable LABEL, not a `TextButton`. A card's three content rows — the name, this line and the
            // tag badges — share ONE left edge, and the button put this one alone about 18 dp in: 8 dp of
            // content padding, then Material's 58 dp minimum button width centring a 38 dp label inside it for
            // the other ~10. Dropping the padding left the ~10 — measured on the AVD at 9.9 dp, which is what
            // sent this back for a second pass. The control is the words themselves now, at the 34 dp compact
            // target, so its left edge IS the card's.
            //
            // The nested `clickable` is what the card body depends on and it is kept: a nested clickable
            // consumes the press, so one tap never both descends and opens
            // (`ItemCardTest.theCountControlDescendsAndDoesNotOpenTheItem`).
            Text(
                text = "${item.childCount} inside",
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.extended.disabledForeground,
                // A link-like control in the ink is told from text by its underline (spec section 4, 1.4.1).
                textDecoration = if (enabled) TextDecoration.Underline else null,
                maxLines = 1,
                modifier =
                    Modifier
                        .clip(MaterialTheme.shapes.medium)
                        // `role`, because `clickable` supplies onClick semantics and nothing else: without it
                        // TalkBack announces "N inside" as clickable TEXT, and the one in-content target on
                        // the card is the only control in the app a screen reader could not name as a button.
                        .clickable(enabled = enabled, role = Role.Button, onClick = onEnter)
                        // Outside the clickable, so the 34 dp target is the target rather than the text's own
                        // 18 dp; the text is then centred in the band that opened up.
                        .heightIn(min = COMPACT_TARGET_DP.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .testTag(enterTag),
            )
        }
    }
}

/**
 * The token file's compact control (34 dp); the card's one in-content target is one of those.
 *
 * Public, and named for the token rather than for this file: step 4's `Home` imports it for its own compact
 * controls (`scan.lookup`, the scope and sort chips), so the two screens cannot drift apart on the number.
 */
const val COMPACT_TARGET_DP: Int = 34

private const val PAD_DP = 10
private const val GAP_DP = 6
private const val NAME_LINES = 2
private const val SELECTED_EDGE_DP = 2
