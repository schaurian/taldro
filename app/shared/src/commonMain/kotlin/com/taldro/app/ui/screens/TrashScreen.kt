package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.PhotoPlaceholder
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.isContainer
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.text.TrashCopy
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.TrashUiState
import com.taldro.app.vm.TrashViewModel

/**
 * Trash, promoted out of Browse's segmented control into its own destination (redesign spec 3.6). A back target,
 * "Trash" at h2, the count line, then a ONE-column list — not a grid, because these rows carry per-row actions —
 * of 72 dp rows tonally filled with `ExtendedColors.trashedContainer`, a role that has existed since task 3 and
 * had never been drawn.
 *
 * `purge_item` lives here and nowhere else in the app (3.10, operation 31): **Delete forever** on a row. It was
 * the one operation the move out of Browse could silently have lost.
 */
@Composable
fun TrashScreen(
    vm: TrashViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    retentionDays: Int? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    TrashScreen(
        state = state,
        retentionDays = retentionDays,
        onBack = onBack,
        onRestore = vm::restore,
        onPurge = vm::purge,
        onEmpty = vm::emptyTrash,
        modifier = modifier,
    )
}

/** The stateless half, so a Compose test can drive a full list, an empty one and a viewer without a server. */
@Composable
fun TrashScreen(
    state: TrashUiState,
    retentionDays: Int? = null,
    onBack: () -> Unit,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
    onEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.TRASH_ROOT),
    ) {
        ScreenHeader(
            title = "Trash",
            backTag = Tags.TRASH_BACK,
            onBack = onBack,
            titleStyle = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = countLine(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 4.dp).testTag(Tags.TRASH_COUNT),
        )
        // How long the server keeps it (review r1, #10), over a list only: over an empty trash it explains
        // rows that are not there.
        TrashCopy.retention(retentionDays)?.takeIf { !state.isEmpty }?.let { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = GUTTER_DP.dp).testTag(Tags.TRASH_RETENTION),
            )
        }
        if (state.isEmpty) {
            Box(Modifier.weight(1f).padding(horizontal = GUTTER_DP.dp, vertical = 8.dp)) {
                EmptyState(
                    // The one answer with no row to put it in: after **Empty the trash** the press has taken
                    // the whole list away, so the panel that replaces it says what happened rather than
                    // reading as "nothing was ever in here" (#169).
                    title = if (state.emptied) TrashCopy.EMPTIED else TrashCopy.EMPTY_TITLE,
                    body = TrashCopy.EMPTY_BODY,
                    modifier = Modifier.testTag(Tags.TRASH_EMPTY),
                )
            }
        } else {
            TrashList(state, onRestore, onPurge, Modifier.weight(1f))
        }
        TrashError(state)
        TrashBar(state, onEmpty)
    }
}

/**
 * "12 things" (3.6). It used to add "· the server lists at most 1000", which is developer wording for a cap no
 * home inventory comes near (design review r2); a listing that does reach the cap says "1000+ things" instead,
 * which is the one fact the reader needs from it.
 */
private fun countLine(state: TrashUiState): String {
    // Before the first listing answers there is no count to give, and "0 things" would be a claim.
    if (!state.loaded) return "Looking in the trash…"
    val n = state.entries.size
    return when {
        n >= TrashViewModel.TRASH_CAP -> "${TrashViewModel.TRASH_CAP}+ things"
        n == 1 -> "1 thing"
        else -> "$n things"
    }
}

@Composable
private fun TrashList(
    state: TrashUiState,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Keyed by the item id, never by position: the actions capture `entry.item.id`, and a slot reused by a
        // different entry after a refetch would purge the item that used to sit there. A purge is irreversible.
        items(state.entries, key = { it.item.id }) { entry ->
            TrashRow(entry, state, onRestore, onPurge)
        }
    }
}

@Composable
private fun TrashRow(
    entry: TrashEntry,
    state: TrashUiState,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
) {
    val answer = state.answers[entry.item.id]
    // A card (theme.md section 7): `--card` with a 1 dp `--border` edge at the 16 radius. Not the
    // `trashedContainer` chip grey, which is the photo box's `--muted` too and swallowed it; the screen already
    // says every row is in the trash.
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.extended.border),
        modifier = Modifier.fillMaxWidth().testTag(Tags.browseRow(entry.item.id)),
    ) {
        if (answer != null) {
            TrashAnswer(entry.item.id, answer)
        } else {
            Row(
                modifier = Modifier.heightIn(min = ROW_DP.dp).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PhotoBox(entry)
                // The actions sit UNDER the name (design review r2): beside it they took a third of the row and
                // cut "Broken umbrella" to "Broken umb…" while the line below had room to spare.
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        entry.item.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(Tags.trashName(entry.item.id)),
                    )
                    Text(
                        subtitle(entry),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.canEdit) TrashActions(entry.item.id, state, onRestore, onPurge)
                }
            }
        }
    }
}

/**
 * The reserved photo box of the shared rules: painted on `surfaceVariant` at the `md` radius whether or not
 * there is an image, so nothing jumps when the bytes land and a photoless thing is a deliberate empty square
 * rather than a hole.
 */
