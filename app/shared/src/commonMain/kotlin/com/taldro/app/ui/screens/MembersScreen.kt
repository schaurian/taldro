package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.platform.shareText
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.MembersUiState
import com.taldro.app.vm.MembersViewModel

/**
 * Spec 4.9. An owner sees the role chip, Remove and the invites; everyone else sees the list alone, so a
 * `403 forbidden` is unreachable by design (Global Constraints, role gating).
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
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.MEMBERS_ROOT),
    ) {
        ScreenHeader(title = state.inventoryName, backTag = Tags.MEMBERS_BACK, onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.members.forEach { member -> MemberRow(member, state, vm) }
            if (state.isOwner) {
                HorizontalDivider()
                Text("Invites", style = MaterialTheme.typography.titleMedium)
                state.invites.forEach { invite -> InviteRow(invite, state, vm, clipboard) }
                state.newInvite?.let { invite -> NewCode(invite, clipboard) }
            }
        }
        MembersBanner(state)
        MembersThumbBar(state, vm)
    }
}

@Composable
private fun MemberRow(
    member: MemberDto,
    state: MembersUiState,
    vm: MembersViewModel,
) {
    // The signed-in user's own row carries no role chip and no Remove: leaving is Settings › Leave
    // inventory, the one path that runs the inventory-gone rule of 6.8. Hidden, not disabled (3.3).
    val admin = state.isOwner && member.userId != state.meUserId
    Row(
        Modifier.fillMaxWidth().testTag(Tags.membersRow(member.userId)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(member.displayName, style = MaterialTheme.typography.body)
            Text(member.email, style = MaterialTheme.typography.bodySmall)
        }
        if (admin) {
            TextButton(
                onClick = { vm.cycleRole(member.userId) },
                enabled = state.busyUserId == null,
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.membersRole(member.userId)),
            ) { Text(member.role.value) }
            HoldToConfirm(
                onConfirmed = { vm.remove(member.userId) },
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.membersRemove(member.userId)),
                enabled = state.busyUserId == null,
            ) { Text("Remove") }
        } else {
            Text(member.role.value, Modifier.testTag(Tags.membersRole(member.userId)))
        }
    }
}

@Composable
private fun InviteRow(
    invite: InviteDto,
    state: MembersUiState,
    vm: MembersViewModel,
    clipboard: ClipboardManager,
) {
    Row(
        Modifier.fillMaxWidth().testTag(Tags.membersInvite(invite.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                invite.code,
                Modifier.testTag(Tags.membersInviteCode(invite.id)),
                style = MaterialTheme.typography.tagMono,
            )
            Text(inviteSubtitle(invite), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(
            onClick = { clipboard.setText(AnnotatedString(invite.code)) },
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.membersInviteCopy(invite.id)),
        ) { Text("Copy") }
        HoldToConfirm(
            onConfirmed = { vm.revokeInvite(invite.id) },
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.membersInviteRevoke(invite.id)),
            enabled = state.busyInviteId == null,
        ) { Text("Revoke") }
    }
}

private fun inviteSubtitle(invite: InviteDto): String {
    val uses = invite.maxUses?.let { "${invite.uses}/$it uses" } ?: "${invite.uses} uses"
    val expiry = invite.expiresAt?.let { "expires $it" } ?: "no expiry"
    return "${invite.role.value} · $uses · $expiry"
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
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_COPY),
            ) { Text("Copy") }
            TextButton(
                onClick = { shareText(invite.code) },
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_NEW_CODE_SHARE),
            ) { Text("Share") }
        }
    }
}

@Composable
private fun MembersBanner(state: MembersUiState) {
    val error = state.error ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            state.errorMessage ?: error.message,
            Modifier.testTag(Tags.MEMBERS_ERROR),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.body,
        )
        Text(error.code, Modifier.testTag(Tags.MEMBERS_ERROR_CODE), style = MaterialTheme.typography.bodySmall)
    }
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
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.MEMBERS_INVITE_ROLE),
            ) { Text("Role: ${state.inviteRole.wire}") }
            OutlinedTextField(
                value = state.expiryHours,
                onValueChange = vm::setExpiryHours,
                label = { Text("Expires in hours (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_EXPIRY),
            )
            OutlinedTextField(
                value = state.maxUses,
                onValueChange = vm::setMaxUses,
                label = { Text("Max uses (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.MEMBERS_INVITE_MAX_USES),
            )
            Button(
                onClick = vm::createInvite,
                enabled = !state.creating,
                modifier = Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(Tags.MEMBERS_INVITE_CONFIRM),
            ) { Text("Create invite") }
        } else {
            Button(
                onClick = vm::toggleCompose,
                modifier = Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(Tags.MEMBERS_INVITE_CREATE),
            ) { Text("Create invite") }
        }
    }
}
