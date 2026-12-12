package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.VoiceCopy
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.Role
import com.taldro.app.plan.PlanCopy
import com.taldro.app.platform.FeedbackMail
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.platform.osVersion
import com.taldro.app.platform.platformName
import com.taldro.app.platform.rememberFileExporter
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.LegalLinks
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.TaldroOutlinedButton
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.nav.Sections
import com.taldro.app.ui.text.COUNTER_EXHAUSTED
import com.taldro.app.ui.text.PrintersCopy
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.NEXT_NUMBER_FIELD
import com.taldro.app.vm.NUMBERING_FIELD
import com.taldro.app.vm.PlanViewModel
import com.taldro.app.vm.REUSE_NUMBERS_FIELD
import com.taldro.app.vm.SettingsEvent
import com.taldro.app.vm.SettingsUiState
import com.taldro.app.vm.SettingsViewModel
import com.taldro.app.vm.TokensViewModel
import androidx.compose.ui.semantics.Role as SemanticsRole

/**
 * Spec 4.8, rebuilt to redesign spec 3.7: four grouped blocks, each an [AccountCard] (monochrome spec section 7)
 * under a 13/600 `onSurfaceVariant` heading, then a fifth under a heading in `error` — "These cannot be undone" —
 * and an About block. The `ThumbBar` keeps ONE control, **Sign out**; every Save and every destructive hold moved
 * next to the thing it acts on, which is what stopped the bar from being five stacked reds with no hierarchy.
 * A **Plan** group sits under *Your account* (#186) and the About block names the plan (plans plan, decided
 * question 3).
 *
 * The two rows that both read "Revoke" are fixed here and not by renaming them: a device row now carries its own
 * name at 18/600, a "This device" badge for `current`, and "last used 2 minutes ago · added 14 Mar" from
 * a token's `last_used_at` / `created_at` — both of which were already in `SettingsUiState.tokens` and rendered
 * nowhere at all.
 *
 * The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so the screen keeps itself off
 * all three insets in the order the shared rules fix: status bar, navigation bar, then the keyboard.
 */
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    tokens: TokensViewModel,
    plan: PlanViewModel,
    onBack: () -> Unit,
    onPlan: () -> Unit,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
    onLeft: () -> Unit,
    modifier: Modifier = Modifier,
    onPrinters: () -> Unit = {},
    section: String? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val tokenState by tokens.state.collectAsStateWithLifecycle()
    val planState by plan.state.collectAsStateWithLifecycle()
    // Each time Settings is shown, including on the way back from the plan screen after a redemption: the About
    // line below must be the plan the server holds now (plans plan, decided question 13).
    LaunchedEffect(plan) { plan.refresh() }
    val clipboard = LocalClipboardManager.current
    val tokenActions =
        TokensActions(
            revoke = tokens::revoke,
            openCreate = tokens::openCreate,
            cancelCreate = tokens::cancelCreate,
            setName = tokens::setName,
            setExpiry = tokens::setExpiry,
            setReadOnly = tokens::setReadOnly,
            create = tokens::create,
            markCopied = tokens::markCopied,
            dismissSecret = tokens::dismissSecret,
        )
    LaunchedEffect(vm, tokens) {
        vm.events.collect { event ->
            when (event) {
                is SettingsEvent.Left -> onLeft()
                // The password change revoked every other token; the list below is a screenshot of a moment
                // that has passed.
                is SettingsEvent.TokensStale -> tokens.refresh()
            }
        }
    }
    // Two screens off one view model (review r1, #19): the hub's **Inventory settings** opens this inventory's,
    // and **Your account** opens the account's, with Sign out at its foot. They used to be one long page that
    // mixed both and ended at a Sign out pinned under every inventory setting.
    val account = section == Sections.ACCOUNT
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.SETTINGS_ROOT),
    ) {
        ScreenHeader(
            title = if (account) ACCOUNT_TITLE else INVENTORY_SETTINGS_TITLE,
            backTag = Tags.SETTINGS_BACK,
            onBack = onBack,
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(GROUP_GAP_DP.dp),
        ) {
            settingsGroups(section).forEach { group ->
                SettingsPartBlock(
                    group = group,
                    state = state,
                    vm = vm,
                    plan = planState.plan,
                    onPlan = onPlan,
                    tokens = { TokensBlock(tokenState, tokenActions, clipboard) },
                    onMembers = onMembers,
                    onSwitch = onSwitch,
                    onPrinters = onPrinters,
                )
            }
        }
        SettingsBanner(state)
        if (signsOutHere(section)) ThumbBar { SignOutButton(busy = state.signOutBusy, onClick = vm::signOut) }
    }
}