@Composable
private fun PhotoBox(entry: TrashEntry) {
    Box(
        Modifier
            .size(PHOTO_DP.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val thumb = entry.item.thumbRef()
        if (thumb != null) {
            AsyncImage(
                model = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PhotoPlaceholder(container = entry.item.isContainer())
        }
    }
}

/**
 * "4 things inside it went with it · removed 4 Sep". `TrashEntry.contains` is the API's only recursive count and
 * the reason this screen can say what a restore would bring back; `deleted_at` is the date, through the shared
 * `formatDate` rather than the raw `Instant` the trashed banner used to print.
 */
private fun subtitle(entry: TrashEntry): String {
    val inside =
        when (entry.contains) {
            0L -> null
            1L -> "1 thing inside it went with it"
            else -> "${entry.contains} things inside it went with it"
        }
    val removed = entry.item.deletedAt?.let { "removed ${formatDate(it)}" }
    return listOfNotNull(inside, removed).joinToString(" · ").ifEmpty { "removed" }
}

/**
 * What the row says back (#169, parity rows T8 and E6). A restore reattaches to the nearest LIVE ancestor, so an
 * item whose own container is still in the trash lands somewhere else -- and this row is about to disappear,
 * which is the one moment the reader is looking at the thing that moved.
 *
 * In place of the name, the subtitle and the two actions, so there is nothing left to press on a row whose write
 * has already landed, and on the same surface, because a row that changed colour as it left would read as a
 * second event. It is a polite live region: a screen reader hears the answer where the press was, which is the
 * whole of what the web's `role="status"` toast region does for the same sentence.
 */
@Composable
private fun TrashAnswer(
    itemId: String,
    line: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ROW_DP.dp).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = line,
            style = MaterialTheme.typography.bodyMedium,
            modifier =
                Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(Tags.trashAnswer(itemId)),
        )
    }
}

/**
 * The two per-row actions, in a row under the name: **Restore**, the outlined button, because it is what most
 * visits to the trash are for, and **Hold to delete forever**, a red word with the trash icon, because it is the
 * one to think twice about (design review r2: the outlined "Delete forever" outweighed a text-link "Restore",
 * which was backwards). The web draws the same pair: a default button and a red subtle one.
 *
 * Still a hold, never a tap (spec 3.3) -- `purge_item` cannot be undone -- and the label says so, because a hold
 * drawn as a word gives no other sign of it before it is pressed.
 */
@Composable
private fun TrashActions(
    itemId: String,
    state: TrashUiState,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
) {
    Row(
        modifier = Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { onRestore(itemId) },
            enabled = !state.busy,
            shape = MaterialTheme.shapes.medium,
            border =
                BorderStroke(
                    OUTLINE_DP.dp,
                    MaterialTheme.colorScheme.onSurface.copy(alpha = if (state.busy) DISABLED_ALPHA else 1f),
                ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(Tags.browseRestore(itemId)),
        ) {
            Icon(TaldroIcons.Restore, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
            Spacer(Modifier.width(6.dp))
            Text("Restore", style = MaterialTheme.typography.labelMedium)
        }
        val red = if (state.busy) MaterialTheme.extended.disabledForeground else MaterialTheme.colorScheme.error
        HoldToConfirm(
            onConfirmed = { onPurge(itemId) },
            enabled = !state.busy,
            minHeight = COMPACT_TARGET_DP.dp,
            modifier = Modifier.width(IntrinsicSize.Max).testTag(Tags.browsePurge(itemId)),
        ) {
            Icon(TaldroIcons.Trash, contentDescription = null, tint = red, modifier = Modifier.size(ICON_DP.dp))
            Spacer(Modifier.width(6.dp))
            // The dense hold's 4 dp above and below, so at 200 % the control grows past 34 dp with its label.
            Text(
                PURGE_LABEL,
                color = red,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

/** The per-row purge, a hold: the label names the gesture because the red word has no outline to hint at it. */
const val PURGE_LABEL: String = "Hold to delete forever"

@Composable
private fun TrashError(state: TrashUiState) {
    val error = state.error ?: return
    ErrorLine(
        error = error,
        message = state.errorMessage,
        tag = Tags.TRASH_ERROR,
        codeTag = Tags.TRASH_ERROR_CODE,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
    )
}

/** One 56 dp hold: **Empty the trash**, `purge_all` (3.10, operation 32). A viewer gets no bar at all. */
@Composable
private fun TrashBar(
    state: TrashUiState,
    onEmpty: () -> Unit,
) {
    if (!state.canEdit) return
    ThumbBar {
        HoldToConfirm(
            label = "Empty the trash",
            onConfirm = onEmpty,
            destructive = true,
            enabled = !state.busy && state.entries.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.BROWSE_EMPTY_TRASH),
        )
    }
}

private const val ROW_DP = 72
private const val ICON_DP = 18
private const val OUTLINE_DP = 1.5f
private const val DISABLED_ALPHA = 0.12f
private const val PHOTO_DP = 56
private const val GUTTER_DP = 16
