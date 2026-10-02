package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.itemName

/**
 * The header of a pushed destination (redesign spec 2.4): a 48 dp back target at its start, then the title.
 * [onBack] null composes no target at all — Inventories hides it while an inventory must be picked, and the
 * rule is hide, never disable (app spec 3.2) — so the only node that carries [backTag] is a working one (9.3).
 *
 * [titleStyle] defaults to h3, which is what every screen that had a header before the redesign wants. The two
 * screens the redesign adds ask for more weight above the fold: the hub puts the inventory name at h1 (3.5) and
 * Trash its own word at h2 (3.6). It is a parameter rather than a second component because the back target, the
 * insets and the 8 dp gutter are the part that must not be written twice.
 */
@Composable
fun ScreenHeader(
    title: String,
    backTag: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    titleStyle: TextStyle? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = HEADER_INSET_DP.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) BackTarget(onBack = onBack, tag = backTag)
        Text(
            text = title,
            style = titleStyle ?: MaterialTheme.typography.itemName,
            // Two lines and then an ellipsis. The hub's title is an inventory NAME at h1, which the user chose
            // and which is routinely longer than a 400 dp header at 28 sp — it already wraps, so unbounded
            // lines let one name push the whole screen down; one line would cut a name in half. Two is the
            // compromise the row's own `Alignment.CenterVertically` keeps tidy.
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            // A heading, so a screen reader's heading navigation lands on every screen's title (WCAG 1.3.1, 2.4.6).
            modifier = titleModifier.weight(1f).padding(start = HEADER_INSET_DP.dp).semantics { heading() },
        )
    }
}

/** A 48 dp icon target with the word "Back" for a screen reader; the glyph tints from `LocalContentColor`. */
@Composable
fun BackTarget(
    onBack: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onBack, modifier = modifier.size(SECONDARY_TARGET_DP.dp).testTag(tag)) {
        Icon(TaldroIcons.Back, contentDescription = "Back")
    }
}

/** 8 dp, so the 24 dp glyph inside its 48 dp target sits on the 16 dp content inset the screens use. */
private const val HEADER_INSET_DP = 8
