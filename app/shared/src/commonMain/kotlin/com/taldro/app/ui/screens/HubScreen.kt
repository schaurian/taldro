package com.taldro.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.Role
import com.taldro.app.print.PrintCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.text.PrintersCopy
import com.taldro.app.vm.HubUiState
import com.taldro.app.vm.HubViewModel

/**
 * The inventory hub (redesign spec 3.5): the web's `/inv/$inv` Overview, ported. A back target, the inventory
 * name at h1, one dimmed sentence about it, and a column of 72 dp tiles — each a leading icon, a title at 18/600
 * and one dimmed sentence saying what is behind it.
 *
 * **No ThumbBar.** This screen is a list of doors; it has no primary action of its own, and a bottom bar with
 * nothing to put in it is the void the redesign exists to remove.
 *
 * ROLE GATING, the thing two critics caught a proposal getting backwards: `list_members` is a VIEWER operation
 * (api/src/inventories/members.rs:102-105 takes `Member<Viewer>`), so **People** is composed for every role.
 * **Invite codes** is the only owner-only tile, and it is hidden rather than disabled (app spec 3.2).
 */
@Composable
fun HubScreen(
    vm: HubViewModel,
    onBack: () -> Unit,
    onEverything: () -> Unit,
    onTrash: () -> Unit,
    onPeople: () -> Unit,
    onInvites: () -> Unit,
    onSettings: () -> Unit,
    onSwitch: () -> Unit,
    onAccount: () -> Unit,
    onPrinters: () -> Unit,
    modifier: Modifier = Modifier,
    onLookup: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    RecountWhenReturnedTo(vm)
    HubScreen(
        state = state,
        onBack = onBack,
        onEverything = onEverything,
        onTrash = onTrash,
        onPeople = onPeople,
        onInvites = onInvites,
        onSettings = onSettings,
        onSwitch = onSwitch,
        onAccount = onAccount,
        onPrinters = onPrinters,
        onLookup = onLookup,
        modifier = modifier,
    )
}

/**
 * The hub stays on the back stack under every screen it opens, and three of those screens change what it counts:
 * empty the trash, remove a person, revoke a code, and Back used to land on "Trash (12)" for a trash that is
 * empty. So every return to this entry recounts.
 *
 * Skipping the very first RESUMED — the view model's `init` has already started that listing — is
 * `HubViewModel.refreshOnResume`'s job and not this effect's. A `var first` local here looks equivalent and is
 * not: the NavHost composes one destination at a time, so this effect is cancelled when Trash covers the hub and
 * started again on the way back, with the local reset. It then swallowed the return it was written for.
 */
@Composable
private fun RecountWhenReturnedTo(vm: HubViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.currentStateFlow.collect { current ->
            if (current == Lifecycle.State.RESUMED) vm.refreshOnResume()
        }
    }
}

