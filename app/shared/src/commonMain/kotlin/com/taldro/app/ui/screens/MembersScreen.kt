package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.auth.Role
import com.taldro.app.platform.shareText
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ROW_ACTION_MAX_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Sections
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.text.formatRelative
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.MembersUiState
import com.taldro.app.vm.MembersViewModel

/**
 * Spec 4.9, rebuilt to redesign spec 3.7. An owner sees the role control, Remove and the invites; everyone else
 * sees the list alone, so a `403 forbidden` is unreachable by design — and the list itself is offered to every
 * role, because `list_members` takes `Member<Viewer>` (api/src/inventories/members.rs:102-105).
 *
 * What changed: the screen has a back target (it took no navigation callback at all before step 3), it says what
 * it is — "Who can get in" — and every role reads as WORDS, because `member.role.value` printed the wire enum.
 * `joined_at` has been in the state since task 13 and on no screen; it is the second line of a row now.
 *
 * Compose 1.9 deprecates `LocalClipboardManager` in favour of the suspending `LocalClipboard`; the deprecation
 * carries no level, so it is a warning, and `ClipboardManager.setText` is synchronous — which is what a Copy tap
 * wants.
 */
@Composable
fun MembersScreen(
    vm: MembersViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    section: String? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val scroll = rememberScrollState()
    // The hub's "Invite codes" tile opens this screen at the codes rather than at the people above them; the
    // offset is measured because the member rows above it are as tall as the member list is long.
    var invitesTop by remember { mutableIntStateOf(0) }
    LaunchedEffect(section, invitesTop) {
        if (section == Sections.INVITES && invitesTop > 0) scroll.animateScrollTo(invitesTop)
    }
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.MEMBERS_ROOT),
    ) {
        ScreenHeader(title = "People", backTag = Tags.MEMBERS_BACK, onBack = onBack)
        Text(
            text = countLine(state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 4.dp).testTag(Tags.MEMBERS_COUNT),
        )
        Column(
            Modifier.weight(1f).verticalScroll(scroll).padding(GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.members.forEach { member ->
                MemberRow(member, state, onCycleRole = vm::cycleRole, onRemove = vm::remove)
            }
            if (state.isOwner) {
                Column(
                    Modifier
                        .onGloballyPositioned { invitesTop = it.positionInParent().y.toInt() }
                        .testTag(Tags.MEMBERS_INVITES_BLOCK),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { InviteSection(state, vm, clipboard) }
            }
        }
        MembersBanner(state)
        MembersThumbBar(state, vm)
    }
}

/** "3 people · you are the owner": the count the hub's People tile promised, spelled out on arrival. */
private fun countLine(state: MembersUiState): String {
    val n = state.members.size
    val people = if (n == 1) "1 person" else "$n people"
    val you =
        when {
            state.isOwner -> "you are the owner"
            else -> "only an owner can change this"
        }
    return "$people · $you"
}

/**
 * One person: name, address and join date, then — for an owner looking at someone else — the role chip and a
 * dense **Remove**. Public, and taking the two writes as lambdas rather than the view model, so `RowWordsTest`
 * can compose the real row at a phone's width and measure what the name gets.
 */
@Composable
fun MemberRow(
    member: MemberDto,
    state: MembersUiState,
    onCycleRole: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    // The signed-in user's own row carries no role control and no Remove: leaving is Settings › Leave
    // inventory, the one path that runs the inventory-gone rule of 6.8. Hidden, not disabled (3.3).
    val admin = state.isOwner && member.userId != state.meUserId
    AccountCard(Modifier.fillMaxWidth().testTag(Tags.membersRow(member.userId))) {
        Row(
            Modifier.heightIn(min = ROW_DP.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    member.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The address and the date are two Texts, not one line of both. As one line (even at two lines'
                // room) the ellipsis fell wherever the width ran out, and on iOS -- whose font sets wider -- a
                // `final5-robin@taldro.test` row read "dro.test · joine…": the row promised a date it never
                // showed. Now only the address can be cut; the date is short and always whole.
                if (!member.email.isNullOrEmpty()) {
                    Text(
                        member.email,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    memberLine(null, formatDate(member.joinedAt)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(Tags.membersJoined(member.userId)),
                )
            }
            if (admin) {
                // Still the cycle control of 4.9 — one node, one tag — but its label is the word, not the wire
                // value, and it is drawn as the chip it always behaved like.
                RoleChip(
                    label = roleWord(Role.fromWire(member.role.value)),
                    tag = Tags.membersRole(member.userId),
                    enabled = state.busyUserId == null,
                    onClick = { onCycleRole(member.userId) },
                )
                HoldToConfirm(
                    label = "Remove",
                    onConfirm = { onRemove(member.userId) },
                    // BOUNDED, for the reason `ROW_ACTION_MAX_DP` writes out: unbounded, this hold took every
                    // pixel the role chip left and the name column beside it measured at zero.
                    modifier = Modifier.widthIn(max = ROW_ACTION_MAX_DP.dp).testTag(Tags.membersRemove(member.userId)),
                    enabled = state.busyUserId == null,
                    destructive = true,
                    dense = true,
                )
            } else {
                RoleChip(
                    label = roleWord(Role.fromWire(member.role.value)),
                    tag = Tags.membersRole(member.userId),
                    enabled = false,
                    onClick = null,
                )
            }
        }
    }
}

/**
 * Owner / Can edit / Can view — the same three words Settings and the hub use for the signed-in user (3.7).
 * `internal` rather than private because Inventories says it too: its rows used to print `role.wire`, so one
 * push away from "Can edit" the same person read "editor". One vocabulary, one function.
 */
internal fun roleWord(role: Role): String =
    when (role) {
        Role.OWNER -> "Owner"
        Role.EDITOR -> "Can edit"
        Role.VIEWER -> "Can view"
    }

/**
 * A role as a chip. [onClick] null makes it a label rather than a control — the same node and the same tag, so a
 * flow reads one role from one place whether or not it may change it.
 */
@Composable
private fun RoleChip(
    label: String,
    tag: String,
    enabled: Boolean,
    onClick: (() -> Unit)?,
) {
    val shape = MaterialTheme.shapes.small
    if (onClick == null) {
        Surface(
            // A `--muted` chip (spec section 5); `secondaryContainer` is #333333 in dark, one step off it.
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = shape,
            modifier = Modifier.testTag(tag),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    } else {
        // A control, so it has a control's edge (spec section 3, Secondary): the outline is what tells it from the
        // read-only chip above, not a colour.
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            border = accountOutlineBorder(enabled),
            contentPadding = CHIP_PADDING,
            modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(tag),
        ) { Text(label, style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun InviteSection(
    state: MembersUiState,
    vm: MembersViewModel,
    clipboard: ClipboardManager,
) {
    Text(
        "Invite codes",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
    )
    if (state.invites.isEmpty()) {
        EmptyState(
            title = "No open invite codes",
            body = "Create a code to let someone into this inventory.",
            modifier = Modifier.testTag(Tags.MEMBERS_INVITES_EMPTY),
        )
    } else {
        state.invites.forEach { invite -> InviteRow(invite, state, vm, clipboard) }
    }
    state.newInvite?.let { invite -> NewCode(invite, clipboard) }
}

@Composable
private fun InviteRow(
    invite: InviteDto,
    state: MembersUiState,
    vm: MembersViewModel,
    clipboard: ClipboardManager,
) {
    AccountCard(Modifier.fillMaxWidth().testTag(Tags.membersInvite(invite.id))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    invite.code,
                    Modifier
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag(Tags.membersInviteCode(invite.id)),
                    style = MaterialTheme.typography.tagMono,
                )
            }
            Text(
                inviteSubtitle(invite),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactButton("Copy", Tags.membersInviteCopy(invite.id)) {
                    clipboard.setText(AnnotatedString(invite.code))
                }
                CompactButton("Share", Tags.membersInviteShare(invite.id)) { shareText(invite.code) }
                HoldToConfirm(
                    label = "Revoke",
                    onConfirm = { vm.revokeInvite(invite.id) },
                    modifier = Modifier.testTag(Tags.membersInviteRevoke(invite.id)),
                    enabled = state.busyInviteId == null,
                    destructive = true,
                    dense = true,
                )
            }
        }
    }
}

@Composable
private fun CompactButton(
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        contentPadding = CHIP_PADDING,
        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(tag),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

/** "can edit · 2 of 5 uses · expires in 6 days" (3.7); the expiry is a phrase now, not a raw `Instant`. */
private fun inviteSubtitle(invite: InviteDto): String {
    val role =
        when (Role.fromWire(invite.role.value)) {
            Role.OWNER -> "owner"
            Role.EDITOR -> "can edit"
            Role.VIEWER -> "can view"
        }
    val uses = invite.maxUses?.let { "${invite.uses} of $it uses" } ?: "${invite.uses} uses"
    val expiry = invite.expiresAt?.let { "expires ${formatRelative(it)}" } ?: "never expires"
    return "$role · $uses · $expiry"
}

@Composable
private fun NewCode(
    invite: InviteDto,
    clipboard: ClipboardManager,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            invite.code,
            Modifier.testTag(Tags.MEMBERS_NEW_CODE),
            style = MaterialTheme.typography.itemName,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                onClick = { clipboard.setText(AnnotatedString(invite.code)) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_COPY),
            ) { Text("Copy") }
            TextButton(
                onClick = { shareText(invite.code) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_SHARE),
            ) { Text("Share") }
        }
    }
}

@Composable
private fun MembersBanner(state: MembersUiState) {
    val error = state.error ?: return
    ErrorLine(
        error = error,
        message = state.errorMessage,
        tag = Tags.MEMBERS_ERROR,
        codeTag = Tags.MEMBERS_ERROR_CODE,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
    )
}

@Composable
private fun MembersThumbBar(
    state: MembersUiState,
    vm: MembersViewModel,
) {
    if (!state.isOwner) return
    ThumbBar {
        if (state.composing) {
            TextButton(
                onClick = vm::cycleInviteRole,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_INVITE_ROLE),
            ) { Text("They ${roleWord(state.inviteRole).lowercase()}") }
            OutlinedTextField(
                value = state.expiryHours,
                onValueChange = vm::setExpiryHours,
                label = { Text("Expires in hours (blank: never)") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_EXPIRY),
            )
            OutlinedTextField(
                value = state.maxUses,
                onValueChange = vm::setMaxUses,
                label = { Text("Max uses (blank: unlimited)") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_MAX_USES),
            )
            Button(
                onClick = vm::createInvite,
                enabled = !state.creating,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.MEMBERS_INVITE_CONFIRM),
            ) { Text("Create the code") }
        } else {
            Button(
                onClick = vm::toggleCompose,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.MEMBERS_INVITE_CREATE),
            ) { Text("Invite someone") }
        }
    }
}

private val CHIP_PADDING = PaddingValues(horizontal = 10.dp, vertical = 0.dp)

private const val ROW_DP = 72
private const val GUTTER_DP = 16

/**
 * "ana@example.com · joined 4 Mar 2026", or the date alone for a viewer, whom the API does not
 * send other members' addresses (security audit L7; web `MembersPage.tsx::memberLine`). The app's row draws
 * the address and the date on lines of their own and uses only the date form (`MemberRow`).
 */
internal fun memberLine(
    email: String?,
    joined: String,
): String = if (email.isNullOrEmpty()) "joined $joined" else "$email · joined $joined"
