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
import com.taldro.app.ui.components.QrImage
import com.taldro.app.ui.components.ROW_ACTION_MAX_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Sections
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.text.formatRelative
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.MembersEvent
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
    onLeft: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.events.collect { event -> if (event is MembersEvent.Left) onLeft() } }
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
            LeaveBlock(soleOwner = state.soleOwner, busy = state.leaveBusy, onLeave = vm::leave)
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
 * One person, in the order the web's row reads (design review r2, People): the name with a **you** badge on the
 * signed-in user's own row, the address on a line of its own and cut in the MIDDLE ([splitEmail]), the join date,
 * and then the controls on a line of their own -- the role chip and, for an owner looking at someone else, a
 * **Remove** that is no heavier than the chip beside it. Before, name, address, chip and a red-outlined Remove
 * shared one line: Android wrapped the address mid-word ("taldro / .test") and iOS cut its end ("final5-robin@t…").
 *
 * Public, and taking the two writes as lambdas rather than the view model, so `RowWordsTest` can compose the real
 * row at a phone's width and measure what the name and the address get.
 */
@Composable
fun MemberRow(
    member: MemberDto,
    state: MembersUiState,
    onCycleRole: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    // The signed-in user's own row carries no role control and no Remove: leaving is its own action, the one path
    // that runs the inventory-gone rule of 6.8. Hidden, not disabled (3.3).
    val me = member.userId == state.meUserId
    val admin = state.isOwner && !me
    AccountCard(Modifier.fillMaxWidth().testTag(Tags.membersRow(member.userId))) {
        Column(
            Modifier.heightIn(min = ROW_DP.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    member.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (me) YouBadge(Modifier.testTag(Tags.membersYou(member.userId)))
            }
            if (!member.email.isNullOrEmpty()) EmailLine(member.email, member.userId)
            Text(
                memberLine(null, formatDate(member.joinedAt)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(Tags.membersJoined(member.userId)),
            )
            Row(
                Modifier.padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Still the cycle control of 4.9 -- one node, one tag -- with the word, not the wire value; a label
                // rather than a control wherever the reader may not change it.
                RoleChip(
                    label = roleWord(Role.fromWire(member.role.value)),
                    tag = Tags.membersRole(member.userId),
                    enabled = admin && state.busyUserId == null,
                    onClick = if (admin) ({ onCycleRole(member.userId) }) else null,
                )
                if (admin) {
                    HoldToConfirm(
                        label = "Remove",
                        onConfirm = { onRemove(member.userId) },
                        // BOUNDED, for the reason `ROW_ACTION_MAX_DP` writes out.
                        modifier =
                            Modifier.widthIn(max = ROW_ACTION_MAX_DP.dp).testTag(Tags.membersRemove(member.userId)),
                        enabled = state.busyUserId == null,
                        destructive = true,
                        dense = true,
                        quiet = true,
                    )
                }
            }
        }
    }
}

/**
 * An address as the two halves its row draws: the local part, which may be cut, and the domain from the `@` on,
 * which never is -- "final5-robin…@taldro.test" still says whose it is and where it lives. The web splits it the
 * same way (`MembersPage.tsx::splitEmail`).
 */
internal fun splitEmail(email: String): Pair<String, String> {
    val at = email.lastIndexOf('@')
    return if (at <= 0) email to "" else email.substring(0, at) to email.substring(at)
}

@Composable
private fun EmailLine(
    email: String,
    userId: String,
) {
    val (local, domain) = splitEmail(email)
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth()) {
        // `fill = false`: the local part is as wide as its words and only SHRINKS when the line runs out, so a short
        // address does not push its domain to the far edge of the card.
        Text(
            local,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            domain,
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.testTag(Tags.membersEmailDomain(userId)),
        )
    }
}

