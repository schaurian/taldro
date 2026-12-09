package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.Purchase
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.DocumentOpener
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.vm.PurchaseCopy
import com.taldro.app.vm.PurchaseDraft
import com.taldro.app.vm.ReceiptCopy
import com.taldro.app.vm.ReceiptView
import com.taldro.app.vm.Sniffed
import com.taldro.app.vm.draftOf
import com.taldro.app.vm.formatMoney
import com.taldro.app.vm.withDate
import com.taldro.app.vm.withWarranty
import com.taldro.app.vm.writeOf
import org.jetbrains.compose.resources.decodeToImageBitmap

/** The Purchase section's callbacks, so a test composes it without an item view model. */
class PurchaseActions(
    val save: (PurchaseWrite?) -> Unit = {},
    val attach: () -> Unit = {},
    val open: () -> Unit = {},
    val deleteReceipt: () -> Unit = {},
    /** **AI add receipt** (#377, D5): the receipt screen opened from this item. */
    val aiReceipt: () -> Unit = {},
)

/**
 * **Purchase** on the item screen (#377, *Purchase fields, without AI*): shown when set, **Add purchase details**
 * otherwise; price and currency, date, shop, warranty end with its source, and the receipt -- **Receipt** and
 * **Delete receipt**, or **Attach receipt** (stored with no AI call). The receipt controls are for editors and
 * owners only (Decided question 7: `receipt_url` reaches every reader, the document does not).
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
fun PurchaseSection(
    purchase: Purchase?,
    canEdit: Boolean,
    editable: Boolean,
    busy: Boolean,
    error: TaldroError?,
    defaultWarrantyMonths: Int,
    aiReceipts: Boolean,
    actions: PurchaseActions,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by remember(purchase) { mutableStateOf(draftOf(purchase)) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (purchase == null && !editing && !editable) return
    Column(Modifier.fillMaxWidth().testTag(Tags.PURCHASE_ROOT), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (purchase != null || editing) {
            Text(
                PurchaseCopy.TITLE,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
        }
        when {
            editing ->
                PurchaseForm(
                    draft = draft,
                    months = defaultWarrantyMonths,
                    busy = busy,
                    canRemove = purchase != null,
                    onChange = { draft = it },
                    onSave = { write ->
                        actions.save(write)
                        editing = false
                    },
                    onRemove = {
                        actions.save(null)
                        editing = false
                    },
                    onCancel = {
                        draft = draftOf(purchase)
                        editing = false
                    },
                )
            purchase == null ->
                TextButton(
                    shape = MaterialTheme.shapes.medium,
                    onClick = { editing = true },
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_ADD),
                ) { Text(PurchaseCopy.ADD) }
            else -> {
                PurchaseFacts(purchase)
                if (editable) {
                    TextButton(
                        shape = MaterialTheme.shapes.medium,
                        onClick = { editing = true },
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_EDIT),
                    ) { Text(PurchaseCopy.EDIT) }
                }
            }
        }
        // The document is for editors and owners only (Decided question 7); a viewer never gets the controls.
        if (canEdit) {
            ReceiptControls(
                purchase,
                editable,
                busy || editing,
                confirmDelete,
                { confirmDelete = it },
                actions,
            )
        }
        AiReceiptEntry(editable = editable, aiReceipts = aiReceipts, editing = editing, onClick = actions.aiReceipt)
        error?.let { ErrorBanner(error = it, tag = Tags.PURCHASE_ERROR, codeTag = Tags.RECEIPT_ERROR_CODE) }
    }
}

/** **AI add receipt** (#377, D5): the one control here that spends, so it says AI. */
@Composable
private fun AiReceiptEntry(
    editable: Boolean,
    aiReceipts: Boolean,
    editing: Boolean,
    onClick: () -> Unit,
) {
    if (!editable || !aiReceipts || editing) return
    OutlinedButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        border = monoOutlineEdge(),
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .testTag(Tags.RECEIPT_ENTRY_ITEM),
    ) { Text(ReceiptCopy.ENTRY_ITEM) }
}

@Composable
private fun PurchaseFacts(p: Purchase) {
    p.priceMinor?.let {
        Text(
            "${PurchaseCopy.PRICE}: ${formatMoney(it, p.currency)}",
            modifier = Modifier.testTag(Tags.PURCHASE_PRICE),
        )
    }
    p.purchasedOn?.let {
        Text(
            "${PurchaseCopy.DATE}: ${formatDay(it)}",
            modifier = Modifier.testTag(Tags.PURCHASE_DATE),
        )
    }
    p.shop?.let { Text("${PurchaseCopy.SHOP}: $it", modifier = Modifier.testTag(Tags.PURCHASE_SHOP)) }
    p.warrantyUntil?.let { until ->
        val source = PurchaseCopy.source(p.warrantySource)
        Text(
            PurchaseCopy.warranty(formatDay(until)) + (source?.let { " · $it" } ?: ""),
            modifier = Modifier.testTag(Tags.PURCHASE_WARRANTY),
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun ReceiptControls(
    purchase: Purchase?,
    editable: Boolean,
    busy: Boolean,
    confirmDelete: Boolean,
    setConfirm: (Boolean) -> Unit,
    actions: PurchaseActions,
) {
    if (purchase?.receiptId == null) {
        if (editable) {
            OutlinedButton(
                onClick = actions.attach,
                enabled = !busy,
                shape = MaterialTheme.shapes.medium,
                border = monoOutlineEdge(!busy),
                modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_ATTACH),
            ) { Text(PurchaseCopy.ATTACH) }
        }
        return
    }
    if (confirmDelete) {
        Text(PurchaseCopy.DELETE_CONFIRM, modifier = Modifier.testTag(Tags.PURCHASE_DELETE_CONFIRM))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                shape = MaterialTheme.shapes.medium,
                onClick = { setConfirm(false) },
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp),
            ) { Text(PurchaseCopy.CANCEL) }
            Button(
                shape = MaterialTheme.shapes.medium,
                onClick = {
                    setConfirm(false)
                    actions.deleteReceipt()
                },
                enabled = !busy,
                modifier =
                    Modifier
                        .weight(
                            1f,
                        ).heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.PURCHASE_DELETE_RECEIPT),
            ) { Text(PurchaseCopy.DELETE_RECEIPT) }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = actions.open,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            border = monoOutlineEdge(!busy),
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_RECEIPT),
        ) { Text(PurchaseCopy.RECEIPT) }
        if (editable) {
            TextButton(
                shape = MaterialTheme.shapes.medium,
                onClick = { setConfirm(true) },
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp),
            ) { Text(PurchaseCopy.DELETE_RECEIPT) }
        }
    }
}

