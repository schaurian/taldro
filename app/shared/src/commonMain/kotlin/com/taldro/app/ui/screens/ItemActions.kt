package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended

/** Creates a new item inside this one; the same words on the web and both apps. */
const val ADD_INSIDE: String = "Add inside"

/** Moves things that already exist into this one; the ellipsis says "this asks you something", as on the web. */
const val PUT_THINGS_IN: String = "Put things in this…"

/** The menu's destructive entry. It opens [ItemTrashConfirm], so it carries the ellipsis the web's does. */
const val TRASH_ELLIPSIS: String = "Trash…"

/** What the item screen's bottom bar is showing above its one row (design review r2, P1-4). */
enum class ItemActionsPanel { None, Menu, ConfirmTrash }

/**
 * The editor's whole footer: ONE row, **Edit** (the filled primary) and **More**, the overflow that holds every
 * other action. It replaces a sticky block of five secondaries plus Edit that took about 40 % of a phone and
 * covered the "Inside" grid (design review r2, P1-4). Both are [PRIMARY_TARGET_DP] tall, so the row is even —
 * the old block had a box's hold-to-trash shorter than the button beside it.
 *
 * Public and on plain values so `ItemActionsTest` composes the real row and measures it.
 */
@Composable
fun ItemFooterRow(
    busy: Boolean,
    menuOpen: Boolean,
    onEdit: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // `IntrinsicSize.Min` plus `fillMaxHeight` on both: one height for the row whatever a large font does to
    // either label, never a fixed height a wrapped label would be cut off in.
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onEdit,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = PRIMARY_DP)
                    .testTag(Tags.ITEM_EDIT),
        ) {
            Icon(TaldroIcons.Pencil, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
            Spacer(Modifier.width(8.dp))
            Text("Edit")
        }
        OutlinedButton(
            onClick = onMore,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            border = footerEdge(enabled = !busy),
            modifier =
                Modifier
                    .fillMaxHeight()
                    .heightIn(min = PRIMARY_DP)
                    .semantics { contentDescription = if (menuOpen) "Close more actions" else "More actions" }
                    .testTag(Tags.ITEM_MORE),
        ) {
            Icon(TaldroIcons.More, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
            Spacer(Modifier.width(4.dp))
            Text("More")
        }
    }
}

/**
 * Everything [ItemFooterRow]'s **More** opens, in the order the web's item actions run: **Move…**, **Add
 * inside**, **Put things in this…**, **Print label**, **Take out of box** (only while the item is in one, as on
 * the web), then the destructive **Trash…**, red and with its icon, after a rule.
 *
 * Composed in the screen's own composition, not a `DropdownMenu`: a `DropdownMenu` is a `Popup`, a second
 * Compose root that `testTagsAsResourceId` does not reach, and every row here is a Maestro flow's step (see
 * `HomeScreen.kt` SortMenu for the same trade).
 */
@Composable
@Suppress("LongParameterList")
fun ItemOverflowMenu(
    canTakeOut: Boolean,
    onMove: () -> Unit,
    onAddInside: () -> Unit,
    onStowInto: () -> Unit,
    onPrintLabel: () -> Unit,
    onTakeOut: () -> Unit,
    onTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingPanel(modifier.testTag(Tags.ITEM_MENU)) {
        Column(Modifier.padding(vertical = 4.dp)) {
            MenuRow("Move…", Tags.ITEM_MOVE, onMove)
            MenuRow(ADD_INSIDE, Tags.ITEM_ADD_INSIDE, onAddInside)
            MenuRow(PUT_THINGS_IN, Tags.ITEM_STOW_INTO, onStowInto)
            MenuRow("Print label", Tags.ITEM_PRINT_LABEL, onPrintLabel)
            if (canTakeOut) MenuRow("Take out of box", Tags.ITEM_TAKE_OUT, onTakeOut)
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.extended.border)
            MenuRow(
                TRASH_ELLIPSIS,
                Tags.ITEM_TRASH,
                onTrash,
                icon = TaldroIcons.Trash,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * The question **Trash…** asks, with the web's words (`DetailPage.tsx` trashBody): what goes with the item and
 * that it can be restored. **Cancel** and **Move to trash** are one height, side by side; the confirm is red.
 * It replaces the old box-only hold-to-confirm, so a box and a single thing ask the same way.
 */
@Composable
fun ItemTrashConfirm(
    name: String,
    childCount: Long,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingPanel(modifier.testTag(Tags.ITEM_TRASH_PANEL)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Move $name to the trash?",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(trashBody(childCount), style = MaterialTheme.typography.body)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = MaterialTheme.shapes.medium,
                    border = footerEdge(),
                    contentPadding = ANSWER_PADDING,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = SECONDARY_DP)
                            .testTag(Tags.ITEM_TRASH_CANCEL),
                ) { Text("Cancel") }
                Button(
                    onClick = onConfirm,
                    enabled = !busy,
                    shape = MaterialTheme.shapes.medium,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    contentPadding = ANSWER_PADDING,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = SECONDARY_DP)
                            .testTag(Tags.ITEM_TRASH_CONFIRM),
                ) { Text("Move to trash", textAlign = TextAlign.Center) }
            }
        }
    }
}

/** The web's `trashBody`, word for word. */
fun trashBody(childCount: Long): String =
    when (childCount) {
        0L -> "You can restore it from the trash."
        1L -> "1 item filed inside goes with it. You can restore both from the trash."
        else -> "$childCount items filed inside go with it. You can restore them from the trash."
    }

/**
 * The layer a menu or the trash question floats on, over the item's list and right above the footer: a scrim
 * that closes it on a tap, and the panel in the bottom-end corner. Drawn by the screen in a `Box` that covers
 * the list only, so the footer stays where the thumb already is.
 */
@Composable
fun BoxScope.ItemActionsLayer(
    panel: ItemActionsPanel,
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    if (panel == ItemActionsPanel.None) return
    Box(
        Modifier
            .matchParentSize()
            .background(Color.Black.copy(alpha = SCRIM_ALPHA))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Close",
                onClick = onDismiss,
            ).testTag(Tags.ITEM_ACTIONS_SCRIM),
    )
    Box(Modifier.align(Alignment.BottomEnd).padding(horizontal = 16.dp, vertical = 8.dp)) { content() }
}

@Composable
private fun FloatingPanel(
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        border = homeScanFloatingEdge(),
        shadowElevation = homeScanFloatingShadow(),
        modifier = modifier.widthIn(min = MENU_MIN_DP.dp, max = MENU_MAX_DP.dp),
        content = content,
    )
}

@Composable
private fun MenuRow(
    label: String,
    tag: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECONDARY_DP)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(ICON_DP.dp))
        Text(label, color = color, style = MaterialTheme.typography.body)
    }
}

/** A secondary (outline) button's edge, docs/design/theme.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun footerEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = EDGE_DISABLED_ALPHA))
}

private val PRIMARY_DP = PRIMARY_TARGET_DP.dp
private val SECONDARY_DP = SECONDARY_TARGET_DP.dp
private const val ICON_DP = 20
private const val EDGE_DP = 1.5f
private const val EDGE_DISABLED_ALPHA = 0.12f
private const val SCRIM_ALPHA = 0.32f

/** Half a narrow row leaves little room for Material's 24 dp sides; a long label wraps rather than clips. */
private val ANSWER_PADDING = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
private const val MENU_MIN_DP = 220
private const val MENU_MAX_DP = 360
