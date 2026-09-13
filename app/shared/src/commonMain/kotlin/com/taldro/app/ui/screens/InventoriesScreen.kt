package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.vm.InventoriesEvent
import com.taldro.app.vm.InventoriesUiState
import com.taldro.app.vm.InventoriesViewModel

/**
 * Choose, create or join an inventory (spec 4.2). Every interactive node carries exactly one testTag; the rows
 * are qualified by the server id, which is what the Maestro flows select. `InventoriesUiState.canGoBack` false
 * means the app has no active inventory: the back target is hidden — never disabled (3.2) — and the screen says
 * why. That is the one pushed destination whose back target must not exist (redesign spec 2.4).
 */
@Composable
fun InventoriesScreen(
    vm: InventoriesViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.events.collect { if (it is InventoriesEvent.Selected) onDone() }
    }

    // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this screen keeps itself
    // off all three insets, as `Browse`, `Scan`, `Settings` and `Members` do. `statusBarsPadding`: the header
    // is the first child and would collide with the clock. `navigationBarsPadding`: **Create** and **Join with
    // a code** are the last children, inside the gesture strip. Before `imePadding`, which consumes what it
    // already paid; `imePadding` itself keeps the keyboard off the create-name and join-code fields' own
    // confirm buttons.
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.INVENTORIES_ROOT)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
    ) {
        ScreenHeader(
            title = "Inventories",
            backTag = Tags.INVENTORIES_BACK,
            onBack = onBack.takeIf { state.canGoBack },
        )
        InventoriesBody(state, vm, Modifier.weight(1f).padding(horizontal = 16.dp).padding(bottom = 16.dp))
    }
}

@Composable
private fun InventoriesBody(
    state: InventoriesUiState,
    vm: InventoriesViewModel,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        state.reason?.let { reason ->
            Text(text = reason, modifier = Modifier.testTag(Tags.INVENTORIES_REASON))
            TextButton(onClick = vm::dismissReason, modifier = Modifier.testTag(Tags.INVENTORIES_REASON_DISMISS)) {
                Text("Dismiss")
            }
        }

        if (!state.canGoBack) Text("Choose an inventory to continue")

        state.errorMessage?.let { message ->
            Text(text = message, modifier = Modifier.testTag(Tags.INVENTORIES_ERROR))
            // Unconditional: the error node always has its code sibling, so a flow asserts on the code, never on
            // copy, and never hangs waiting for a node that a particular error path happens not to render (9.3).
            Text(text = state.error?.code.orEmpty(), modifier = Modifier.testTag(Tags.INVENTORIES_ERROR_CODE))
        }

        if (state.empty) {
            Text("No inventories yet", modifier = Modifier.testTag(Tags.INVENTORIES_EMPTY))
        }

        LazyColumn(modifier = Modifier.weight(1f).testTag(Tags.INVENTORIES_LIST)) {
            items(state.inventories, key = { it.id }) { inventory ->
                TextButton(
                    onClick = { vm.select(inventory.id) },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag(Tags.inventoriesRow(inventory.id)),
                ) {
                    val mark = if (inventory.id == state.activeId) " ✓" else ""
                    Text(
                        text = "${inventory.name}$mark · ${inventory.role().wire} · ${inventory.itemCount}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        TextButton(onClick = vm::refresh, modifier = Modifier.testTag(Tags.INVENTORIES_REFRESH)) {
            Text("Refresh")
        }

        TextButton(onClick = vm::toggleCreate, modifier = Modifier.testTag(Tags.INVENTORIES_CREATE)) {
            Text("Create")
        }
        if (state.creating) {
            OutlinedTextField(
                value = state.createName,
                onValueChange = vm::setCreateName,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_CREATE_NAME),
            )
            Button(
                onClick = vm::create,
                enabled = !state.busy && state.createName.isNotBlank(),
                modifier = Modifier.testTag(Tags.INVENTORIES_CREATE_CONFIRM),
            ) {
                Text("Create inventory")
            }
        }

        TextButton(onClick = vm::toggleJoin, modifier = Modifier.testTag(Tags.INVENTORIES_JOIN)) {
            Text("Join with a code")
        }
        if (state.joining) {
            OutlinedTextField(
                value = state.joinCode,
                onValueChange = vm::setJoinCode,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_JOIN_CODE),
            )
            state.preview?.let { preview ->
                Text(
                    text = "${preview.inventoryName} · ${preview.role.value}",
                    modifier = Modifier.testTag(Tags.INVENTORIES_JOIN_PREVIEW),
                )
            }
            Button(
                onClick = vm::join,
                enabled = !state.busy && state.joinCode.isNotBlank(),
                modifier = Modifier.testTag(Tags.INVENTORIES_JOIN_CONFIRM),
            ) {
                Text("Join")
            }
        }
    }
}