@Composable
@Suppress("LongParameterList", "LongMethod")
private fun PurchaseForm(
    draft: PurchaseDraft,
    months: Int,
    busy: Boolean,
    canRemove: Boolean,
    onChange: (PurchaseDraft) -> Unit,
    onSave: (PurchaseWrite) -> Unit,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) {
    val write = writeOf(draft)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = draft.price,
            onValueChange = { onChange(draft.copy(price = it)) },
            singleLine = true,
            label = { Text(PurchaseCopy.PRICE) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(2f).testTag(Tags.PURCHASE_PRICE),
        )
        OutlinedTextField(
            value = draft.currency,
            onValueChange = { onChange(draft.copy(currency = it.trim().uppercase().take(CURRENCY_LENGTH))) },
            singleLine = true,
            label = { Text(PurchaseCopy.CURRENCY) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).testTag(Tags.PURCHASE_CURRENCY),
        )
    }
    OutlinedTextField(
        value = draft.date,
        onValueChange = { onChange(withDate(draft, it, months)) },
        singleLine = true,
        label = { Text(PurchaseCopy.DATE) },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag(Tags.PURCHASE_DATE),
    )
    OutlinedTextField(
        value = draft.shop,
        onValueChange = { onChange(draft.copy(shop = it)) },
        singleLine = true,
        label = { Text(PurchaseCopy.SHOP) },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag(Tags.PURCHASE_SHOP),
    )
    OutlinedTextField(
        value = draft.warrantyUntil,
        onValueChange = { onChange(withWarranty(draft, it)) },
        singleLine = true,
        label = { Text(PurchaseCopy.WARRANTY_UNTIL) },
        supportingText = PurchaseCopy.source(draft.warrantySource)?.let { s -> { Text(s) } },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag(Tags.PURCHASE_WARRANTY_FIELD),
    )
    if (canRemove) {
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = onRemove,
            enabled = !busy,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_REMOVE),
        ) { Text(PurchaseCopy.REMOVE) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = onCancel,
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PURCHASE_CANCEL),
        ) { Text(PurchaseCopy.CANCEL) }
        Button(
            onClick = { write?.let(onSave) },
            enabled = write != null && !busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PURCHASE_SAVE),
        ) { Text(PurchaseCopy.SAVE) }
    }
}

/**
 * The stored receipt, full screen: an image drawn, text in a scrollable monospace block. A PDF is not drawn here;
 * it goes to the platform's viewer through [opener] and this closes at once.
 */
@Composable
fun ReceiptViewer(
    view: ReceiptView,
    opener: DocumentOpener,
    onClose: () -> Unit,
) {
    if (view.kind == Sniffed.PDF) {
        LaunchedEffect(view) {
            opener.open(view.bytes, view.mime, "${view.id}.pdf")
            onClose()
        }
        return
    }
    Surface(Modifier.fillMaxSize().testTag(Tags.PURCHASE_VIEWER)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            val image =
                remember(view) {
                    if (view.kind ==
                        Sniffed.IMAGE
                    ) {
                        runCatching { view.bytes.decodeToImageBitmap() }.getOrNull()
                    } else {
                        null
                    }
                }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (image != null) {
                    Image(
                        bitmap = image,
                        contentDescription = PurchaseCopy.RECEIPT,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        view.bytes.decodeToString(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Button(
                onClick = onClose,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(
                            min = PRIMARY_TARGET_DP.dp,
                        ).testTag(Tags.PURCHASE_VIEWER_CLOSE),
            ) { Text(ReceiptCopy.BACK) }
        }
    }
}

/**
 * Settings › **Default warranty** (#377, owners): the term a receipt's item gets when the receipt states none,
 * one of the web's `WARRANTY_TERMS`, and **Save default warranty**.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun WarrantyBlock(
    months: Int,
    canSave: Boolean,
    onPick: (Int) -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag(Tags.SETTINGS_WARRANTY), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            PurchaseCopy.DEFAULT_WARRANTY,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (PurchaseCopy.TERMS + months).distinct().sorted().forEach { term ->
                FilterChip(
                    shape = MaterialTheme.shapes.small,
                    selected = term == months,
                    onClick = { onPick(term) },
                    label = { Text(PurchaseCopy.term(term)) },
                )
            }
        }
        Text(
            PurchaseCopy.DEFAULT_HINT,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onSave,
            enabled = canSave,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_WARRANTY_SAVE),
        ) { Text(PurchaseCopy.SAVE_DEFAULT) }
    }
}

private const val CURRENCY_LENGTH = 3

/** A secondary (outline) button's edge, docs/design/theme.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun monoOutlineEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(MONO_EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = MONO_EDGE_DISABLED_ALPHA))
}

private const val MONO_EDGE_DP = 1.5f
private const val MONO_EDGE_DISABLED_ALPHA = 0.12f
