package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.ReceiptDocument
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.readAll
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QuantityStepper
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.ToggleKind
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.text.formatDate
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PurchaseCopy
import com.taldro.app.vm.RECEIPT_LIMIT_ERROR
import com.taldro.app.vm.ReceiptCopy
import com.taldro.app.vm.ReceiptEvent
import com.taldro.app.vm.ReceiptLimits
import com.taldro.app.vm.ReceiptPhase
import com.taldro.app.vm.ReceiptRow
import com.taldro.app.vm.ReceiptUiState
import com.taldro.app.vm.ReceiptViewModel
import com.taldro.app.vm.Saved
import com.taldro.app.vm.formatMoney
import com.taldro.app.vm.rowWarranty
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/**
 * Everything the receipt surfaces can do, as plain lambdas, so a Compose test and the accessibility audit
 * compose [ReceiptBody] without a view model.
 */
@Suppress("LongParameterList")
class ReceiptActions(
    val pick: () -> Unit = {},
    val setPasted: (String) -> Unit = {},
    val read: () -> Unit = {},
    val stop: () -> Unit = {},
    val byHand: () -> Unit = {},
    val setShop: (String) -> Unit = {},
    val setDate: (String) -> Unit = {},
    val setCurrency: (String) -> Unit = {},
    val setTotal: (String) -> Unit = {},
    val setKeep: (Boolean) -> Unit = {},
    val toggleNotAdded: () -> Unit = {},
    val setTicked: (Int, Boolean) -> Unit = { _, _ -> },
    val setRowName: (Int, String) -> Unit = { _, _ -> },
    val setRowQuantity: (Int, Int) -> Unit = { _, _ -> },
    val setRowPrice: (Int, String) -> Unit = { _, _ -> },
    val setAttach: (Int, Boolean) -> Unit = { _, _ -> },
    val changePlace: () -> Unit = {},
    val save: () -> Unit = {},
    val saveToItem: () -> Unit = {},
    val discard: () -> Unit = {},
    val keepEditing: () -> Unit = {},
)

/**
 * Read a receipt (#377, spec flow steps 2-6): choose or paste, **Read with AI**, the review, **Save n**. The words
 * are all `ReceiptCopy`'s, which is the web's table; the rules are the view model's. Back cancels a wait, closes
 * the place picker, or asks before a review with unsaved rows is thrown away.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun ReceiptScreen(
    vm: ReceiptViewModel,
    picker: FilePicker,
    onLeave: () -> Unit,
    onDone: (itemId: String?, parentId: String?) -> Unit,
    onByHand: (itemId: String?, parentId: String?) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is ReceiptEvent.Done -> onDone(event.itemId, event.parentId)
                ReceiptEvent.Leave -> onLeave()
                is ReceiptEvent.ByHand -> onByHand(event.itemId, event.parentId)
            }
        }
    }
    BackHandler { vm.leave() }
    val picks = state.placePicker
    if (picks != null) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            PlacePicker(
                picks,
                PlacePickerActions(
                    setQuery = vm::setPlaceQuery,
                    pick = { p: PlacePick -> vm.pickPlace(p) },
                    confirm = vm::confirmPlace,
                    cancel = vm::closePlacePicker,
                ),
                Modifier.weight(1f),
            )
        }
        return
    }
    ReceiptBody(
        state = state,
        actions =
            ReceiptActions(
                pick = {
                    scope.launch {
                        val handle = picker.open(state.pickTypes) ?: return@launch
                        vm.picked(handle.readAll(PICK_READ_LIMIT))
                    }
                },
                setPasted = vm::setPasted,
                read = vm::read,
                stop = vm::stopReading,
                byHand = vm::byHand,
                setShop = vm::setShop,
                setDate = vm::setDate,
                setCurrency = vm::setCurrency,
                setTotal = vm::setTotal,
                setKeep = vm::setKeep,
                toggleNotAdded = vm::toggleNotAdded,
                setTicked = vm::setTicked,
                setRowName = vm::setRowName,
                setRowQuantity = vm::setRowQuantity,
                setRowPrice = vm::setRowPrice,
                setAttach = vm::setAttach,
                changePlace = vm::openPlacePicker,
                save = vm::save,
                saveToItem = vm::saveToItem,
                discard = vm::discard,
                keepEditing = vm::keepEditing,
            ),
        onBack = vm::leave,
    )
}

/** The whole screen as a function of its state: what the audit and `ReceiptScreenTest` compose. */
@Composable
fun ReceiptBody(
    state: ReceiptUiState,
    actions: ReceiptActions,
    onBack: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.RECEIPT_ROOT),
    ) {
        ScreenHeader(title = ReceiptCopy.TITLE, backTag = Tags.RECEIPT_BACK, onBack = onBack)
        ProgressHairline(visible = state.phase == ReceiptPhase.Reading || state.saving)
        val body = Modifier.weight(1f).fillMaxWidth().padding(horizontal = GUTTER_DP.dp)
        when (state.phase) {
            ReceiptPhase.Choose -> ChooseStage(state, actions, body)
            ReceiptPhase.Reading -> ReadingStage(body)
            ReceiptPhase.Failed -> FailedStage(state, body)
            ReceiptPhase.Review -> ReviewStage(state, actions, body)
        }
        ThumbBar { ReceiptBar(state, actions) }
    }
}

