package com.taldro.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.vm.ThreadRow
import com.taldro.app.vm.ThreadsUiState
import com.taldro.app.vm.ThreadsViewModel

@Composable
fun ThreadsScreen(
    vm: ThreadsViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    retentionDays: Int? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    ThreadsScreen(
        state = state,
        onBack = onBack,
        onOpen = onOpen,
        onDelete = vm::delete,
        onDeleteAll = vm::deleteAll,
        onRetry = vm::refresh,
        modifier = modifier,
        retentionDays = retentionDays,
    )
}

/**
 * The conversations list (spec "Ask taldro"). A header, one paragraph saying what is kept, the rows, and one
 * press-and-hold under them that removes every one.
 *
 * THERE IS NO CONFIRMATION DIALOG, here or anywhere in this app (`HoldToConfirm`'s KDoc). The web's dialog
 * becomes a hold whose label is the web's own `THREADS_DELETE_ALL` and whose warning is the web's own
 * `THREADS_DELETE_ALL_BODY`, sitting beside it rather than behind a tap; the web's title and button strings
 * are kept in `AiCopy` unused, so the two copy files stay diffable line for line.
 */
@Composable
@Suppress("LongParameterList")
fun ThreadsScreen(
    state: ThreadsUiState,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
    retentionDays: Int? = null,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.THREADS_ROOT),
    ) {
        ScreenHeader(title = AiCopy.THREADS_HEADING, backTag = Tags.THREADS_BACK, onBack = onBack)
        Text(
            AiCopy.threadPrivacy(retentionDays),
            Modifier.padding(horizontal = GUTTER_DP.dp).testTag(Tags.THREADS_PRIVACY),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ProgressHairline(state.loading)
        // A LISTING can be retried, unlike an ask: the request is free, nothing was charged for it and
        // nothing about it is a decision. So this one is a banner with a retry rather than one plain line.
        state.error?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.THREADS_ERROR,
                codeTag = Tags.THREADS_ERROR_CODE,
                modifier = Modifier.padding(GUTTER_DP.dp),
                retryTag = Tags.THREADS_ERROR + ".retry",
                onRetry = onRetry,
            )
        }
        if (state.empty) {
            EmptyState(
                title = AiCopy.THREADS_EMPTY,
                modifier = Modifier.padding(GUTTER_DP.dp).testTag(Tags.THREADS_EMPTY),
            )
            return@Column
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.rows, key = { it.id }) { row ->
                ThreadRowView(row = row, busy = state.busy, onOpen = onOpen, onDelete = onDelete)
            }
        }
        if (state.rows.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(GUTTER_DP.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    AiCopy.THREADS_DELETE_ALL_BODY,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HoldToConfirm(
                    label = AiCopy.THREADS_DELETE_ALL,
                    onConfirm = onDeleteAll,
                    enabled = !state.busy,
                    destructive = true,
                    modifier = Modifier.fillMaxWidth().testTag(Tags.THREADS_DELETE_ALL),
                )
            }
        }
    }
}

/** One conversation: the question it started with, when it was last used, and a dense hold that removes it. */
@Composable
private fun ThreadRowView(
    row: ThreadRow,
    busy: Boolean,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The tap target is the TITLE COLUMN, not the whole row, and the tag is on the same node. A row-wide
        // clickable puts its own centre inside the press-and-hold beside it, so `performClick` -- and a
        // Maestro `tapOn` -- land on "Delete this conversation" instead of opening the conversation. That is
        // how this read `expected:<t-1> but was:<null>` the first time it ran on the emulator.
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .clickable { onOpen(row.id) }
                .testTag(Tags.threadRow(row.id)),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                row.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                row.lastUsed,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HoldToConfirm(
            label = AiCopy.THREAD_DELETE,
            onConfirm = { onDelete(row.id) },
            enabled = !busy,
            destructive = true,
            dense = true,
            // BOUNDED, and that is load-bearing -- the same defect `TokenRow` writes out. `HoldToConfirm`
            // fills its own width, and a `Row` measures an unweighted child against the whole remaining
            // width before it gives the weighted one what is left, so an unbounded hold here takes the row
            // and the title column beside it measures at ZERO. On the emulator that read as "Last used 2
            // days ago ... is not displayed".
            modifier = Modifier.widthIn(max = THREAD_ACTION_MAX_DP.dp).testTag(Tags.threadDelete(row.id)),
        )
    }
}

/**
 * How wide a row's hold control may get, so the title beside it always has room (see [ThreadRowView]).
 *
 * Wider than the shared `ROW_ACTION_MAX_DP` (132) every other row clamps to: this label is "Delete this
 * conversation", and at 132 dp the word "conversation" is itself too wide for the box, so it broke as
 * "conversatio / n" in the capture. The clamp has to be at least as wide as the longest WORD in the label it
 * holds, or the wrap lands inside a word.
 */
private const val THREAD_ACTION_MAX_DP = 168

private const val GUTTER_DP = 16