/** The two screens' names, the same words as the hub tiles that open them and as the web (review r1, #7). */
const val INVENTORY_SETTINGS_TITLE = "Inventory settings"
const val ACCOUNT_TITLE = "Account"

/** The label over System / Light / Dark. */
const val THEME_LABEL = "Theme"

/** The groups the two screens are made of. */
enum class SettingsPart { ACCOUNT, PLAN, DEVICES, AI, APPEARANCE, DELETE_ACCOUNT, ABOUT, INVENTORY, INVENTORY_DANGER }

/**
 * Which groups a `SettingsRoute.section` shows, top to bottom: the account's on Account, the inventory's on
 * Inventory settings, and never one screen's group on the other (review r1, #19).
 */
fun settingsGroups(section: String?): List<SettingsPart> =
    if (section == Sections.ACCOUNT) {
        listOf(
            SettingsPart.ACCOUNT,
            SettingsPart.PLAN,
            SettingsPart.DEVICES,
            SettingsPart.AI,
            SettingsPart.APPEARANCE,
            SettingsPart.DELETE_ACCOUNT,
            SettingsPart.ABOUT,
        )
    } else {
        listOf(SettingsPart.INVENTORY, SettingsPart.INVENTORY_DANGER)
    }

/** Sign out is the account's, at the foot of Account, and not under an inventory's settings. */
fun signsOutHere(section: String?): Boolean = section == Sections.ACCOUNT

/**
 * One block: a 13/600 section label in `--muted-foreground`, then an [AccountCard]. The heading is outside the
 * card, because a heading inside one reads as its first row.
 */
