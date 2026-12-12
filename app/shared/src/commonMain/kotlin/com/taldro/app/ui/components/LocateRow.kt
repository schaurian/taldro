package com.taldro.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.images.thumbRef
import com.taldro.app.index.IndexState
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.body

/**
 * What the locate line under a name can honestly say (redesign spec 3.1 and 4.3). The states are drawn
 * explicitly and never collapsed into a blank Text: a design that makes ancestry the headline has to be honest
 * about the times the headline is not available.
 */
sealed interface LocateLine {
    /** The index is still paging. A `surfaceVariant` skeleton, so the row does not jump when the chain lands. */
    data object Building : LocateLine

    /** The index holds this item and it has no parent. */
    data object TopLevel : LocateLine

    /** Ancestors, root first, joined; the row ellipsises this from the LEFT so the nearest box survives. */
    data class Chain(
        val text: String,
    ) : LocateLine

    /** The index cannot answer for this item — a miss, or `force_no_index`. Say nothing rather than guess. */
    data object Unknown : LocateLine
}

/** The separator between ancestors, the same glyph the breadcrumb and the web use. */
const val PATH_SEPARATOR: String = " › "

/**
 * The locate line of an item whose ancestry the SERVER sent -- a search hit's `path`, root first. It is never
 * [LocateLine.Building] and never [LocateLine.Unknown]: there is nothing to wait for and nothing to guess, so
 * the "by meaning" section is readable the moment it is drawn, while the tag index is still paging.
 */
fun locateLineOfPath(path: List<PathEntry>): LocateLine =
    if (path.isEmpty()) {
        LocateLine.TopLevel
    } else {
        LocateLine.Chain(path.joinToString(PATH_SEPARATOR) { it.name })
    }

/**
 * The one decision of which of [LocateLine]'s four states a row is in, kept out of composition so it can be
 * tested directly.
 *
 * [indexed] is whether `TagIndex.byId` knows the item at all, which is what separates "at the top level"
 * (an empty [path] for an item the index HAS) from "no answer" (an empty [path] for one it has not). Under
 * `force_no_index` the index answers nothing for anybody, so every row is [LocateLine.Unknown] rather than a
 * screen full of skeletons that will never fill in.
 */

fun locateLineOf(
    state: IndexState,
    indexed: Boolean,
    path: List<PathEntry>,
): LocateLine =
    when {
        state is IndexState.Disabled -> LocateLine.Unknown
        state is IndexState.Empty || state is IndexState.Loading -> LocateLine.Building
        !indexed -> LocateLine.Unknown
        path.isEmpty() -> LocateLine.TopLevel
        else -> LocateLine.Chain(path.joinToString(PATH_SEPARATOR) { it.name })
    }

/**
 * One item in a MIXED-location list (redesign spec 1(c), 3.1): Home, search results, scan results. 88 dp, a
 * reserved 72 dp square photo, the name, the locate line, and a meta line. It is the component `ItemRow` is
 * not: a row whose location is the point, because a list whose rows could have come from anywhere has to say
 * where each one is. Single-location lists get [ItemCard] instead.
 *
 * The photo box is painted on `surfaceVariant` WHETHER OR NOT there is an image, so nothing jumps when the
 * bytes land and a photoless item is a deliberate empty box rather than a hole.
 *
 * The enter target is composed only when the item has children. It is a plain chevron (design review r2): the
 * word "Open" beside it cut names short on a phone ("Christmas decorat…") and the web's rows carry no such word.
 * Its word is for the screen reader, "Open <name>", where a visible "Open" said nothing about what it opened.
 */