/** The thumb zone: one primary per stage, and the discard question in its place when it is asked. */
@Composable
private fun ColumnScope.ReceiptBar(
    state: ReceiptUiState,
    actions: ReceiptActions,
) {
    state.error?.let { ErrorBanner(error = it, tag = Tags.RECEIPT_ERROR, codeTag = Tags.RECEIPT_ERROR_CODE) }
    when {
        state.askDiscard -> DiscardPanel(actions)
        state.phase == ReceiptPhase.Choose ->
            Primary(ReceiptCopy.READ, Tags.RECEIPT_READ, enabled = state.source != null, onClick = actions.read)
        state.phase == ReceiptPhase.Reading ->
            Secondary(ReceiptCopy.BACK, Tags.RECEIPT_STOP, onClick = actions.stop)
        state.phase == ReceiptPhase.Failed -> {
            Secondary(ReceiptCopy.BY_HAND, Tags.RECEIPT_BY_HAND, onClick = actions.byHand)
            Primary(ReceiptCopy.TRY_AGAIN, Tags.RECEIPT_TRY_AGAIN, enabled = true, onClick = actions.read)
        }
        state.facts?.headerOnly == true ->
            Primary(PurchaseCopy.SAVE, Tags.RECEIPT_SAVE, enabled = !state.saving, onClick = actions.saveToItem)
        state.nothing ->
            if (state.itemId != null) {
                Primary(
                    ReceiptCopy.ATTACH_ANYWAY,
                    Tags.RECEIPT_ATTACH_ANYWAY,
                    enabled = !state.saving,
                    onClick = actions.saveToItem,
                )
            }
        else ->
            Primary(
                ReceiptCopy.save(state.unsaved),
                Tags.RECEIPT_SAVE,
                enabled = state.unsaved > 0 && !state.saving,
                onClick = actions.save,
            )
    }
}

