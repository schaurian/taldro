package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName
import com.taldro.app.vm.SettingsEvent
import com.taldro.app.vm.SettingsUiState
import com.taldro.app.vm.SettingsViewModel

/**
 * Spec 4.8. The `ThumbBar` owns the bottom 40 % and holds every primary and destructive action; the per-row
 * Revoke belongs to its row and is a 48 dp `HoldToConfirm` there (spec 3.3).
 *
 * The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so the screen keeps itself off
 * both bars — without `statusBarsPadding` the inventory name starts under the status bar, where Maestro reports
 * it as not visible, and without `navigationBarsPadding` **Sign out** sits in the navigation strip.
 */
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit,
    onHub: () -> Unit,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
    onLeft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) {
        vm.events.collect { event -> if (event is SettingsEvent.Left) onLeft() }
    }
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.SETTINGS_ROOT),
    ) {
        ScreenHeader(title = "Settings", backTag = Tags.SETTINGS_BACK, onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InventoryCard(state, vm, onHub, onMembers, onSwitch)
            HorizontalDivider()
            AccountSection(state, vm)
            HorizontalDivider()
            TokenSection(state, vm)
            HorizontalDivider()
            PreferenceSection(state, vm)
            Text(state.baseUrl, Modifier.testTag(Tags.SETTINGS_BASE_URL), style = MaterialTheme.typography.body)
            Text(
                state.version,
                Modifier.testTag(Tags.SETTINGS_VERSION),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SettingsBanner(state)
        SettingsThumbBar(state, vm)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InventoryCard(
    state: SettingsUiState,
    vm: SettingsViewModel,
    onHub: () -> Unit,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
) {
    Text(
        state.inventoryName.orEmpty(),
        Modifier.testTag(Tags.SETTINGS_INVENTORY_NAME),
        style = MaterialTheme.typography.itemName,
    )
    // 4.8: renaming is owner-only and hidden, not disabled, for anyone else (3.2). Empty means "unchanged",
    // so the field seeds itself from the active inventory the first time it is touched, like the display name.
    if (state.isOwner) {
        OutlinedTextField(
            value = state.inventoryNameDraft.ifEmpty { state.inventoryName.orEmpty() },
            onValueChange = vm::setInventoryName,
            label = { Text("Inventory name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_INVENTORY_NAME_FIELD),
        )
        FieldError(state, "name")
    }
    Text(state.role?.wire.orEmpty(), Modifier.testTag(Tags.SETTINGS_INVENTORY_ROLE))
    // Three worded links wrap rather than overflow: a `Row` would push the third one off a 400 dp screen.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            onClick = onHub,
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_HUB),
        ) { Text("Inventory hub") }
        TextButton(
            onClick = onMembers,
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_MEMBERS),
        ) { Text("Members & invites") }
        TextButton(
            onClick = onSwitch,
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_SWITCH),
        ) { Text("Switch inventory") }
    }
}