@Composable
@Suppress("LongParameterList")
fun LocateRow(
    item: ItemDto,
    locate: LocateLine,
    rowTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TaldroTextButton(
                onClick = onOpen,
                modifier = Modifier.weight(1f).heightIn(min = ROW_DP.dp).testTag(rowTag),
            ) {
                ReservedPhoto(item)
                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // `onSurface` explicitly: the body is a TextButton, whose content colour is `primary`, and a
                    // screen of teal names reads as a screen of links rather than a list of things you own.
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LocateText(locate)
                    // The number rides the meta line rather than taking a fourth one: the row's height is
                    // fixed at ROW_DP by the 72 dp photo, and a line more would either break that budget or
                    // push the tags off. Dimmed and monospace, never the Item screen's bordered badge — a
                    // list of numbered things with a chip on every row reads as a wall of chips.
                    // Both halves are BOUNDED, and that is the whole point of the weights here. A `Row`
                    // measures its unweighted children against the full width first, so a 64-character custom
                    // number — "the label someone already printed", which the feature exists for — took the
                    // entire line and left `weight(1f)` nothing: "7 inside · 3× · #wrench" vanished from every
                    // row of a numbered inventory. The same hazard `ItemScreen`'s name row documents. The
                    // number gets at most [NUMBER_MAX_DP] and ellipsises inside it; the meta line takes what
                    // is left, which at 360 dp is still enough for a count and a tag.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ItemNumberLine(
                            number = item.number,
                            modifier = Modifier.widthIn(max = NUMBER_MAX_DP.dp),
                        )
                        Text(
                            text = metaLine(item),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (onEnter != null) {
                TaldroTextButton(
                    onClick = onEnter,
                    modifier =
                        Modifier
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .widthIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(enterTag),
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

/** The reserved square of the shared rules: `surfaceVariant` at `md` radius, painted image or no image. */
@Composable
fun ReservedPhoto(
    item: ItemDto,
    modifier: Modifier = Modifier,
    size: Int = PHOTO_DP,
) {
    Box(
        modifier =
            modifier
                .size(size.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val ref = item.thumbRef()
        if (ref != null) {
            AsyncImage(
                model = ref,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size.dp),
            )
        } else {
            PhotoPlaceholder(container = item.isContainer())
        }
    }
}

/**
 * The locate line itself. `TextOverflow.StartEllipsis` is the whole point of this component: the chain is
 * truncated from the LEFT, so "… › Shelf B › Bin 4" keeps the box you would actually walk to. `softWrap =
 * false` with `maxLines = 1` is what makes the overflow reachable at all.
 */
@Composable
private fun LocateText(locate: LocateLine) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    when (locate) {
        // A miss composes nothing at all: the row stays legible and says nothing it cannot back up (4.3).
        LocateLine.Unknown -> Unit
        LocateLine.Building ->
            Box(
                modifier =
                    Modifier
                        .padding(vertical = 4.dp)
                        .height(SKELETON_DP.dp)
                        .width(SKELETON_WIDTH_DP.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .semantics { contentDescription = "Finding where this is" },
            )
        LocateLine.TopLevel -> LocateGlyphLine(text = "Top level", color = dim, ellipsiseFromStart = false)
        is LocateLine.Chain -> ChainLine(chain = locate.text, color = dim)
    }
}

/**
 * A chain that does not fit loses its MIDDLE, a whole name at a time: "Basement › … › Christmas decorations",
 * not "…ent › Shelf 1 › Christmas decorations" (review r1, P2 #13: the old start ellipsis cut the root in half
 * and kept the shelf nobody needed). The root says which part of the house; the nearest box says where to put
 * your hand; what is between them is what goes first. The text is measured, not guessed from a character count.
 */
@Composable
private fun ChainLine(
    chain: String,
    color: Color,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    BoxWithConstraints {
        // The glyph and its gap come off the width the words get.
        val room = constraints.maxWidth - with(LocalDensity.current) { (14 + 4).dp.roundToPx() }
        val shown =
            remember(chain, room, style) {
                elideMiddle(chain.split(PATH_SEPARATOR)) { candidate ->
                    measurer.measure(candidate, style, maxLines = 1, softWrap = false).size.width <= room
                }
            }
        LocateGlyphLine(text = shown, color = color, ellipsiseFromStart = true)
    }
}

/**
 * The longest form of [segments] that [fits]: whole; then the root, "…" and as many of the NEAREST names as fit;
 * then "…" and the nearest name alone. What still does not fit is left to the start ellipsis, which then cuts
 * into the one name that is left -- the nearest box, which is what the line is for.
 */
fun elideMiddle(
    segments: List<String>,
    fits: (String) -> Boolean,
): String {
    val whole = segments.joinToString(PATH_SEPARATOR)
    if (segments.size <= 1 || fits(whole)) return whole
    for (from in 2 until segments.size) {
        val candidate = (listOf(segments.first(), ELLIPSIS) + segments.drop(from)).joinToString(PATH_SEPARATOR)
        if (fits(candidate)) return candidate
    }
    if (segments.size == 2) return whole
    return listOf(ELLIPSIS, segments.last()).joinToString(PATH_SEPARATOR)
}

private const val ELLIPSIS = "…"

@Composable
private fun LocateGlyphLine(
    text: String,
    color: Color,
    ellipsiseFromStart: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            TaldroIcons.Place,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = if (ellipsiseFromStart) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
        )
    }
}

/**
 * "7 inside · 3× · #wrench +2" — the numbers a bare integer used to stand for, each with the word that says
 * what it counts. Empty when the item has none of the three, and the row then composes a blank line rather
 * than resizing, because the meta slot is part of the 88 dp budget.
 */
fun metaLine(item: ItemDto): String =
    buildList {
        if (item.childCount > 0) add("${item.childCount} inside")
        if (item.quantity != 1) add("${item.quantity}×")
        if (item.tags.isNotEmpty()) {
            val shown = item.tags.take(DEFAULT_MAX).joinToString(" ") { "#$it" }
            val rest = item.tags.size - DEFAULT_MAX
            add(if (rest > 0) "$shown +$rest" else shown)
        }
    }.joinToString(" · ")

/** The 88 dp of redesign 3.1: a 72 dp photo with 8 dp of air above and below it. */
const val ROW_DP: Int = 88

/**
 * The most of a row's meta line the number may take. `000-000` in the monospace token is about 68 dp with the
 * numeral sign; 120 leaves room for a slightly longer custom one while still bounding the 64-character case.
 *
 * Public because it is the only OBSERVABLE half of that bound: `LocateRowTest` reads the number node's width
 * back and compares it against this, which is the one thing a 64-character number changes.
 */
const val NUMBER_MAX_DP: Int = 120

private const val PHOTO_DP = 72
private const val SKELETON_DP = 12
private const val SKELETON_WIDTH_DP = 120

/** What a row's chevron says to a screen reader: which level it opens, not just "Open". */
fun enterLabel(name: String): String = "Open $name"