/** The web's "you" badge: a small tinted chip, so the reader finds their own row at a glance. */
@Composable
private fun YouBadge(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = YOU_TINT_ALPHA),
        contentColor = MaterialTheme.colorScheme.primary,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(
            "you",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private const val YOU_TINT_ALPHA = 0.14f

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

/**
 * What an invite is handed out as: the link when the server has a public UI URL (`InviteDto.url`, the string the
 * web builds from its own origin), else the bare code -- which the app's **Join with a code** still takes.
 */
internal fun invitePayload(invite: InviteDto): String = invite.url ?: invite.code

/** The copy control's word: what it puts on the clipboard. */
internal fun inviteCopyLabel(invite: InviteDto): String = if (invite.url != null) "Copy link" else "Copy code"

@Composable
private fun InviteRow(
    invite: InviteDto,
    state: MembersUiState,
    vm: MembersViewModel,
    clipboard: ClipboardManager,
) {
    InviteCard(
        invite = invite,
        inventoryName = state.inventoryName,
        busy = state.busyInviteId != null,
        onCopy = { clipboard.setText(AnnotatedString(it)) },
        onShare = ::shareText,
        onRevoke = { vm.revokeInvite(invite.id) },
    )
}

/**
 * One open invite, as the web's invites page draws it (design review r2, P1-5): the code, the link, who it lets in
 * and for how long, **Copy link**, **Share** and **Revoke**, and the link's QR for a person standing next to you.
 * Without a public UI URL there is no link: the copy control copies the code and there is no QR, because a code
 * in a QR opens nothing in a phone's camera.
 *
 * Public, with plain lambdas, so `InviteCardTest` composes it without a view model or a clipboard.
 */
@Composable
fun InviteCard(
    invite: InviteDto,
    inventoryName: String,
    busy: Boolean,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRevoke: () -> Unit,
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
            invite.url?.let { url ->
                Text(
                    url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(Tags.membersInviteLink(invite.id)),
                )
            }
            Text(
                inviteSubtitle(invite),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactButton(inviteCopyLabel(invite), Tags.membersInviteCopy(invite.id)) {
                    onCopy(invitePayload(invite))
                }
                CompactButton("Share", Tags.membersInviteShare(invite.id)) { onShare(invitePayload(invite)) }
                HoldToConfirm(
                    label = "Revoke",
                    onConfirm = onRevoke,
                    modifier = Modifier.testTag(Tags.membersInviteRevoke(invite.id)),
                    enabled = !busy,
                    destructive = true,
                    dense = true,
                )
            }
            invite.url?.let { url ->
                QrImage(
                    payload = url,
                    description =
                        if (inventoryName.isNotBlank()) {
                            "QR code for the invite to $inventoryName"
                        } else {
                            "QR code for this invite"
                        },
                    modifier = Modifier.padding(top = 4.dp).testTag(Tags.membersInviteQr(invite.id)),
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

/** "Can edit · 2 of 5 uses · expires in 6 days" (3.7): the role in the same words People uses for it. */
internal fun inviteSubtitle(invite: InviteDto): String {
    val role = roleWord(Role.fromWire(invite.role.value))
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
                onClick = { clipboard.setText(AnnotatedString(invitePayload(invite))) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_COPY),
            ) { Text(inviteCopyLabel(invite)) }
            TextButton(
                onClick = { shareText(invitePayload(invite)) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_SHARE),
            ) { Text("Share") }
        }
    }
}

/**
 * **Leave**, for every role, at the foot of People -- where the web has it (design review r2: the app had it under
 * Inventory settings). The only owner sees it disabled with the reason, the web's `SOLE_OWNER` sentence, because the
 * API refuses that leave with `last_owner` and a control that can only fail is a promise.
 *
 * Public, with plain values, so `LeaveBlockTest` composes it without a view model.
 */
@Composable
fun LeaveBlock(
    soleOwner: Boolean,
    busy: Boolean,
    onLeave: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Leave",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { heading() },
        )
        if (soleOwner) {
            Text(
                SOLE_OWNER,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(Tags.MEMBERS_SOLE_OWNER),
            )
        }
        HoldToConfirm(
            label = "Leave this inventory",
            destructive = true,
            onConfirm = onLeave,
            enabled = !soleOwner && !busy,
            modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_LEAVE),
        )
    }
}

/** Why the only owner can neither leave nor change their own role: the web's `SOLE_OWNER`, word for word. */
internal const val SOLE_OWNER: String =
    "You are the only owner. Make someone else an owner before you can leave or change your role."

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
