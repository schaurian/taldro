package com.taldro.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.text.numberLabel
import com.taldro.app.ui.theme.numberMono

/**
 * The item's number beside its name: `№ 000-042`, in the monospace, tabular-figure token so a column of them
 * lines up digit under digit (`docs/design-tokens.md`, Type — never a font literal here).
 *
 * OUTLINED in the `tertiary` ink, where [TagBadge] is a filled `--muted` chip (monochrome.md section 5): the
 * things that label an item, told apart by fill and edge, never by hue. The two sit within a couple of
 * centimetres of each other on the Item screen and mean different things, and a number that reads as one more tag is exactly the
 * confusion the API's own wording ("the number is not among them") works to avoid. The web half makes the same
 * split for the same reason (`ui/web/src/components/ItemNumber.tsx`).
 *
 * Nothing at all when the item has no number. An empty badge, or one reading `№ —`, would make "not numbered"
 * look like a number — and `numbering: off` inventories number nothing, so that is a state, not a gap.
 */
@Composable
fun ItemNumberBadge(
    number: String?,
    modifier: Modifier = Modifier,
) {
    if (number.isNullOrBlank()) return
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.tertiary,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary),
        shape = MaterialTheme.shapes.small,
        modifier = modifier.semantics { contentDescription = "Number $number" },
    ) {
        Text(
            text = numberLabel(number),
            style = MaterialTheme.typography.numberMono,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = PAD_H_DP.dp, vertical = PAD_V_DP.dp),
        )
    }
}

/**
 * The number on a list row or a grid tile: dimmed metadata rather than a badge, because a list of numbered
 * things with a bordered chip on every row reads as a wall of chips and the NAME is what is being scanned for.
 * Same rule as the web tile's `ItemNumberLine`.
 */
@Composable
fun ItemNumberLine(
    number: String?,
    modifier: Modifier = Modifier,
    /**
     * How the line gives up when it cannot fit. The default drops the TAIL, which is right in a list where the
     * number is one of several facts and the reader is scanning names. Where the number is the thing being
     * matched against a printed label — the resolve sheet — pass [TextOverflow.MiddleEllipsis]: the last
     * characters are what separate `000-042` from `000-142`, and a tail-ellipsis throws exactly those away.
     */
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    if (number.isNullOrBlank()) return
    Text(
        text = numberLabel(number),
        style = MaterialTheme.typography.numberMono,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = overflow,
        // The full number, never the shortened one: an ellipsis is a drawing decision and a screen reader
        // must still be told which number this is.
        modifier = modifier.semantics { contentDescription = "Number $number" },
    )
}

/**
 * The width of the **Number** box in both create panels — Home's and Browse's. Wide enough for `000-000` in the
 * monospace token with room to spare, narrow enough to leave the name the rest of a 360 dp screen; a longer
 * custom number scrolls inside the field.
 *
 * ONE constant and not one per screen: the two panels are measured together by `ThumbBarHeightTest`, which
 * composes this width against the real helper line to prove **Add** stays reachable at 200 % text. A screen
 * that drifted to its own width would be unmeasured.
 */
const val CREATE_NUMBER_DP: Int = 132

/**
 * The optional **Number** box the two create panels carry — Home's and Browse's **New item here** — with the
 * per-inventory helper line under it (API section 9). [hint] is `numberHint`'s answer: what an EMPTY box will
 * do here, and null once something has been typed, because neither line is true of a box with a number in it.
 *
 * ONE composable rather than a copy on each screen. Two copies is exactly how `browse.createNumber` came to be
 * in the tag catalogue with nothing on the Browse screen composing it, so a person adding a numbered thing
 * INSIDE a box — which is where most things are added — had no way to give it the number on the label. It also
 * means the panel's height budget is measured once, against the control both panels actually compose.
 *
 * It owns [Tags.BROWSE_CREATE_NUMBER]: one node per tag holds because Home and Browse are different routes and
 * are never composed together, exactly as they already share `browse.createName`.
 */
@Composable
fun CreateNumberField(
    value: String,
    hint: String?,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        label = { Text("Number") },
        textStyle = MaterialTheme.typography.numberMono,
        supportingText = hint?.let { line -> { Text(line) } },
        modifier =
            modifier
                .width(CREATE_NUMBER_DP.dp)
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .testTag(Tags.BROWSE_CREATE_NUMBER),
    )
}

private const val PAD_H_DP = 6
private const val PAD_V_DP = 2
