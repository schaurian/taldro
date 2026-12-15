package com.taldro.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.theme.body

/**
 * The ancestor chain of the open level or item (spec 4.5, 4.7), root first. [root] is the optional leading
 * crumb — Browse and `Item` both pass the inventory name, as the web's trail starts "Home /" — and [tagFor]
 * builds each crumb's testTag from its item id. Every crumb is tappable, including the last one: the caller
 * decides that the crumb of the level it is already showing is a no-op.
 *
 * It opens scrolled to the END, not to the root. The trail is written root-first because that is how a path
 * reads, but the crumb that matters is the CURRENT one, and on any level deep enough to overflow the row a
 * trail anchored at the root showed the inventory name and half of an ancestor while the level the screen is
 * actually on was cut mid-word off the right edge. The ancestors are one drag back; the current level is not
 * something you should have to drag for. `ScrollState` clamps its initial value to the max on the first
 * measure, so `Int.MAX_VALUE` is "the end" — the same idiom `ThumbBar` uses. The effect re-anchors on a NEW
 * trail (a deeper level, or a rotation that changes the width); it is keyed on `maxValue` as well as on the
 * crumbs so it runs once the row has been measured and not against a stale extent, and neither key changes
 * when the reader drags back, so a trail they scrolled by hand stays where they put it.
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
    val scroll = rememberScrollState(initial = Int.MAX_VALUE)
    LaunchedEffect(crumbs, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (root != null) {
            TaldroTextButton(
                onClick = onRoot,
                modifier = Modifier.heightIn(min = 48.dp).testTag(rootTag.orEmpty()),
            ) {
                Text(text = root, style = crumbStyle(), maxLines = 1)
            }
        }
        crumbs.forEachIndexed { index, entry ->
            // A separator goes BETWEEN two crumbs. A trail with no root opened with a bare "›" before the first
            // ancestor (final verification 2026-12-11) -- a pointer at nothing.
            if (index > 0 || root != null) {
                Text(
                    text = "›",
                    style = MaterialTheme.typography.body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TaldroTextButton(
                onClick = { onCrumb(entry.id) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(tagFor(entry.id)),
            ) {
                Text(
                    text = entry.name,
                    style = crumbStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A crumb looks like the link it is (design review r2, P3): the brand colour and an underline, as the web's trail
 * draws it. In plain ink it read as a caption, and nobody tapped it.
 */
@Composable
fun crumbStyle(): TextStyle =
    MaterialTheme.typography.body.copy(
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
    )