@Composable
private fun ChooseStage(
    state: ReceiptUiState,
    actions: ReceiptActions,
    modifier: Modifier,
) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(SECTION_GAP_DP.dp)) {
        item {
            Text(
                ReceiptCopy.PRIVACY,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(Tags.RECEIPT_PRIVACY),
            )
        }
        if (state.pickTypes.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = actions.pick,
                        shape = MaterialTheme.shapes.medium,
                        border = monoOutlineEdge(),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(
                                    min = SECONDARY_TARGET_DP.dp,
                                ).testTag(Tags.RECEIPT_PICK),
                    ) { Text(ReceiptCopy.PICK) }
                    Text(ReceiptCopy.LONG, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val chosen = state.source
        if (chosen != null && chosen.kind != ReceiptSource.Kind.TEXT) {
            item {
                Text(
                    PurchaseCopy.RECEIPT_FILE,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag(Tags.RECEIPT_CHOSEN),
                )
            }
        }
        if (state.canPaste) {
            item {
                OutlinedTextField(
                    value = state.pasted,
                    onValueChange = actions.setPasted,
                    label = { Text(ReceiptCopy.PASTE) },
                    supportingText = { Text(ReceiptCopy.PASTE_HINT) },
                    minLines = PASTE_LINES,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag(Tags.RECEIPT_PASTE),
                )
            }
        }
        val note =
            when {
                state.noText -> ReceiptCopy.NO_TEXT
                state.refused -> ReceiptCopy.FAILED
                state.stopped -> ReceiptCopy.STOPPED
                else -> null
            }
        if (note != null) {
            item {
                Text(
                    note,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(Tags.RECEIPT_NOTE).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Composable
private fun ReadingStage(modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Text(
            ReceiptCopy.WAITING,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag(Tags.RECEIPT_WAITING).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun FailedStage(
    state: ReceiptUiState,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(SECTION_GAP_DP.dp)) {
        Text(
            ReceiptCopy.FAILED,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag(Tags.RECEIPT_FAILED).semantics { liveRegion = LiveRegionMode.Polite },
        )
        state.error?.requestId?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ReviewStage(
    state: ReceiptUiState,
    actions: ReceiptActions,
    modifier: Modifier,
) {
    val review = state.review ?: return
    val facts = state.facts ?: return
    val offered = review.rows.withIndex().filter { it.value.line.offered }
    val rest = review.rows.withIndex().filter { !it.value.line.offered }
    LazyColumn(modifier.testTag(Tags.RECEIPT_LIST), verticalArrangement = Arrangement.spacedBy(SECTION_GAP_DP.dp)) {
        if (state.nothing) {
            item {
                Text(
                    if (facts.document == ReceiptDocument.OTHER) ReceiptCopy.NOT_RECEIPT else ReceiptCopy.NOTHING,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag(Tags.RECEIPT_NOTHING),
                )
            }
            if (state.itemId != null) item { KeepRow(review.keep, actions) }
            return@LazyColumn
        }
        if (facts.headerOnly) {
            item { Text(ReceiptCopy.HEADER_ONLY, modifier = Modifier.testTag(Tags.RECEIPT_HEADER_ONLY)) }
        }
        item { HeaderFields(state, actions) }
        item { ReviewNotes(state) }
        if (!facts.headerOnly) item { GoesIn(state, actions) }
        item { KeepRow(review.keep, actions) }
        if (facts.headerOnly) return@LazyColumn
        item {
            Text(
                ReceiptCopy.LINES,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
        }
        itemsIndexed(offered, key = { _, r -> "row-${r.index}" }) { _, r -> LineRow(r.index, r.value, state, actions) }
        if (state.stoppedByLimit) {
            item {
                Text(
                    ReceiptCopy.LIMIT,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(Tags.RECEIPT_LIMIT),
                )
            }
        }
        if (rest.isNotEmpty()) {
            item {
                TextButton(
                    shape = MaterialTheme.shapes.medium,
                    onClick = actions.toggleNotAdded,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(
                                min = SECONDARY_TARGET_DP.dp,
                            ).testTag(Tags.RECEIPT_NOT_ADDED),
                ) { Text(ReceiptCopy.notAdded(rest.size)) }
            }
            if (state.showNotAdded) {
                itemsIndexed(rest, key = {
                    _,
                    r,
                    ->
                    "row-${r.index}"
                }) { _, r -> LineRow(r.index, r.value, state, actions) }
            }
        }
    }
}

/** The two sentences about the whole answer: the totals warning and "only the first n lines". */
@Composable
private fun ReviewNotes(state: ReceiptUiState) {
    val facts = state.facts ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!facts.totalsAgree) {
            // A warning, not an error (monochrome.md section 5): the ink at 600, never red. Nothing is lost if
            // nobody acts; the lines are still offered as they are.
            Text(
                ReceiptCopy.TOTALS,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag(Tags.RECEIPT_TOTALS),
            )
        }
        if (facts.more) {
            Text(
                ReceiptCopy.more(state.inputs?.maxLines ?: 0),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.RECEIPT_MORE),
            )
        }
    }
}

@Composable
private fun HeaderFields(
    state: ReceiptUiState,
    actions: ReceiptActions,
) {
    val header = state.review?.header ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = header.shop.orEmpty(),
            onValueChange = actions.setShop,
            singleLine = true,
            label = { Text(ReceiptCopy.SHOP) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RECEIPT_SHOP),
        )
        OutlinedTextField(
            value = state.dateText,
            onValueChange = actions.setDate,
            singleLine = true,
            label = { Text(ReceiptCopy.DATE) },
            supportingText = if (header.purchasedOn == null) ({ Text(ReceiptCopy.ASK_DATE) }) else null,
            isError = header.purchasedOn == null,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RECEIPT_DATE),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = header.currency.orEmpty(),
                onValueChange = actions.setCurrency,
                singleLine = true,
                label = { Text(ReceiptCopy.CURRENCY) },
                supportingText = if (header.currency == null) ({ Text(ReceiptCopy.ASK_CURRENCY) }) else null,
                isError = header.currency == null,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).testTag(Tags.RECEIPT_CURRENCY),
            )
            OutlinedTextField(
                value = state.totalText,
                onValueChange = actions.setTotal,
                singleLine = true,
                label = { Text(ReceiptCopy.TOTAL) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).testTag(Tags.RECEIPT_TOTAL),
            )
        }
    }
}

@Composable
private fun GoesIn(
    state: ReceiptUiState,
    actions: ReceiptActions,
) {
    Row(Modifier.fillMaxWidth().testTag(Tags.RECEIPT_GOES_IN)) {
        Column(Modifier.weight(1f)) {
            Text(ReceiptCopy.GOES_IN, style = MaterialTheme.typography.labelLarge)
            Text(state.placeName ?: PlaceCopy.TOP, style = MaterialTheme.typography.bodyLarge)
        }
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = actions.changePlace,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.RECEIPT_PLACE_CHANGE),
        ) { Text(PlaceCopy.CHANGE) }
    }
}