@Composable
private fun AccountSection(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    Text(state.savedDisplayName, Modifier.testTag(Tags.SETTINGS_DISPLAY_NAME), style = MaterialTheme.typography.body)
    OutlinedTextField(
        value = state.displayName,
        onValueChange = vm::setDisplayName,
        label = { Text("Display name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DISPLAY_NAME_FIELD),
    )
    FieldError(state, "display_name")
    OutlinedTextField(
        value = state.currentPassword,
        onValueChange = vm::setCurrentPassword,
        label = { Text("Current password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_PASSWORD_CURRENT),
    )
    FieldError(state, "current_password")
    OutlinedTextField(
        value = state.newPassword,
        onValueChange = vm::setNewPassword,
        label = { Text("New password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_PASSWORD_NEW),
    )
    FieldError(state, "new_password")
    if (state.passwordChanged) {
        Text("Password changed — your other devices were signed out", style = MaterialTheme.typography.bodySmall)
    }
    // 4.8: `DELETE /me` carries the current password, and the confirm itself is in the ThumbBar below.
    OutlinedTextField(
        value = state.deleteAccountPassword,
        onValueChange = vm::setDeleteAccountPassword,
        label = { Text("Password, to delete this account") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DELETE_ACCOUNT_PASSWORD),
    )
    FieldError(state, "password")
}

@Composable
private fun FieldError(
    state: SettingsUiState,
    field: String,
) {
    val message = state.fieldErrors[field] ?: return
    Text(
        message,
        Modifier.testTag(Tags.settingsFieldError(field)),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun TokenSection(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    Text("This account's devices", style = MaterialTheme.typography.titleMedium)
    state.tokens.forEach { token ->
        TokenRow(token, busy = state.busyTokenId == token.id, vm = vm)
    }
}

@Composable
private fun TokenRow(
    token: TokenDto,
    busy: Boolean,
    vm: SettingsViewModel,
) {
    Row(
        Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp).testTag(Tags.settingsToken(token.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (token.current) "${token.name} (this device)" else token.name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.body,
        )
        HoldToConfirm(
            onConfirmed = { vm.revokeToken(token.id) },
            modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.settingsTokenRevoke(token.id)),
            enabled = !busy,
        ) { Text(if (token.current) "Sign out" else "Revoke") }
    }
}

@Composable
private fun PreferenceSection(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    Row(Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Haptics", Modifier.weight(1f), style = MaterialTheme.typography.body)
        Switch(
            checked = state.hapticsEnabled,
            onCheckedChange = vm::setHaptics,
            modifier = Modifier.testTag(Tags.SETTINGS_HAPTICS),
        )
    }
    Row(Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Keep the screen on while scanning", Modifier.weight(1f), style = MaterialTheme.typography.body)
        Switch(
            checked = state.keepAwake,
            onCheckedChange = vm::setKeepAwake,
            modifier = Modifier.testTag(Tags.SETTINGS_KEEP_AWAKE),
        )
    }
    ThemeSection(state, vm)
}

/**
 * System / Light / Dark, the owner's request. Three nodes rather than one cycling chip, because a preference the
 * user reaches for once should not need two taps to land on the value they can already see. `System` is the
 * default and is what `TaldroApp` resolves through `isSystemInDarkTheme()`; the other two override it.
 *
 * The colours themselves are `theme/Color.kt`'s and are deliberately untouched here — a new palette is being
 * defined on the web side and Android will mirror it from a token file.
 */
@Composable
private fun ThemeSection(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    Text("Theme", style = MaterialTheme.typography.titleMedium)
    Text(
        state.theme.label,
        Modifier.testTag(Tags.SETTINGS_THEME),
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ThemeChoice.entries.forEach { choice ->
            FilterChip(
                selected = state.theme == choice,
                onClick = { vm.setTheme(choice) },
                label = { Text(choice.label) },
                modifier = Modifier.height(SECONDARY_TARGET_DP.dp).testTag(Tags.settingsTheme(choice)),
            )
        }
    }
}

@Composable
private fun SettingsBanner(state: SettingsUiState) {
    val error = state.error ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            state.errorMessage ?: error.message,
            Modifier.testTag(Tags.SETTINGS_ERROR),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.body,
        )
        Text(error.code, Modifier.testTag(Tags.SETTINGS_ERROR_CODE), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsThumbBar(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    ThumbBar {
        if (state.displayNameDirty) {
            Button(
                onClick = vm::saveDisplayName,
                enabled = !state.displayNameBusy,
                modifier =
                    Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(
                        Tags.SETTINGS_DISPLAY_NAME_SAVE,
                    ),
            ) { Text("Save name") }
        }
        if (state.passwordDirty) {
            Button(
                onClick = vm::savePassword,
                enabled = !state.passwordBusy,
                modifier = Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(Tags.SETTINGS_PASSWORD_SAVE),
            ) { Text("Change password") }
        }
        if (state.inventoryNameDirty) {
            Button(
                onClick = vm::saveInventoryName,
                enabled = !state.inventoryNameBusy,
                modifier =
                    Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(
                        Tags.SETTINGS_INVENTORY_NAME_SAVE,
                    ),
            ) { Text("Save inventory name") }
        }
        HoldToConfirm(
            onConfirmed = vm::leave,
            modifier = Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_LEAVE),
            enabled = !state.leaveBusy,
        ) { Text("Leave inventory") }
        // Owner only, and hidden for anyone else: deleting takes every item in the inventory with it (4.8).
        if (state.isOwner) {
            HoldToConfirm(
                onConfirmed = vm::deleteInventory,
                modifier =
                    Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp).testTag(
                        Tags.SETTINGS_DELETE_INVENTORY,
                    ),
                enabled = !state.deleteInventoryBusy,
            ) { Text("Delete this inventory and everything in it") }
        }
        Button(
            onClick = vm::signOut,
            enabled = !state.signOutBusy,
            modifier = Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).testTag(Tags.SETTINGS_SIGN_OUT),
        ) { Text("Sign out") }
        // Composed only once the password is typed, so the row cannot be held by accident.
        if (state.deleteAccountPassword.isNotEmpty()) {
            HoldToConfirm(
                onConfirmed = vm::deleteAccount,
                modifier = Modifier.fillMaxWidth().height(SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_DELETE_ACCOUNT),
                enabled = !state.deleteAccountBusy,
            ) { Text("Delete this account") }
        }
    }
}