/** The stateless half, so a Compose test can drive every role without a view model or a server. */
@Composable
@Suppress("LongParameterList")
fun HubScreen(
    state: HubUiState,
    onBack: () -> Unit,
    onEverything: () -> Unit,
    onTrash: () -> Unit,
    onPeople: () -> Unit,
    onInvites: () -> Unit,
    onSettings: () -> Unit,
    onSwitch: () -> Unit,
    onAccount: () -> Unit,
    modifier: Modifier = Modifier,
    onPrinters: () -> Unit = {},
    onLookup: () -> Unit = {},
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.HUB_ROOT),
    ) {
        ScreenHeader(
            title = state.inventoryName,
            backTag = Tags.HUB_BACK,
            onBack = onBack,
            titleModifier = Modifier.testTag(Tags.HUB_NAME),
            titleStyle = MaterialTheme.typography.headlineLarge,
        )
        Text(
            text = summaryOf(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 4.dp).testTag(Tags.HUB_SUMMARY),
        )
        HubError(state)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // The one order every platform uses (review r1, #18): the things, finding one, the trash, the people
            // and their codes, the printers, the settings -- then this app's own two, switching and the account.
            HubTile(
                icon = TaldroIcons.Place,
                title = "Everything in here",
                sentence = "Every item, at every level, or one box at a time.",
                tag = Tags.HUB_EVERYTHING,
                onClick = onEverything,
            )
            HubTile(
                icon = TaldroIcons.Search,
                title = "Look up",
                sentence = "Find the item carrying a tag, by typing it or scanning it.",
                tag = Tags.HUB_LOOKUP,
                onClick = onLookup,
            )
            HubTile(
                icon = TaldroIcons.Trash,
                title = counted("Trash", state.trashCount),
                sentence = "Things you removed. Restore them or clear them out.",
                tag = Tags.HUB_TRASH,
                onClick = onTrash,
            )
            HubTile(
                icon = TaldroIcons.People,
                title = counted("People", state.memberCount),
                sentence = "Who can see and change this inventory.",
                tag = Tags.HUB_PEOPLE,
                onClick = onPeople,
            )
            if (state.isOwner) {
                HubTile(
                    icon = TaldroIcons.PersonAdd,
                    title = counted("Invite codes", state.inviteCount),
                    sentence = "Let someone else in.",
                    tag = Tags.HUB_INVITES,
                    onClick = onInvites,
                )
            }
            // Every role: `list_printers` is a Viewer operation (decided question 26); the screen hides the writes.
            HubTile(
                icon = TaldroIcons.Printer,
                title = PrintCopy.PRINTERS_TITLE,
                sentence = PrintersCopy.HUB_SENTENCE,
                tag = PrintersTags.HUB_TILE,
                onClick = onPrinters,
            )
            HubTile(
                icon = TaldroIcons.Pencil,
                title = "Inventory settings",
                sentence = "Rename it, export it, delete it.",
                tag = Tags.HUB_SETTINGS,
                onClick = onSettings,
            )
            HubTile(
                icon = TaldroIcons.Box,
                title = "Switch inventory",
                sentence = "You are in ${state.inventoryCount}.",
                tag = Tags.HUB_SWITCH,
                onClick = onSwitch,
            )
            HubTile(
                icon = TaldroIcons.Person,
                title = ACCOUNT_TITLE,
                sentence = "Name, password, devices, appearance.",
                tag = Tags.HUB_ACCOUNT,
                onClick = onAccount,
            )
        }
    }
}

/**
 * "You are the owner · 247 items". The words are the same ones the member rows use (3.7), so one vocabulary
 * covers both screens.
 *
 * No "last changed …" (app sweep 2, #8): the only timestamp `InventorySummary` has is the inventory row's own
 * `updated_at`, which moves on a rename and NOT when an item is added, edited or trashed -- so it told a person
 * who had changed things a minute ago that nothing had changed in days. It comes back when the API has a
 * content timestamp to say it with.
 */
private fun summaryOf(state: HubUiState): String =
    listOfNotNull(
        when (state.role) {
            Role.OWNER -> "You are the owner"
            Role.EDITOR -> "You can edit"
            Role.VIEWER -> "You can view"
            null -> null
        },
        "${state.itemCount} ${if (state.itemCount == 1L) "item" else "items"}",
    ).joinToString(" · ")

/** "Trash (12)" once the listing lands, "Trash" until then: a count this screen does not know is not a zero. */
private fun counted(
    title: String,
    count: Int?,
): String = if (count == null) title else "$title ($count)"

@Composable
private fun HubError(state: HubUiState) {
    val error = state.error ?: return
    ErrorLine(
        error = error,
        message = state.errorMessage,
        tag = Tags.HUB_ERROR,
        codeTag = Tags.HUB_ERROR_CODE,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
    )
}

/**
 * A 72 dp tile row: a leading icon, the title at 18/600 and one dimmed sentence (3.5). `heightIn` and not
 * `height`, so the sentence still fits at 200 % text instead of being clipped to a fixed box.
 */
@Composable
private fun HubTile(
    icon: ImageVector,
    title: String,
    sentence: String,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TILE_DP.dp)
                .clickable(onClick = onClick)
                .testTag(tag)
                .padding(horizontal = GUTTER_DP.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
    ) {
        // The tile's own glyph in `--foreground` (spec section 8); only the trailing chevron, which repeats what
        // the row already says, steps back to `--muted-foreground`.
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(ICON_DP.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                sentence,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The word is the affordance; the chevron is redundancy, never the only signal (3, "Shared rules").
        Icon(
            TaldroIcons.Chevron,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ICON_DP.dp),
        )
    }
}

private const val TILE_DP = 72
private const val GUTTER_DP = 16
private const val ICON_DP = 24