@Composable
private fun SettingsGroup(
    heading: String,
    headingColor: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            heading,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelMedium,
            color = if (headingColor == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else headingColor,
        )
        AccountCard(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(CARD_PAD_DP.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

/**
 * A card of the account and admin screens (docs/design/theme.md section 7): `--card` with a 1 dp `--border`
 * edge at the 16 radius and no shadow. In dark the `--card` step (#0A0A0A) and the #333333 edge are the elevation,
 * since a shadow is invisible on black. Never `surfaceContainer`: that is `--popover`, the sheet step.
 */
@Composable
internal fun AccountCard(
    modifier: Modifier = Modifier,
    border: BorderStroke = BorderStroke(1.dp, MaterialTheme.extended.border),
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        border = border,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier,
        content = content,
    )
}

/**
 * The Secondary button's edge (spec section 3): 1.5 dp of `--foreground`, not M3's 1 dp `outline`. Disabled, the
 * edge is the foreground at 12 %, as the spec's Disabled row says.
 */
@Composable
fun accountOutlineBorder(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(OUTLINE_DP.dp, if (enabled) ink else ink.copy(alpha = DISABLED_EDGE_ALPHA))
}

/**
 * The spec's progress bar (section 6): 6 dp tall, a 3 dp radius, a `--foreground` fill on the `--divider` track,
 * without M3's gap and stop dot. [progress] null is the indeterminate bar.
 */
@Composable
internal fun AccountProgressBar(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
) {
    val shaped = modifier.height(BAR_DP.dp).clip(RoundedCornerShape(BAR_RADIUS_DP.dp))
    val ink = MaterialTheme.colorScheme.onSurface
    val track = MaterialTheme.extended.chartTrack
    if (progress == null) {
        LinearProgressIndicator(
            modifier = shaped,
            color = ink,
            trackColor = track,
            strokeCap = StrokeCap.Butt,
            gapSize = 0.dp,
        )
    } else {
        LinearProgressIndicator(
            progress = progress,
            modifier = shaped,
            color = ink,
            trackColor = track,
            strokeCap = StrokeCap.Butt,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

/**
 * A segmented control (spec section 4): a `--muted` track, the selected segment in `segmentSelected` (the page
 * colour in light, #333333 in dark) with its label at 600. Each segment is `selectable` in one `selectableGroup`,
 * so a screen reader hears "selected" on one of them and the tags stay one node per option.
 */
@Composable
fun <T> AccountSegments(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The inset is drawn INSIDE each segment, not around the row: the touch target is the whole 48 dp track
    // height, and only the selected pill is the 40 dp inside it. With the inset outside, each segment laid out
    // at 40 dp, under the 48 dp floor (the accessibility audit caught it once Home and Browse used this control).
    Row(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = (SEGMENT_INSET_DP / 2f).dp)
            .selectableGroup(),
    ) {
        options.forEach { option ->
            val on = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .selectable(selected = on, role = SemanticsRole.RadioButton, onClick = { onSelect(option) })
                    .testTag(tag(option))
                    .padding(vertical = SEGMENT_INSET_DP.dp, horizontal = (SEGMENT_INSET_DP / 2f).dp)
                    .clip(RoundedCornerShape(SEGMENT_RADIUS_DP.dp))
                    .background(if (on) MaterialTheme.extended.segmentSelected else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** An `outlineVariant` rule between two rows of one block (3.7); never between two blocks — those are 24 dp apart. */
@Composable
internal fun BlockDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InventoryBlock(
    state: SettingsUiState,
    vm: SettingsViewModel,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
    onPrinters: () -> Unit,
) {
    Text(
        state.inventoryName.orEmpty(),
        Modifier.testTag(Tags.SETTINGS_INVENTORY_NAME),
        style = MaterialTheme.typography.titleMedium,
    )
    // The role in words, not the wire enum a bare `Text(role.wire)` printed (3.7).
    Text(
        roleSentence(state.role),
        Modifier.testTag(Tags.SETTINGS_INVENTORY_ROLE),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // 4.8: renaming is owner-only and hidden, not disabled, for anyone else (3.2). Empty means "unchanged",
    // so the field seeds itself from the active inventory the first time it is touched, like the display name.
    if (state.isOwner) {
        BlockDivider()
        FieldLabel("Inventory name")
        OutlinedTextField(
            value = state.inventoryNameDraft.ifEmpty { state.inventoryName.orEmpty() },
            onValueChange = vm::setInventoryName,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().labelled("Inventory name").testTag(Tags.SETTINGS_INVENTORY_NAME_FIELD),
        )
        FieldError(state, "name")
        OutlinedButton(
            onClick = vm::saveInventoryName,
            enabled = state.inventoryNameDirty && !state.inventoryNameBusy,
            shape = MaterialTheme.shapes.medium,
            border = accountOutlineBorder(enabled = state.inventoryNameDirty && !state.inventoryNameBusy),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_INVENTORY_NAME_SAVE),
        ) { Text("Save name") }
        BlockDivider()
        NumberingBlock(state, vm)
    }
    BlockDivider()
    // Two worded links wrap rather than overflow. No "Inventory hub" link: Back is the way to the hub, and the
    // name was used nowhere else (review r1, #7).
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            onClick = onMembers,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_MEMBERS),
        ) { Text("People") }
        TextButton(
            onClick = onSwitch,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_SWITCH),
        ) { Text("Switch inventory") }
    }
    // BELOW the three links, not above them. Above, the export row and its helper line pushed
    // "People", "Inventory hub" and "Switch inventory" past the bottom of the screen, and
    // `BackTargetsTest.every_pushed_destination_has_a_back_target_that_pops_one_entry` timed out
    // waiting for Members after a tap that landed on nothing. A control nobody can reach is worse
    // than one further down the page.
    BlockDivider()
    ExportRow(state, vm)
    // #377, owners: BELOW the three links for the reason the export row is -- thirteen terms above them pushed
    // "People" off the screen, and `BackTargetsTest` tapped nothing.
    if (state.isOwner) {
        BlockDivider()
        WarrantyBlock(
            months = state.warrantyMonths,
            canSave = state.canSaveWarranty,
            onPick = vm::setWarrantyMonths,
            onSave = vm::saveWarranty,
        )
    }
    if (state.isOwner) BlockDivider()
    PrintersRow(isOwner = state.isOwner, onOpen = onPrinters)
}

/**
 * Printers live in the app's own Printers screen (Inventory hub > Printers, #420); this row is the second door
 * into it, as the web's settings page has a Printers card. Owners only, as on the web (parity #9): only an owner
 * can set a printer up, so the row is noise to anyone else, who still reaches the screen from the hub.
 */
@Composable
fun PrintersRow(
    isOwner: Boolean,
    onOpen: () -> Unit,
) {
    if (!isOwner) return
    Text(
        PrintersCopy.HUB_SENTENCE,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(
        onClick = onOpen,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_PRINTERS_OPEN),
    ) { Text(PrintersCopy.OPEN_PRINTERS) }
}

/**
 * Export (export design, "Clients"). For EVERY member and not only for an owner: a viewer already
 * reads every item, tag, number and photograph this file holds, so there is nothing here they could
 * not fetch one at a time -- this only saves them doing it. The helper text is the web's, word for
 * word, because the two screens describe the same file.
 *
 * The status line stays until the next export replaces it. The design asks for a snackbar; this app
 * has no snackbar host and no dialogs at all (spec 3.3), and a message that removes itself after a
 * few seconds is one nobody who looked away can read and one no Maestro flow can assert.
 */
@Composable
private fun ExportRow(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    val exporter = rememberFileExporter()
    OutlinedButton(
        onClick = { vm.exportInventory(exporter) },
        enabled = !state.exportBusy,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(enabled = !state.exportBusy),
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .testTag(Tags.SETTINGS_EXPORT),
    ) { Text("Export inventory") }
    Text(
        "Everything in this inventory as one zip file: items, photos, numbers, trash.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    state.exportStatus?.let { status ->
        Text(
            status,
            Modifier.testTag(Tags.SETTINGS_EXPORT_STATUS),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The inventory's NUMBERING (API section 9), the owner's two sentences turned into three controls:
 * "every item added gets a number uniq id starting from 000-000", and "every id is only used once. So if
 * something gets deleted, the number is still taken. That can be changed though also in the settings."
 *
 * Owner-only and HIDDEN — not disabled — for anyone else, which is 3.2's rule and the same one the rename
 * above follows: `PATCH /inventories/{inv}` is owner work, and a control that is not offered is a 403 that
 * cannot happen. The view model refuses anyway, because the role is recomputed from `active.current` and can
 * change with this block open.
 */
@Composable
private fun NumberingBlock(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    Text(
        "Numbering",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SwitchRow(
        label = "Number new items automatically",
        checked = state.numberingAuto,
        tag = Tags.SETTINGS_NUMBERING_AUTO,
        onChange = vm::setNumberingAuto,
    )
    Text(
        "Every item added gets the next free number, 000-000 upwards.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FieldError(state, NUMBERING_FIELD)
    // A plain box over the counter's integer, with the number it renders shown under it: the setting is
    // `next_number`, and `000-042` is what the owner will actually read off the next label.
    FieldLabel("Next number")
    OutlinedTextField(
        value = state.nextNumberDraft,
        onValueChange = vm::setNextNumber,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = MaterialTheme.shapes.medium,
        supportingText = { Text(nextNumberSupport(state)) },
        isError = state.nextNumber == null,
        modifier = Modifier.fillMaxWidth().labelled("Next number").testTag(Tags.SETTINGS_NEXT_NUMBER),
    )
    FieldError(state, NEXT_NUMBER_FIELD)
    SwitchRow(
        label = "Numbers of deleted items stay taken",
        checked = state.numbersStayTaken,
        tag = Tags.SETTINGS_REUSE_NUMBERS,
        onChange = vm::setNumbersStayTaken,
    )
    Text(
        "Off, a number can be used again once its item is gone from the trash.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FieldError(state, REUSE_NUMBERS_FIELD)
    OutlinedButton(
        onClick = vm::saveNumbering,
        enabled = state.canSaveNumbering,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(enabled = state.canSaveNumbering),
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_NUMBERING_SAVE),
    ) { Text(if (state.numberingBusy) "Saving…" else "Save numbering") }
}

/**
 * The line under the counter box: the number it renders, the end of the counter in words, or what the box will
 * take. Never a blank line — an integer with nothing under it is the setting nobody could read back.
 */
private fun nextNumberSupport(state: SettingsUiState): String =
    when {
        state.nextNumberPreview != null -> "Next: ${state.nextNumberPreview}"
        state.nextNumber != null -> "Every number up to 999-999 is used."
        else -> "A whole number from 0 to $COUNTER_EXHAUSTED."
    }

/** The same vocabulary the hub's summary and the member rows use, so one set of words covers all three (3.7). */
private fun roleSentence(role: Role?): String =
    when (role) {
        Role.OWNER -> "You are the owner"
        Role.EDITOR -> "You can edit"
        Role.VIEWER -> "You can view"
        null -> ""
    }

/** What [AccountBlock] can do, as lambdas, so a screen test can draw it without a view model. */
@Suppress("LongParameterList") // One lambda per control, as `SignInActions`.
class AccountBlockActions(
    val setDisplayName: (String) -> Unit,
    val saveDisplayName: () -> Unit,
    val setNewEmail: (String) -> Unit,
    val setEmailPassword: (String) -> Unit,
    val changeEmail: () -> Unit,
    val resendVerification: () -> Unit,
    val setCurrentPassword: (String) -> Unit,
    val setNewPassword: (String) -> Unit,
    val savePassword: () -> Unit,
) {
    companion object {
        fun of(vm: SettingsViewModel): AccountBlockActions =
            AccountBlockActions(
                setDisplayName = vm::setDisplayName,
                saveDisplayName = vm::saveDisplayName,
                setNewEmail = vm::setNewEmail,
                setEmailPassword = vm::setEmailPassword,
                changeEmail = vm::changeEmail,
                resendVerification = vm::resendVerification,
                setCurrentPassword = vm::setCurrentPassword,
                setNewPassword = vm::setNewPassword,
                savePassword = vm::savePassword,
            )
    }
}

/**
 * Who you are, then the account's three forms in the web's order (review r2): display name, email, password --
 * `AccountPage.tsx` reads the same way, so a person who knows one client finds things where they expect them
 * on the other.
 */
@Composable
fun AccountBlock(
    state: SettingsUiState,
    actions: AccountBlockActions,
) {
    // `GET /me` has been fetched on every restore since task 4 and its address was rendered nowhere (3.7).
    Text(
        state.email,
        Modifier.testTag(Tags.SETTINGS_EMAIL),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        state.savedDisplayName,
        Modifier.testTag(Tags.SETTINGS_DISPLAY_NAME),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    BlockDivider()
    FieldLabel("Display name")
    OutlinedTextField(
        value = state.displayName,
        onValueChange = actions.setDisplayName,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().labelled("Display name").testTag(Tags.SETTINGS_DISPLAY_NAME_FIELD),
    )
    FieldError(state, "display_name")
    OutlinedButton(
        onClick = actions.saveDisplayName,
        enabled = state.displayNameDirty && !state.displayNameBusy,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(enabled = state.displayNameDirty && !state.displayNameBusy),
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_DISPLAY_NAME_SAVE),
    ) { Text("Save name") }
    BlockDivider()
    // Whether that address works, then how to change it: the block reads top-down.
    EmailBlock(
        state = state,
        onNewEmail = actions.setNewEmail,
        onPassword = actions.setEmailPassword,
        onSubmit = actions.changeEmail,
        onResend = actions.resendVerification,
    )
    BlockDivider()
    FieldLabel(AuthCopy.CURRENT_PASSWORD_LABEL)
    OutlinedTextField(
        value = state.currentPassword,
        onValueChange = actions.setCurrentPassword,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        visualTransformation = PasswordVisualTransformation(),
        modifier =
            Modifier
                .fillMaxWidth()
                .labelled(AuthCopy.CURRENT_PASSWORD_LABEL)
                .testTag(Tags.SETTINGS_PASSWORD_CURRENT),
    )
    FieldError(state, "current_password")
    FieldLabel("New password")
    OutlinedTextField(
        value = state.newPassword,
        onValueChange = actions.setNewPassword,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().labelled("New password").testTag(Tags.SETTINGS_PASSWORD_NEW),
    )
    FieldError(state, "new_password")
    if (state.passwordChanged) {
        Text(
            "Password changed — your other devices were signed out",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedButton(
        onClick = actions.savePassword,
        enabled = state.passwordDirty && !state.passwordBusy,
        shape = MaterialTheme.shapes.medium,
        border = accountOutlineBorder(enabled = state.passwordDirty && !state.passwordBusy),
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_PASSWORD_SAVE),
    ) { Text("Change password") }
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

/**
 * The AI block (spec "Privacy copy"). Composed only where the server has AI, so a self-hosted instance without
 * a provider has no heading, no switch and no paragraph about sending photographs anywhere -- because it does
 * not send them anywhere.
 *
 * The order is the order of the questions: what will happen automatically, how much of it is left, where the
 * photographs go. The paragraph is last because it is the longest and the least often read, and first it
 * pushed the switch off a short screen's first fold.
 */
@Composable
fun SettingsAiBlock(
    state: SettingsUiState,
    onAutoDraft: (Boolean) -> Unit,
    onSpeak: (Boolean) -> Unit,
    onAiConsent: (Boolean) -> Unit = {},
) {
    // The permission first: everything below it is about what AI does once it is allowed. Drawn only once
    // `GET /me/ai` has said which it is -- never a guessed "off" that a tap would turn into a grant.
    state.aiConsent?.let { on -> SwitchRow(AiCopy.CONSENT_LABEL, on, Tags.SETTINGS_AI_CONSENT, onAiConsent) }
    SwitchRow(AiCopy.SWITCH, state.autoDraft, Tags.SETTINGS_AI_AUTODRAFT, onAutoDraft)
    // Beside the draft switch and not in a group of its own: both are "what should AI do without being asked
    // each time", and the privacy paragraph below covers the pair. Composed wherever the block is, including
    // on a server with ask and no drafts -- speaking is the PHONE's, not the server's, so it is never gated on
    // a capability; what is gated is the screen that has anything to speak.
    SwitchRow(VoiceCopy.SPEAK_SWITCH, state.speakAnswers, Tags.SETTINGS_AI_SPEAK, onSpeak)
    state.aiCounter?.let { counter ->
        Text(
            counter,
            Modifier.testTag(Tags.SETTINGS_AI_COUNTER),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.aiGeneric) {
        Text(
            AiCopy.GENERIC_MODEL,
            Modifier.testTag(Tags.SETTINGS_AI_GENERIC),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    BlockDivider()
    Text(
        state.aiPrivacy,
        Modifier.testTag(Tags.SETTINGS_AI_PRIVACY),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AppearanceBlock(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    ThemeRow(state, vm)
    BlockDivider()
    SwitchRow("Haptics", state.hapticsEnabled, Tags.SETTINGS_HAPTICS, vm::setHaptics)
    SwitchRow("Keep the screen on while scanning", state.keepAwake, Tags.SETTINGS_KEEP_AWAKE, vm::setKeepAwake)
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit,
) {
    ToggleRow(
        label = label,
        checked = checked,
        onCheckedChange = onChange,
        tag = tag,
        modifier = Modifier.fillMaxWidth(),
        labelFirst = true,
        labelStyle = MaterialTheme.typography.body,
    )
}

/**
 * System / Light / Dark, the owner's request, as the spec's segmented control ([AccountSegments]). Three nodes
 * rather than one cycling chip, because a preference the user reaches for once should not need two taps to land on
 * the value they can already see. `System` is the default and is what `TaldroApp` resolves through
 * `isSystemInDarkTheme()`; the other two override it.
 */
@Composable
private fun ThemeRow(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    // The control's name, not its value again: the segment below already shows which one is on.
    Box(Modifier.testTag(Tags.SETTINGS_THEME)) { FieldLabel(THEME_LABEL) }
    AccountSegments(
        options = ThemeChoice.entries,
        selected = state.theme,
        label = { it.label },
        tag = { Tags.settingsTheme(it) },
        onSelect = vm::setTheme,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The three writes that cannot be taken back, under one heading in `error` rather than scattered through a bar
 * (3.7). Every one is a hold; there are no confirmation dialogs anywhere in this app (spec 3.3). The account
 * delete keeps its password field, because `DELETE /me` requires `DeleteMeRequest.password` — and the control
 * stays disabled until a password is typed, so the row cannot be held by accident.
 */
@Composable
private fun InventoryDangerBlock(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    HoldToConfirm(
        label = "Leave inventory",
        destructive = true,
        onConfirm = vm::leave,
        enabled = !state.leaveBusy,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_LEAVE),
    )
    // Owner only, and hidden for anyone else: deleting takes every item in the inventory with it (4.8).
    if (state.isOwner) {
        HoldToConfirm(
            label = "Delete this inventory and everything in it",
            destructive = true,
            onConfirm = vm::deleteInventory,
            enabled = !state.deleteInventoryBusy,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DELETE_INVENTORY),
        )
    }
}

/** The web's danger-zone title for the same block (`AccountPage.tsx`). */
const val DELETE_ACCOUNT_HEADING = "Delete your account"

/** The web's two paragraphs, word for word: what `DELETE /me` removes, and when it refuses (409 `last_owner`). */
const val DELETE_ACCOUNT_WHAT =
    "Your account goes, with its tokens, its memberships and the invites you sent. Inventories with another " +
        "owner stay, and you are removed from them. This cannot be undone."
const val DELETE_ACCOUNT_REFUSED =
    "Deletion is refused while you are the only owner of an inventory: make somebody else an owner there, or " +
        "delete that inventory, first."
const val DELETE_ACCOUNT_LABEL = "Delete my account"
const val DELETE_ACCOUNT_PASSWORD_LABEL = "Password, to delete this account"

/**
 * The account's half of the old danger block, on the Account screen (review r2, P1-3): the web's explanation
 * first, then the password `DELETE /me` requires, then the hold. The hold is ALWAYS there and stays disabled
 * until a password is typed -- a control that appeared only after typing hid what the field was for, and a
 * disabled one still cannot be held by accident.
 */
@Composable
fun AccountDangerBlock(
    state: SettingsUiState,
    onPassword: (String) -> Unit,
    onDelete: () -> Unit,
) {
    Text(DELETE_ACCOUNT_WHAT, style = MaterialTheme.typography.bodyMedium)
    Text(DELETE_ACCOUNT_REFUSED, style = MaterialTheme.typography.bodyMedium)
    FieldLabel(DELETE_ACCOUNT_PASSWORD_LABEL)
    OutlinedTextField(
        value = state.deleteAccountPassword,
        onValueChange = onPassword,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        visualTransformation = PasswordVisualTransformation(),
        modifier =
            Modifier
                .fillMaxWidth()
                .labelled(DELETE_ACCOUNT_PASSWORD_LABEL)
                .testTag(Tags.SETTINGS_DELETE_ACCOUNT_PASSWORD),
    )
    FieldError(state, "password")
    HoldToConfirm(
        label = DELETE_ACCOUNT_LABEL,
        destructive = true,
        onConfirm = onDelete,
        enabled = state.deleteAccountPassword.isNotEmpty() && !state.deleteAccountBusy,
        modifier = Modifier.fillMaxWidth().testTag(Tags.SETTINGS_DELETE_ACCOUNT),
    )
}

/**
 * Two labelled values in two columns, instead of two orphaned strings at the bottom of a scroll (3.7) -- and,
 * since #186, the plan: the spec's "About on both clients gains the one line". [planAbout] is the same About line
 * the Plan group shows, from the same `planView`, so the two cannot disagree; null composes no row.
 */
@Composable
private fun AboutBlock(
    state: SettingsUiState,
    planAbout: String?,
) {
    AboutRow("Connected to", state.baseUrl, Tags.SETTINGS_BASE_URL)
    AboutRow("Version", state.version, Tags.SETTINGS_VERSION)
    planAbout?.let { AboutRow(PlanCopy.PLAN_CARD_TITLE, it, Tags.SETTINGS_ABOUT_PLAN) }
    FeedbackRow(state.version)
    LegalLinks()
}

/**
 * "Help & feedback": opens the reader's own mail app on a draft to us, with the version, the platform and the
 * OS version already in it (`FeedbackMail.mailto`). The app sends nothing itself. A phone with no mail app has
 * nothing to open the link with -- Android throws for it -- so the address is printed beside the button too.
 */
@Composable
private fun FeedbackRow(version: String) {
    val uri = LocalUriHandler.current
    Column {
        TextButton(
            onClick = { runCatching { uri.openUri(FeedbackMail.mailto(version, platformName(), osVersion())) } },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_FEEDBACK),
        ) { Text(FeedbackMail.LABEL) }
        Text(
            FeedbackMail.SENTENCE,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AboutRow(
    label: String,
    value: String,
    tag: String,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.width(ABOUT_LABEL_DP.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, Modifier.weight(1f).testTag(tag), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingsBanner(state: SettingsUiState) {
    val error = state.error ?: return
    ErrorLine(
        error = error,
        message = state.errorMessage,
        tag = Tags.SETTINGS_ERROR,
        codeTag = Tags.SETTINGS_ERROR_CODE,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
    )
}

private const val GUTTER_DP = 16
private const val GROUP_GAP_DP = 24
private const val CARD_PAD_DP = 12
private const val ABOUT_LABEL_DP = 120
private const val OUTLINE_DP = 1.5f
private const val DISABLED_EDGE_ALPHA = 0.12f
private const val BAR_DP = 6
private const val BAR_RADIUS_DP = 3
private const val SEGMENT_INSET_DP = 4
private const val SEGMENT_RADIUS_DP = 8

/**
 * Settings' bottom action. Secondary, not the filled primary (release polish 2026-12-08): leaving is not what this
 * screen is for, and the web's Sign out is the outlined button too. Full width at the primary height, so it stays
 * the thumb's target.
 */
@Composable
fun SignOutButton(
    busy: Boolean,
    onClick: () -> Unit,
) {
    TaldroOutlinedButton(
        onClick = onClick,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.SETTINGS_SIGN_OUT),
    ) { Text("Sign out") }
}

/** One of the groups [settingsGroups] names, drawn: one branch per group, which is all its complexity is. */
@Suppress("CyclomaticComplexMethod")
@Composable
private fun SettingsPartBlock(
    group: SettingsPart,
    state: SettingsUiState,
    vm: SettingsViewModel,
    plan: PlanDto?,
    onPlan: () -> Unit,
    tokens: @Composable () -> Unit,
    onMembers: () -> Unit,
    onSwitch: () -> Unit,
    onPrinters: () -> Unit,
) {
    when (group) {
        SettingsPart.ACCOUNT ->
            SettingsGroup("Your account", modifier = Modifier.testTag(Tags.SETTINGS_ACCOUNT_BLOCK)) {
                AccountBlock(state, AccountBlockActions.of(vm))
            }
        // Only once `GET /me/plan` has answered: while loading, in the contract's 501 window and after
        // a failure there is no About line to show, and a heading over nothing is a promise.
        SettingsPart.PLAN ->
            plan?.let { current ->
                SettingsGroup(
                    PlanCopy.PLAN_CARD_TITLE,
                    modifier = Modifier.testTag(Tags.SETTINGS_PLAN_BLOCK),
                ) { SettingsPlanBlock(current, onOpen = onPlan) }
            }
        SettingsPart.DEVICES ->
            SettingsGroup(AuthCopy.TOKENS_HEADING) { tokens() }
        // EITHER capability composes the block: a server with ask and no drafts still has AI
        // settings, and a server with neither has no heading at all.
        SettingsPart.AI ->
            if (state.aiDrafts || state.aiAsk) {
                SettingsGroup(AiCopy.AI_CARD_TITLE, modifier = Modifier.testTag(Tags.SETTINGS_AI_BLOCK)) {
                    SettingsAiBlock(state, vm::setAutoDraft, vm::setSpeakAnswers, vm::setAiConsent)
                }
            }
        SettingsPart.APPEARANCE -> SettingsGroup("Appearance") { AppearanceBlock(state, vm) }
        SettingsPart.DELETE_ACCOUNT ->
            SettingsGroup(DELETE_ACCOUNT_HEADING, headingColor = MaterialTheme.colorScheme.error) {
                AccountDangerBlock(state, vm::setDeleteAccountPassword, vm::deleteAccount)
            }
        SettingsPart.ABOUT ->
            SettingsGroup("About") { AboutBlock(state, plan?.let { PlanCopy.planView(it).about }) }
        SettingsPart.INVENTORY ->
            SettingsGroup("This inventory") { InventoryBlock(state, vm, onMembers, onSwitch, onPrinters) }
        SettingsPart.INVENTORY_DANGER ->
            SettingsGroup(
                if (state.isOwner) "Leave or delete" else "Leave",
                headingColor = MaterialTheme.colorScheme.error,
            ) { InventoryDangerBlock(state, vm) }
    }
}

/**
 * A field's label, ABOVE the field (review r1, #19): Material's floating label sits inside an empty box and reads
 * as a placeholder -- the password boxes on Settings looked pre-filled with their own names. [labelled] gives the
 * field the same words as its accessible name, so a screen reader still hears what the box is for.
 */
@Composable
internal fun FieldLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal fun Modifier.labelled(text: String): Modifier = semantics { contentDescription = text }