@Composable
private fun KeepRow(
    keep: Boolean,
    actions: ReceiptActions,
) {
    Column {
        ToggleRow(
            label = ReceiptCopy.KEEP,
            checked = keep,
            onCheckedChange = actions.setKeep,
            tag = Tags.RECEIPT_KEEP,
            labelFirst = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(ReceiptCopy.KEEP_HINT, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LineRow(
    index: Int,
    row: ReceiptRow,
    state: ReceiptUiState,
    actions: ReceiptActions,
) {
    val review = state.review ?: return
    Column(Modifier.fillMaxWidth().testTag(Tags.receiptRow(index)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        ToggleRow(
            label = ReceiptCopy.add(row.name),
            checked = row.ticked,
            onCheckedChange = { actions.setTicked(index, it) },
            tag = Tags.receiptRowTick(index),
            kind = ToggleKind.Checkbox,
            enabled = row.saved != Saved.Yes,
            modifier = Modifier.fillMaxWidth(),
        )
        if (row.ticked && row.saved != Saved.Yes) {
            OutlinedTextField(
                value = row.name,
                onValueChange = { actions.setRowName(index, it) },
                singleLine = true,
                label = { Text(ReceiptCopy.NAME) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag(Tags.receiptRowName(index)),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(ReceiptCopy.QUANTITY, style = MaterialTheme.typography.labelMedium)
                    QuantityStepper(
                        value = row.quantity,
                        onDelta = { d -> actions.setRowQuantity(index, row.quantity + d) },
                        minusTag = Tags.receiptRowMinus(index),
                        plusTag = Tags.receiptRowPlus(index),
                        valueTag = Tags.receiptRowQuantity(index),
                    )
                }
                OutlinedTextField(
                    value = state.priceTexts[index].orEmpty(),
                    onValueChange = { actions.setRowPrice(index, it) },
                    singleLine = true,
                    label = { Text(ReceiptCopy.UNIT_PRICE) },
                    suffix = review.header.currency?.let { c -> { Text(c) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).testTag(Tags.receiptRowPrice(index)),
                )
            }
            rowWarranty(review, row)?.let { w ->
                val source = PurchaseCopy.source(w.source)
                Text(
                    PurchaseCopy.warranty(formatDay(w.until)) + (source?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(Tags.receiptRowWarranty(index)),
                )
            }
            row.match?.let { match ->
                Choice(
                    ReceiptCopy.itIs(match.name, match.path),
                    selected = row.attachTo != null,
                    tag = Tags.receiptRowAttach(index),
                ) { actions.setAttach(index, true) }
                Choice(ReceiptCopy.NEW_ITEM, selected = row.attachTo == null, tag = Tags.receiptRowNew(index)) {
                    actions.setAttach(index, false)
                }
            }
        } else if (row.unitPriceMinor != null) {
            Text(formatMoney(row.unitPriceMinor, review.header.currency), style = MaterialTheme.typography.bodySmall)
        }
        when (val saved = row.saved) {
            Saved.Yes -> Text(ReceiptCopy.SAVED, modifier = Modifier.testTag(Tags.receiptRowState(index)))
            is Saved.Failed ->
                if (saved.error != RECEIPT_LIMIT_ERROR) {
                    Row {
                        Text(
                            ReceiptCopy.notSaved(saved.error),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f).testTag(Tags.receiptRowState(index)),
                        )
                        TextButton(
                            shape = MaterialTheme.shapes.medium,
                            onClick = actions.save,
                            enabled = !state.saving,
                            modifier =
                                Modifier
                                    .heightIn(
                                        min = SECONDARY_TARGET_DP.dp,
                                    ).testTag(Tags.receiptRowRetry(index)),
                        ) { Text(ReceiptCopy.RETRY) }
                    }
                }
            Saved.No -> Unit
        }
    }
}

@Composable
private fun Choice(
    label: String,
    selected: Boolean,
    tag: String,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECONDARY_TARGET_DP.dp)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DiscardPanel(actions: ReceiptActions) {
    Text(
        ReceiptCopy.DISCARD,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.testTag(Tags.RECEIPT_DISCARD).semantics { liveRegion = LiveRegionMode.Polite },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = actions.discard,
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.RECEIPT_DISCARD_YES),
        ) { Text(ReceiptCopy.DISCARD_YES) }
        Button(
            onClick = actions.keepEditing,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.RECEIPT_KEEP_EDITING),
        ) { Text(ReceiptCopy.KEEP_EDITING) }
    }
}

@Composable
private fun Primary(
    label: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(tag),
    ) { Text(label) }
}

@Composable
private fun Secondary(
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        border = monoOutlineEdge(),
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp).testTag(tag),
    ) { Text(label) }
}

/** A bare date as the app prints dates ("3 Oct 2028"), read at noon UTC so no zone moves it a day. */
fun formatDay(date: LocalDate): String = formatDate(date.atTime(12, 0).toInstant(TimeZone.UTC), zone = TimeZone.UTC)

/** What a picked file may weigh before it is even looked at: an image is compressed afterwards, a PDF is not. */
private const val PICK_READ_LIMIT = 4 * ReceiptLimits.DOCUMENT_MAX_BYTES
private const val GUTTER_DP = 16
private const val SECTION_GAP_DP = 12
private const val PASTE_LINES = 4

/** A secondary (outline) button's edge, docs/design/monochrome.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun monoOutlineEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(MONO_EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = MONO_EDGE_DISABLED_ALPHA))
}

private const val MONO_EDGE_DP = 1.5f
private const val MONO_EDGE_DISABLED_ALPHA = 0.12f
