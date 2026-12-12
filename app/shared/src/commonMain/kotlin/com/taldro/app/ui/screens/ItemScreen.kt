package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.images.imageRef
import com.taldro.app.images.photoAspect
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.readAll
import com.taldro.app.platform.rememberDocumentOpener
import com.taldro.app.print.ItemPrintNote
import com.taldro.app.scan.CodeScanner
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.BackTarget
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.DashedPanel
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.components.ItemNumberBadge
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QuantityStepper
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.ROW_ACTION_MAX_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.TagBadge
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.nav.ReceiptRoute
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.text.formatRelative
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.numberMono
import com.taldro.app.vm.ItemField
import com.taldro.app.vm.ItemUiState
import com.taldro.app.vm.ItemViewModel
import com.taldro.app.vm.ReceiptLimits
import kotlinx.coroutines.launch

private val PRIMARY_DP = PRIMARY_TARGET_DP.dp
private val SECONDARY_DP = SECONDARY_TARGET_DP.dp
private val COMPACT_DP = 34.dp

private const val GUTTER_DP = 16
private const val COLUMNS = 2
private const val CHILDREN_SHOWN = 6

/**
 * Whether **See all N** belongs under the "Inside" grid — only when the grid is actually holding something
 * back. It was composed unconditionally, so an item with two children offered "See all 2" directly beneath
 * both of them: a control whose whole promise is to show you what is already on the screen. The way into the
 * level for its own sake is the childless branch's **Open inside**, on this same tag.
 */
fun showsSeeAll(total: Long): Boolean = total > CHILDREN_SHOWN

/**
 * The destructive **Remove** beside a property row and beside a tag badge — one composable so the two cannot
 * drift, and public so a test can measure the real one.
 *
 * It is `HoldToConfirm`'s `label:` overload, which draws its own outlined container. The content overload inside
 * `Modifier.size(SECONDARY_DP)` is what this replaced: a 48 dp SQUARE, width and height both, around a row that
 * pays 16 dp of padding on each side — 16 dp of text column for the word "Remove", which wrapped to one character
 * per line and clipped after two. It rendered as "R" over "e".
 *
 * **Its width is bounded HERE, and that is load-bearing.** The label overload fills its own width, and a `Row`
 * measures an unweighted child against the whole remaining width before it gives the weighted cells beside it
 * what is left — so in 0.13.0 this took the entire property row, the key and value measured at ZERO, and
 * "Hyundai" rendered one letter per line with the dimmed "brand" drawn over it. The bound lives in the control
 * rather than at its call sites so that no row can compose it unbounded again. `dense` is the 34 dp row form the
 * component documents for exactly this (a per-row Revoke / Remove / Delete forever): its smaller label keeps
 * "Remove" on one line inside the bound at a 1.3 font scale, where the bar-sized label wraps inside the word.
 * The 48 dp floor is still the caller's `heightIn`, so the touch target does not shrink.
 */
@Composable
fun RemoveControl(
    onConfirm: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    HoldToConfirm(
        label = "Remove",
        onConfirm = onConfirm,
        enabled = enabled,
        dense = true,
        modifier = modifier.widthIn(max = ROW_ACTION_MAX_DP.dp).heightIn(min = SECONDARY_DP),
    )
}

/**
 * One item (4.5, relaid out by redesign spec 3.4). Still ONE `LazyColumn` of fixed-order `item {}` blocks and
 * still the same single-field `ItemUiState.editing` state machine — this screen is relaid out, not rearchitected,
 * because reworking that editor into a real multi-field form is a separate change with double the blast radius.
 *
 * What moved, and why:
 *  1. the LOCATE BLOCK is first, above the photo — a locator's first job is to say where the thing is, and the
 *     immediate parent is a 48 dp chip that opens that one Place, which keeps spec 4.7's
 *     level-entered-from-above invariant true for an item opened from anywhere;
 *  2. the name carries the quantity stepper and a pencil, because every editable field on this screen used to
 *     be a bare `clickable` with no affordance whatever;
 *  3. **"Inside — 7 things"** is HOISTED above the description from second-to-last. That hoist alone is what
 *     turns "see what is in this box" from three taps and a long scroll into no scroll at all;
 *  4. properties are a real two-column table, tags are badges, and the footer finally renders `created_at` /
 *     `updated_at`, which are on every DTO and were drawn nowhere.
 */
@Composable
fun ItemScreen(
    vm: ItemViewModel,
    navigator: Navigator,
    images: ImageLoader?,
    codeScanner: CodeScanner? = null,
    modifier: Modifier = Modifier,
    debug: Boolean = false,
    /** #378: `ItemRoute.added` -- this visit follows **Add n to it**, so the screen offers **Undo**. */
    added: Int = 0,
    /** #377: `ai.receipts` -- the Purchase section offers **AI add receipt**. */
    aiReceipts: Boolean = false,
    /** #377: **Attach receipt**'s file picker; null offers no attach (a hand-built preview). */
    picker: FilePicker? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm, added) { vm.showAdded(added) }

    // 4.5: the QR fill of the tag field. Task 11 composed item.tagCamera with an inert onClick.
    var tagCameraOpen by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val opener = rememberDocumentOpener()

    RefreshOnResume(vm)
    FlashOnSameItem(vm, navigator)
    ItemBackHandler(state, vm, navigator)

    Box(modifier.fillMaxSize().testTag(Tags.ITEM_ROOT)) {
        if (state.gone) {
            GoneBody(onBack = { navigator.back() })
            return@Box
        }
        // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this screen keeps
        // itself off all three insets, exactly as `Browse`, `Scan`, `Settings` and `Members` do.
        // `statusBarsPadding`: the locate block is the first child, so without it the back target and the
        // crumbs run under the status bar and the clock. `navigationBarsPadding`: the `ThumbBar`'s row of
        // **Move… / Put things in this / Trash** otherwise sits in the gesture strip, where the press goes to
        // the system and a 600 ms hold on **Trash** never reaches the app. It comes before `imePadding`, which
        // consumes what it already paid, so the keyboard never adds that height twice. `imePadding`: every
        // editor on this screen — name, description, quantity, a property row, the **Tag** field — is saved
        // from the `ThumbBar` below it, and without this the keyboard covers **Save** and **Cancel** outright.
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
        ) {
            ProgressHairline(visible = state.loading || state.resolving || state.busy)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { LocateBlock(state, navigator) }
                item { NameBlock(state, vm) }
                item {
                    PhotoBlock(state, images) {
                        navigator.openPhoto(vm.itemId, capture = state.item?.image == null)
                    }
                }
                item { DescriptionBlock(state, vm) }
                item { InsideBlock(state, vm, images, navigator) }
                item { PropertiesBlock(state, vm) }
                item {
                    PurchaseSection(
                        purchase = state.item?.purchase,
                        canEdit = state.canEdit,
                        editable = state.editable,
                        busy = state.purchaseBusy,
                        error = state.purchaseError,
                        defaultWarrantyMonths = vm.defaultWarrantyMonths,
                        aiReceipts = aiReceipts,
                        actions =
                            PurchaseActions(
                                save = vm::savePurchase,
                                attach = {
                                    picker?.let { p ->
                                        scope.launch {
                                            val handle = p.open(RECEIPT_TYPES) ?: return@launch
                                            vm.attachReceipt(handle.readAll(RECEIPT_READ_LIMIT))
                                        }
                                    }
                                },
                                open = vm::openReceipt,
                                deleteReceipt = vm::deleteReceipt,
                                aiReceipt = { navigator.openReceipt(ReceiptRoute(itemId = vm.itemId)) },
                            ),
                    )
                }
                item {
                    TagsBlock(
                        state = state,
                        vm = vm,
                        onOpenCamera = { tagCameraOpen = true },
                    )
                }
                item { FooterBlock(state) }
            }
            ItemThumbBar(
                state = state,
                vm = vm,
                navigator = navigator,
                onEdit = {
                    // The name is the second block; bring it up before its editor opens, so **Edit** pressed from
                    // the bottom of a long item does not open a field the reader cannot see.
                    scope.launch { listState.animateScrollToItem(NAME_BLOCK_INDEX) }
                    vm.startEdit(ItemField.Name)
                },
            )
        }
        state.receiptView?.let { view -> ReceiptViewer(view, opener, onClose = vm::closeReceipt) }
        if (tagCameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = { tag ->
                    vm.setTagDraft(tag.value)
                    tagCameraOpen = false
                },
                onClose = { tagCameraOpen = false },
                modifier = Modifier.fillMaxSize(),
                debug = debug,
            )
        }
    }
}

/**
 * 4.5: fetch on entry and again each time this entry returns to the top of the stack. `vm.onResume()` also
 * re-reports `ScanContext.dirty`, which is this screen's half of the context and survives being covered.
 */
@Composable
private fun RefreshOnResume(vm: ItemViewModel) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, vm) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) vm.onResume()
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** Section 4: an open that targets the item already on top flashes the header instead of navigating. */
@Composable
private fun FlashOnSameItem(
    vm: ItemViewModel,
    navigator: Navigator,
) {
    DisposableEffect(navigator, vm) {
        val handler: (String) -> Unit = { id -> if (id == vm.itemId) vm.flash() }
        navigator.onSameItem = handler
        onDispose { if (navigator.onSameItem === handler) navigator.onSameItem = { } }
    }
}

/**
 * 4.5: Back pops to whatever opened this screen, but a dirty field is cancelled first, and so is a `Linking`
 * session — one gesture, no prompt, and `ScanContext.dirty` is clean before the entry goes away. The handler
 * is enabled only in those two states, so an ordinary Back keeps the `NavHost`'s own behaviour.
 * `BackHandler` is Compose Multiplatform's, which 1.9 marks experimental (task 8's artifact and opt-in).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ItemBackHandler(
    state: ItemUiState,
    vm: ItemViewModel,
    navigator: Navigator,
) {
    BackHandler(state.dirty || state.linking) {
        if (state.dirty) vm.cancel()
        if (state.linking) vm.cancelLinking()
        navigator.back()
    }
}

@Composable
private fun GoneBody(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(GUTTER_DP.dp), verticalArrangement = Arrangement.Center) {
        Text(
            text = "That item is gone",
            style = MaterialTheme.typography.itemName,
            modifier = Modifier.testTag(Tags.ITEM_GONE).semantics { heading() },
        )
        Button(
            onClick = onBack,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.height(PRIMARY_DP).testTag(Tags.ITEM_GONE_BACK),
        ) { Text("Back") }
    }
}

/**
 * FIRST, above the photo: a back target, then "IN", the ancestor trail, and the immediate parent as the one
 * coloured chip on the screen. A tap on the chip pushes exactly ONE Place — the level the item is in — which
 * is why a search hit can open the item directly and still leave the tree enterable from above (4.7).
 *
 * At the root it reads "Top level", in words, because a blank line where the location goes is the defect this
 * whole redesign is about (§4.3: the degradations are rendered as words, never as an empty row).
 */
@Composable
fun LocateBlock(
    state: ItemUiState,
    navigator: Navigator,
) {
    val parent = state.crumbs.lastOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // No "IN" here (release polish 2026-12-08). It labelled the crumb trail below, but sat on the back
            // arrow's row, so at the top level -- where there is no trail -- it read as a stray word beside the
            // arrow. The chip's pin says "where" on its own, as it does on the web.
            BackTarget(onBack = { navigator.back() }, tag = Tags.ITEM_BACK)
        }
        // The whole trail, parent included, exactly as before: a crumb opens that ancestor as an ITEM
        // (`openAncestor`, which never stacks an Item on an Item), and flows 07 and 10 assert on
        // `item.crumb.<parent>`. The chip below is a DIFFERENT verb on the same parent — it opens the PLACE —
        // which is why the parent is named twice rather than the crumb being restyled into the chip.
        // Rooted at the inventory, as the web's trail is ("Home / Basement / Shelf 1"; design review r2, P3): the
        // root opens the inventory's top level, every other crumb that ancestor.
        Breadcrumb(
            root = state.inventoryName,
            rootTag = Tags.ITEM_CRUMB_ROOT,
            crumbs = state.crumbs,
            tagFor = { id -> Tags.itemCrumb(id) },
            onRoot = { navigator.openBrowse(BrowseRoute(parentId = null)) },
            onCrumb = { id -> navigator.openAncestor(id) },
        )
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            val open = parent?.let { { navigator.openBrowse(BrowseRoute(parentId = it.id)) } }
            Row(
                Modifier
                    .heightIn(min = SECONDARY_DP)
                    .then(if (open != null) Modifier.clickable(onClick = open) else Modifier)
                    .padding(horizontal = 12.dp)
                    .testTag(Tags.ITEM_LOCATE),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(TaldroIcons.Place, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
                Text(
                    text = parent?.name ?: "Top level",
                    // The web chip's 16/600, not a 21 heading: the place is a control, the name below is the title.
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The name at h1, the quantity stepper right-aligned on the same row, and a 34 dp pencil. The stepper is the
 * shared `QuantityStepper` the sheet uses, so ± is a control rather than the two bare `TextButton`s labelled
 * "-" and "+" that used to sit beside a `clickable` number.
 */
@Composable
private fun NameBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    if (state.editing == ItemField.Name) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            shape = MaterialTheme.shapes.medium,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_NAME_FIELD),
        )
        FieldError(state, "name")
        return
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = state.item?.name.orEmpty(),
            style = MaterialTheme.typography.headlineLarge,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = SECONDARY_DP)
                    .semantics { heading() }
                    .clickable(enabled = state.editable, onClickLabel = "Rename") { vm.startEdit(ItemField.Name) }
                    .testTag(Tags.ITEM_NAME),
        )
        if (state.editable) {
            IconButton(
                onClick = { vm.startEdit(ItemField.Name) },
                modifier = Modifier.size(SECONDARY_DP).testTag(Tags.ITEM_NAME_EDIT),
            ) {
                Icon(TaldroIcons.Pencil, contentDescription = "Rename", modifier = Modifier.size(ICON_DP.dp))
            }
        }
    }
    // What the last print of this item says (#420): under the name, gone once the label is out.
    ItemPrintNote(note = vm.printNote.collectAsState().value, onPrintAgain = vm::printAgain)
    // #378: "Added to …" with **Undo**, after **Add n to it** on a new-item form.
    ItemAddedLine(line = state.added, name = state.item?.name.orEmpty(), onUndo = vm::undoAdd)
    // Its OWN row, under the name, not beside it. A `Row` measures its unweighted children against the full
    // width first, so a badge holding a 64-character custom number — "the label someone already printed", which
    // is the case the feature exists for — starved the `weight(1f)` name and wrapped it to four lines. On its
    // own row the number is readable whole and the name keeps the headline.
    // Composed only while the editor is closed, so `item.number` is one node at any moment (9.3).
    if (state.editing != ItemField.Number) NumberSlot(state, vm)
    NumberField(state, vm)
    QuantityBlock(state, vm)
    FieldError(state, "name")
}

/**
 * The item's NUMBER beside its name (API section 9): `№ 000-042`, outlined and monospace so it does not read
 * as one more tag, and tappable straight into the single-field editor.
 *
 * An editable item with NO number gets the affordance as a word instead — the same trade `QuantityBlock` makes
 * at quantity one. Without it, an item in an inventory whose numbering is `off`, or one whose number somebody
 * cleared, would have no way back into the field at all. A viewer sees nothing either way, because there is
 * nothing to read and nothing to do.
 */
@Composable
private fun NumberSlot(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    val number = state.item?.number
    if (!number.isNullOrBlank()) {
        ItemNumberBadge(
            number = number,
            modifier =
                Modifier
                    // The badge is drawn at its own size and given a 48 dp slot to be tapped in.
                    .minimumInteractiveComponentSize()
                    .clickable(enabled = state.editable, onClickLabel = "Edit the number") {
                        vm.startEdit(ItemField.Number)
                    }.testTag(Tags.ITEM_NUMBER),
        )
        return
    }
    if (!state.editable) return
    TextButton(
        onClick = { vm.startEdit(ItemField.Number) },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.heightIn(min = COMPACT_DP).testTag(Tags.ITEM_NUMBER),
    ) { Text("Add a number", style = MaterialTheme.typography.bodyMedium) }
}

/**
 * The number editor. One plain text box and not a masked `000-000` control on purpose: any text up to 64
 * characters is a valid number — "the label someone already printed", in the API spec's words — so a control
 * that only took six digits would refuse the case the feature exists for. Emptying it CLEARS the number.
 *
 * The field error node is composed unconditionally, because a refusal leaves the editor open (6.7) and both
 * 409s that answer this field — `tag_taken` and `number_retired` — land on it.
 */
@Composable
private fun NumberField(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    if (state.editing == ItemField.Number) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.numberMono,
            label = { Text("Number") },
            supportingText = { Text("Leave it empty to take the number off this item") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_NUMBER_FIELD),
        )
    }
    FieldError(state, ItemViewModel.NUMBER_FIELD)
}

/**
 * The quantity, on its own row under the name. `editable` gates the stepper, and the number keeps the
 * `item.quantity` tag and its tap-to-type editor, because a stepper is for ±1 and typing is for "forty-three".
 *
 * Composed only when there is something to say: a quantity that is not one, or the editor already open. `1×`
 * is the default on almost every item, and `ItemCard` suppresses it there for exactly that reason — printing
 * it here under the h1 contradicted the card the user had just tapped to arrive. The row stays reachable while
 * editing, so the stepper never vanishes under its own **Save**.
 */
@Composable
private fun QuantityBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    val editing = state.editing == ItemField.Quantity
    val quantity = state.item?.quantity ?: 1
    // A viewer looking at the default quantity gets no row: nothing to read, nothing to do.
    if (!editing && quantity == 1 && !state.editable) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (editing) {
            // The stepper's own value node carries `item.quantity` while it is up: the number has exactly one
            // node at any moment, which is 9.3's rule, and `draft` is stepper-only — nothing on this screen ever
            // typed into it.
            QuantityStepper(
                value = state.draft.trim().toIntOrNull() ?: 0,
                onDelta = { vm.stepQuantity(it) },
                minusTag = Tags.ITEM_QTY_MINUS,
                plusTag = Tags.ITEM_QTY_PLUS,
                valueTag = Tags.ITEM_QUANTITY,
                enabled = state.editable,
            )
        } else if (quantity == 1) {
            // `1×` is the default on nearly every item, and `ItemCard` suppresses it there precisely because it
            // is noise — printing it under the h1 contradicted the card the user tapped to get here. What it
            // must NOT do is disappear: this tap is the ONLY way into the stepper, so at one an editor gets the
            // affordance as a word instead of a redundant fact, on the same tag.
            TextButton(
                onClick = { vm.startEdit(ItemField.Quantity) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_QUANTITY),
            ) { Text("Set quantity") }
        } else {
            Text(
                text = "$quantity×",
                style = MaterialTheme.typography.itemName,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = SECONDARY_DP)
                        .clickable(enabled = state.editable, onClickLabel = "Change the quantity") {
                            vm.startEdit(ItemField.Quantity)
                        }.padding(vertical = 8.dp)
                        .testTag(Tags.ITEM_QUANTITY),
            )
        }
    }
    FieldError(state, "quantity")
}

/**
 * The photograph, at the shape of the photograph — the one place in the app that shows the WHOLE image rather
 * than a cropped cell, so `ContentScale.Fit` and a box whose aspect comes from [photoAspect].
 *
 * Sized by what is there, which a fixed 4:3 reservation could not be. An item with NO photo now gets a compact
 * dashed **Add a photo** row of [ADD_PHOTO_DP], not a third of the viewport painted `surfaceVariant` to say
 * that there is nothing to see; there is no jump to protect against, because nothing loads into a row the user
 * has to tap first. An item WITH one gets that photo's own ratio, clamped, so an upright phone photograph fills
 * the width instead of being pillarboxed inside a landscape box with bare ground down both sides.
 */
@Composable
private fun PhotoBlock(
    state: ItemUiState,
    images: ImageLoader?,
    onOpenPhoto: () -> Unit,
) {
    val item = state.item
    val image = item?.image
    val shape =
        if (image != null) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(photoAspect(image))
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        } else {
            Modifier.fillMaxWidth().heightIn(min = ADD_PHOTO_DP)
        }
    Box(shape, contentAlignment = Alignment.Center) {
        if (image != null) {
            // Viewing the photo is a read, so the image opens `Photo` for every role; `state.editable` still
            // gates **Add a photo**, and `PhotoScreen` hides Replace and Delete when `canEdit` is false.
            AsyncImage(
                model = item.imageRef(),
                imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                contentDescription = "Photo of ${item.name}",
                contentScale = ContentScale.Fit,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .testTag(Tags.ITEM_IMAGE)
                        .clickable(onClickLabel = "Open the photo", onClick = onOpenPhoto),
            )
        } else {
            DashedPanel(Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = onOpenPhoto,
                    enabled = state.editable,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_ADD_PHOTO),
                ) {
                    Text("Add a photo")
                }
            }
        }
        if (state.flashing) {
            Surface(
                // The ink, not a container: `liveContainer` is the same `--muted` grey as the photo box behind it.
                color = MaterialTheme.extended.live,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .align(Alignment.TopCenter)
                        .testTag(Tags.ITEM_FLASH),
            ) { Box(Modifier.fillMaxWidth()) }
        }
    }
}

/** Body copy, with the pencil beside it; empty, it is a dashed **Add a description** row instead of a void. */
@Composable
private fun DescriptionBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    if (state.editing == ItemField.Description) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            shape = MaterialTheme.shapes.medium,
            label = { Text("Description") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_DESCRIPTION_FIELD),
        )
        FieldError(state, "description")
        return
    }
    val description = state.item?.description.orEmpty()
    if (description.isBlank()) {
        // One node for the whole affordance: the dashed row IS the control, so `item.descriptionEdit` is on a
        // working target whether the description is there or not.
        DashedPanel(Modifier.fillMaxWidth()) {
            TextButton(
                onClick = { vm.startEdit(ItemField.Description) },
                enabled = state.editable,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_DESCRIPTION_EDIT),
            ) { Text("Add a description") }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                text = description,
                style = MaterialTheme.typography.body,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = SECONDARY_DP)
                        .clickable(enabled = state.editable, onClickLabel = "Edit the description") {
                            vm.startEdit(ItemField.Description)
                        }.testTag(Tags.ITEM_DESCRIPTION),
            )
            if (state.editable) {
                IconButton(
                    onClick = { vm.startEdit(ItemField.Description) },
                    modifier = Modifier.size(SECONDARY_DP).testTag(Tags.ITEM_DESCRIPTION_EDIT),
                ) {
                    Icon(TaldroIcons.Pencil, contentDescription = "Edit the description", Modifier.size(ICON_DP.dp))
                }
            }
        }
    }
    FieldError(state, "description")
}

/**
 * **Inside — 7 things**, hoisted here from second-to-last (3.4). The same 2-up card grid a Place draws, capped
 * at six cards, then **See all 7** into that level. This hoist is the single largest tap saving in the
 * redesign: what used to be three taps and a full scroll past photo, crumbs, name, description, quantity,
 * every property, every tag, the tag field and two scan buttons is now no scroll at all.
 *
 * It is a `Column` of rows and not a nested `LazyVerticalGrid`: a lazy grid inside a `LazyColumn` has no
 * bounded height and crashes at measure, and six cards are six cards — there is nothing to virtualise.
 *
 * For a childless item it is a dashed prompt with ONE door, **Open inside** → this item's own level, because
 * an empty box with no way in is exactly the defect §5 names.
 */
@Composable
private fun InsideBlock(
    state: ItemUiState,
    vm: ItemViewModel,
    images: ImageLoader?,
    navigator: Navigator,
) {
    val item = state.item ?: return
    val children = state.children
    // `child_count` on the item decides, not the loaded list: the children arrive on their own request after the
    // item, and a box read off its list first would otherwise flash "Nothing is in this yet" until they land.
    val total = maxOf(item.childCount, children.size.toLong())
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text =
                when (total) {
                    0L -> "Inside — nothing yet"
                    1L -> "Inside — 1 thing"
                    else -> "Inside — $total things"
                },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag(Tags.ITEM_INSIDE).semantics { heading() },
        )
        if (total == 0L) {
            // The heading already says "nothing yet"; the old "Nothing is in this yet" under it said it twice
            // (review r1, P3). The way in stays: it is where **New item here** is for this box.
            BrowseChildren(state, vm, navigator, label = "Open inside")
            return@Column
        }
        children.take(CHILDREN_SHOWN).chunked(COLUMNS).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GUTTER_DP.dp)) {
                pair.forEach { child ->
                    ItemCard(
                        item = child,
                        rowTag = Tags.itemChild(child.id),
                        enterTag = Tags.itemChildEnter(child.id),
                        onOpen = { navigator.pushItem(child.id) },
                        onEnter =
                            if (child.childCount > 0) {
                                { navigator.openBrowse(BrowseRoute(parentId = child.id)) }
                            } else {
                                null
                            },
                        images = images,
                        modifier = Modifier.weight(1f),
                    )
                }
                // A trailing odd card must not stretch across both columns: the empty half is a spacer.
                if (pair.size < COLUMNS) Box(Modifier.weight(1f))
            }
        }
        if (showsSeeAll(total)) {
            BrowseChildren(state, vm, navigator, label = "See all $total")
        }
        // A label for everything in this box, composed only when there IS something: a control that would
        // print an empty sheet is a control that lies about what it does.
        PrintContents(
            editable = state.editable,
            childIds = state.children.map { it.id },
            onOpen = navigator::openLabels,
        )
    }
}

/**
 * Spec "Printing": one label per thing inside this box. It prints the children this screen has LOADED — the
 * first page of them — which is what the sheet can name; the whole level is printed from Browse's own pick.
 * Editors only (parity #2): a label is a tag written onto each item. [editable] already excludes the trash.
 */
@Composable
fun PrintContents(
    editable: Boolean,
    childIds: List<String>,
    onOpen: (List<String>) -> Unit,
) {
    if (!editable || childIds.isEmpty()) return
    OutlinedButton(
        onClick = { onOpen(childIds) },
        shape = MaterialTheme.shapes.medium,
        border = monoOutlineEdge(),
        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_PRINT_CONTENTS),
    ) { Text("Print labels for contents") }
}

/**
 * 4.5: the way into this item's own level, where **New item here** and **Scan things into this** are. It keeps
 * `item.browseChildren` — the tag is unmoved (3.4) — and it is now composed for a CHILDLESS item too, with a
 * label that says so, which is the other half of §5's empty-box fix. Composed for every role: opening a level
 * is a read.
 */
@Composable
private fun BrowseChildren(
    state: ItemUiState,
    vm: ItemViewModel,
    navigator: Navigator,
    label: String,
) {
    if (state.item == null || state.trashed) return
    OutlinedButton(
        onClick = { navigator.openBrowse(BrowseRoute(parentId = vm.itemId)) },
        shape = MaterialTheme.shapes.medium,
        border = monoOutlineEdge(),
        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_BROWSE_CHILDREN),
    ) { Text(label) }
}

/**
 * A real two-column table on a `surfaceContainer` ground with `outlineVariant` dividers. This is where serial
 * numbers, models and warranty dates live in a home inventory, and no screen had ever given them shape.
 */
@Composable
private fun PropertiesBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    val adding = state.property?.takeIf { it.originalKey == null }
    if (state.properties.isEmpty() && adding == null && !state.editable) return
    // A card (theme.md section 7): `--card` with a 1 dp `--border` edge at the 16 radius, never a sheet's tone.
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.extended.border),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            state.properties.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val draft = state.property?.takeIf { it.index == index }
                PropertyRow(
                    index = index,
                    key = draft?.key ?: entry.first,
                    value = draft?.value ?: entry.second,
                    editing = draft != null,
                    enabled = state.editable,
                    onEdit = { vm.editProperty(index) },
                    onKeyChange = vm::setPropertyKey,
                    onValueChange = vm::setPropertyValue,
                    onRemove = { vm.removeProperty(entry.first) }.takeIf { state.editable },
                    // `enabled`, like every sibling destructive control on this screen and on `Browse`:
                    // `removeProperty` refuses while a write is in flight, so without it the 600 ms hold ran
                    // to a full ring and then did nothing at all.
                    removeEnabled = !state.busy,
                )
            }
            if (adding != null) {
                PropertyRow(
                    index = adding.index,
                    key = adding.key,
                    value = adding.value,
                    editing = true,
                    enabled = true,
                    onEdit = { },
                    onKeyChange = vm::setPropertyKey,
                    onValueChange = vm::setPropertyValue,
                )
            }
            // The property editor's own refusal (a blank key). Composed once for the whole block, not per row: a
            // server 422 names `properties.<key>` and still goes to the banner, so this node carries one message
            // at a time and 9.3's one-node-one-tag rule holds.
            FieldError(state, ItemViewModel.PROPERTIES_FIELD)
            if (state.editable) {
                TextButton(
                    onClick = vm::addProperty,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_PROP_ADD),
                ) { Text("Add detail") }
            }
        }
    }
}

/**
 * One row of the properties table: the key, dimmed, and the value, each half of what [RemoveControl] leaves, with
 * a gap between them so the two words never touch. Public, and taking plain values rather than the view model,
 * so `RowWordsTest` can compose the real row at a phone's width and measure what its words get — the same trade
 * [ItemActionRow] makes. [onRemove] null composes no Remove: a viewer's row, and the row being added.
 *
 * The cells are aligned to the TOP, not centred. A value long enough to wrap — "folding remote" beside a Remove
 * on a 360 dp phone, a serial number with a note after it — is a paragraph, and a centred key floated halfway
 * down it instead of reading as the label of its first line. In a one-line row every cell is 48 dp tall, so top
 * and centre are the same place there.
 */
@Composable
@Suppress("LongParameterList") // One argument per thing the two call sites differ in; each names them.
fun PropertyRow(
    index: Int,
    key: String,
    value: String,
    editing: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    onKeyChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onRemove: (() -> Unit)? = null,
    removeEnabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag(Tags.itemProp(index)),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(CELL_GAP_DP.dp),
    ) {
        PropertyCell(
            text = key,
            editing = editing,
            tag = Tags.itemPropKey(index),
            enabled = enabled,
            dimmed = true,
            onEdit = onEdit,
            onChange = onKeyChange,
        )
        PropertyCell(
            text = value,
            editing = editing,
            tag = Tags.itemPropValue(index),
            enabled = enabled,
            dimmed = false,
            onEdit = onEdit,
            onChange = onValueChange,
        )
        if (onRemove != null) {
            RemoveControl(
                onConfirm = onRemove,
                enabled = removeEnabled,
                modifier = Modifier.testTag(Tags.itemPropRemove(index)),
            )
        }
    }
}

/**
 * One tag and, for an editor, its [RemoveControl]. Public for the same reason as [PropertyRow].
 *
 * The badge is WEIGHTED, which makes the `Row` measure it after the bounded Remove rather than before it. It came
 * first and unweighted, so a tag as long as a QR payload — 40 to 100 characters, and the field accepts them —
 * took the whole row and left Remove zero pixels; `fill = false` keeps a short tag at its own width, and the
 * badge's own ellipsis handles the long one.
 */
@Composable
fun TagRow(
    index: Int,
    tag: String,
    onRemove: (() -> Unit)?,
    removeEnabled: Boolean = true,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TagBadge(text = tag, modifier = Modifier.weight(1f, fill = false).testTag(Tags.itemTag(index)))
        if (onRemove != null) {
            RemoveControl(
                onConfirm = onRemove,
                enabled = removeEnabled,
                modifier = Modifier.testTag(Tags.itemTagRemove(index)),
            )
        }
    }
}

/**
 * One half of a property row. `RowScope` is the point: an `OutlinedTextField` carries a 280 dp default
 * minimum width, so two of them side by side ask for 560 dp and the value cell — the one flow 04 taps as
 * `item.propValue.0` — is laid out past the right edge of a portrait phone. `weight(1f)` hands each cell a
 * fixed width instead, which the field's `defaultMinSize` cannot widen.
 */
@Composable
@Suppress("LongParameterList")
private fun RowScope.PropertyCell(
    text: String,
    editing: Boolean,
    tag: String,
    enabled: Boolean,
    dimmed: Boolean,
    onEdit: () -> Unit,
    onChange: (String) -> Unit,
) {
    if (editing) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).testTag(tag),
        )
    } else {
        Text(
            text = text,
            style = if (dimmed) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.body,
            color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = SECONDARY_DP)
                    .clickable(enabled = enabled) { onEdit() }
                    .padding(vertical = 12.dp)
                    .testTag(tag),
        )
    }
}

@Composable
private fun TagsBlock(
    state: ItemUiState,
    vm: ItemViewModel,
    onOpenCamera: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.tags.forEachIndexed { index, tag ->
            TagRow(
                index = index,
                tag = tag,
                onRemove = { vm.removeTag(tag) }.takeIf { state.editable },
                // `enabled`, for the same reason as the property Remove above: `removeTag` refuses while a write
                // is in flight, and a hold that fills its ring and does nothing is a broken control.
                removeEnabled = !state.busy,
            )
        }
        // 4.5: one field, three fills. The field is composed whenever the item is editable and no other editor
        // is open — nothing opens it — and **Scan NFC tag** only while it is blank, so a typed value and an
        // armed NFC read can never contend (the machine queues any scan whose context is dirty). **Scan QR
        // code** stays composed with the field: it reaches no part of the pipeline, so it inherits none of that
        // restriction, and a user three characters into a long code must not have to erase them to reach the
        // camera.
        val noOtherEditor = state.editing == null && state.property == null
        if (state.editable && !state.linking && noOtherEditor) {
            OutlinedTextField(
                value = state.tagDraft,
                onValueChange = vm::setTagDraft,
                // Not singleLine: a QR payload is a URL 40-100 characters long, and the whole reason it lands in
                // the field rather than being written is that you can read and trim it before **Save**.
                maxLines = 3,
                // Done, not the multi-line default of a return key. A tag never holds a line break, and on iOS
                // return was the only key there was: it adds a line and closes nothing, iOS has no system Back
                // to take the keyboard down, and Save leaves the field focused -- so the keyboard stayed over
                // the screen with no way to close it (e2e flow 13 on the simulator, run ios-b3). Done's default
                // action hides it (flow 13 green with this line, run ios-b4).
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                shape = MaterialTheme.shapes.medium,
                label = { Text("Tag") },
                modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_TAG_FIELD),
            )
            FieldError(state, ItemViewModel.TAGS_FIELD)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.tagDraft.isBlank()) {
                    TextButton(
                        onClick = vm::addTagByScan,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_TAG_ADD_BY_SCAN),
                    ) { Text("Scan NFC tag") }
                }
                // 4.5: the payload lands in the field, where it can be read and trimmed before **Save** — the
                // deliberate difference from **Scan NFC tag**, which reaches the pipeline. Composed on
                // `state.editable` and not on `codeScanner != null`: on a camera-less phone or a denied
                // permission, `CameraPanel`'s own panel is what says so.
                TextButton(
                    onClick = onOpenCamera,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_TAG_CAMERA),
                ) { Text("Scan QR code") }
            }
        }
        if (state.linking) {
            Surface(
                color = MaterialTheme.extended.unknownContainer,
                contentColor = MaterialTheme.extended.onUnknownContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                // A status carries an icon and words, never a tint alone (theme.md section 5).
                Row(
                    Modifier.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(TaldroIcons.Nfc, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
                    Text(
                        text = "Hold the new tag to the phone",
                        color = MaterialTheme.extended.onUnknownContainer,
                        modifier = Modifier.weight(1f).testTag(Tags.ITEM_LINKING_BANNER),
                    )
                    TextButton(
                        onClick = vm::cancelLinking,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_LINKING_CANCEL),
                    ) { Text("Cancel") }
                }
            }
        }
    }
}

/**
 * "Added 4 Mar · changed 2 days ago". `created_at` and `updated_at` are on every `ItemDto` and were rendered
 * nowhere in the app at all before step 1 gave `commonMain` a date helper to render them with.
 */
@Composable
private fun FooterBlock(state: ItemUiState) {
    val item = state.item ?: return
    Text(
        text = "Added ${formatDate(item.createdAt)} · changed ${formatRelative(item.updatedAt)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag(Tags.ITEM_FOOTER),
    )
}

@Composable
private fun FieldError(
    state: ItemUiState,
    field: String,
) {
    val message = state.fieldErrors[field] ?: return
    Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.body,
        modifier = Modifier.testTag(Tags.itemFieldError(field)),
    )
}

/**
 * The thumb zone (3.3, as amended). **Edit** is the 56 dp primary on every platform (review r1, P2 #12) and it
 * is LAST, which is what the content-height bar's reach guarantee is built on. Above it, the same secondaries the
 * web has, in two even rows: **Move…**, **Add inside** and **Print label**, then **Put things in this** and the
 * destructive **Trash**. Rows and not an overflow menu, because Maestro cannot reach a popup and every one of
 * these is a flow's step. **Edit** opens the name's editor -- this screen's editor is one field at a time (see
 * [ItemScreen]) and every other field keeps its own pencil.
 */
@Composable
private fun ItemThumbBar(
    state: ItemUiState,
    vm: ItemViewModel,
    navigator: Navigator,
    onEdit: () -> Unit,
) {
    ThumbBar {
        state.error?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.ITEM_ERROR,
                codeTag = Tags.ITEM_ERROR_CODE,
                retryTag = Tags.ITEM_ERROR_RETRY,
                onRetry = vm::retry,
            )
        }
        // A scan held behind a dirty field (5.9). Nothing else on this screen renders `queued`, so without this
        // a read taken while a tag or a name is half typed is silent.
        if (state.queued) QueuedChip()
        if (state.trashed) {
            // The icon and the words carry the state; the ink alone would not (theme.md section 5).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    TaldroIcons.Trash,
                    contentDescription = null,
                    tint = MaterialTheme.extended.onTrashedContainer,
                    modifier = Modifier.size(ICON_DP.dp),
                )
                Text(
                    text = state.item?.deletedAt?.let { "In the trash since ${formatDate(it)}" } ?: "In the trash",
                    color = MaterialTheme.extended.onTrashedContainer,
                    modifier = Modifier.weight(1f).testTag(Tags.ITEM_TRASHED_BANNER),
                )
            }
        }
        when {
            state.dirty ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        onClick = vm::cancel,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.ITEM_CANCEL),
                    ) { Text("Cancel") }
                    Button(
                        onClick = vm::save,
                        enabled = !state.busy,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.height(PRIMARY_DP).weight(1f).testTag(Tags.ITEM_SAVE),
                    ) { Text("Save") }
                }
            state.trashed && state.canEdit ->
                Button(
                    onClick = vm::restore,
                    enabled = !state.busy,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().height(PRIMARY_DP).testTag(Tags.ITEM_RESTORE),
                ) { Text("Restore") }
            state.editable ->
                ItemEditorActions(
                    hasChildren = (state.item?.childCount ?: 0) > 0,
                    busy = state.busy,
                    onEdit = onEdit,
                    onMove = { navigator.openBrowse(BrowseRoute(pickMoveOf = vm.itemId)) },
                    // A NEW item inside this one: the whole New item form with this as its place (review r1).
                    onAddInside = { navigator.openDraftForm(parentId = vm.itemId, name = "") },
                    onPrintLabel = { navigator.openLabels(listOf(vm.itemId)) },
                    onStowInto = {
                        navigator.popToScan()
                        vm.stowInto()
                    },
                    onTrash = vm::trash,
                )
            else ->
                Text("Viewer in ${state.inventoryName.orEmpty()}", style = MaterialTheme.typography.body)
        }
    }
}

/**
 * An editor's whole action block, in the [ThumbBar]: the two secondary rows, then **Edit**, the one primary, LAST.
 * Public and on plain values so `ItemActionRowTest` composes the real block and measures it.
 */
@Composable
@Suppress("LongParameterList")
fun ItemEditorActions(
    hasChildren: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    onMove: () -> Unit,
    onAddInside: () -> Unit,
    onPrintLabel: () -> Unit,
    onStowInto: () -> Unit,
    onTrash: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ItemMoveRow(onMove = onMove, onAddInside = onAddInside, onPrintLabel = onPrintLabel)
        ItemActionRow(hasChildren = hasChildren, busy = busy, onStowInto = onStowInto, onTrash = onTrash)
        Button(
            onClick = onEdit,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().height(PRIMARY_DP).testTag(Tags.ITEM_EDIT),
        ) {
            Icon(TaldroIcons.Pencil, contentDescription = null, modifier = Modifier.size(ICON_DP.dp))
            Spacer(Modifier.width(8.dp))
            Text("Edit")
        }
    }
}

/**
 * The first secondary row: **Move…**, **Add inside** and **Print label**, equal thirds. Move… was the filled
 * primary and Print label a text button beside the tags; the web has had them in one row of secondaries all
 * along (review r1, P2 #12). **Add inside** creates a NEW item in this one, which the web had and the apps did
 * not; it is not **Put things in this** below, which moves things that already exist. A third in this row
 * rather than a row of its own, because the thumb bar is height-capped. The narrow padding is what lets
 * "Print label" fit a third of 360 dp; at a large font a label wraps rather than being cut.
 */
@Composable
fun ItemMoveRow(
    onMove: () -> Unit,
    onAddInside: () -> Unit,
    onPrintLabel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, tag, onClick) in listOf(
            Triple("Move…", Tags.ITEM_MOVE, onMove),
            Triple(ADD_INSIDE, Tags.ITEM_ADD_INSIDE, onAddInside),
            Triple("Print label", Tags.ITEM_PRINT_LABEL, onPrintLabel),
        )) {
            OutlinedButton(
                onClick = onClick,
                shape = MaterialTheme.shapes.medium,
                border = monoOutlineEdge(),
                contentPadding = THIRD_PADDING,
                modifier = Modifier.heightIn(min = SECONDARY_DP).weight(1f).testTag(tag),
            ) { Text(label, textAlign = TextAlign.Center) }
        }
    }
}

/** Creates a new item inside this one; the same words on the web and both apps. */
const val ADD_INSIDE: String = "Add inside"

/** A third of a 360 dp row leaves no room for the default 24 dp sides. */
private val THIRD_PADDING = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

/**
 * The editable item's secondary row: **Put things in this** beside the trash control, which is a
 * [HoldToConfirm] when the item has children and a plain 48 dp target otherwise (4.5).
 *
 * **Both children carry a weight, and that is the whole point of this being one composable.** `HoldToConfirm`
 * lays its content out in a `fillMaxWidth` row, and a `Row` measures its UNWEIGHTED children first, against the
 * full width — so an unweighted trash control took the entire row and left `weight(1f)` **Put things in this**
 * exactly zero pixels. The stow control was invisible and unreachable on every BOX in the app, which is the one
 * kind of item you would want to scan things into; a leaf was fine, because its trash is an `OutlinedButton`
 * that wraps its content. Nothing caught it: no flow taps `item.stowInto` and, at zero width, it is still in
 * the semantics tree for anything that only looks the tag up.
 *
 * Public, and taking plain values rather than the view model, so `ItemActionRowTest` can compose the real row
 * at a known width and measure both targets.
 */
@Composable
fun ItemActionRow(
    hasChildren: Boolean,
    busy: Boolean,
    onStowInto: () -> Unit,
    onTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = onStowInto,
            shape = MaterialTheme.shapes.medium,
            border = monoOutlineEdge(),
            modifier = Modifier.heightIn(min = SECONDARY_DP).weight(STOW_WEIGHT).testTag(Tags.ITEM_STOW_INTO),
        ) { Text("Put things in this") }
        if (hasChildren) {
            // The `label:` overload, which draws the outline and the `md` radius itself. The content overload
            // draws no container at all, so a BOX's Trash was a bare word floating beside an outlined **Put
            // things in this** — the same control, in the same row, looking like two different kinds of thing
            // depending on whether the item happened to have children.
            // Destructive on every platform (review r1, P2 #12): the red edge and the red word, as the web's. No
            // icon here: `HoldToConfirm` draws none, and a box's Trash and a leaf's must look like one control.
            HoldToConfirm(
                label = "Trash",
                onConfirm = onTrash,
                enabled = !busy,
                destructive = true,
                modifier = Modifier.heightIn(min = SECONDARY_DP).weight(TRASH_WEIGHT).testTag(Tags.ITEM_TRASH),
            )
        } else {
            val red = MaterialTheme.colorScheme.error
            OutlinedButton(
                onClick = onTrash,
                enabled = !busy,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(MONO_EDGE_DP.dp, if (busy) red.copy(alpha = MONO_EDGE_DISABLED_ALPHA) else red),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = red),
                modifier = Modifier.heightIn(min = SECONDARY_DP).weight(TRASH_WEIGHT).testTag(Tags.ITEM_TRASH),
            ) { Text("Trash") }
        }
    }
}

/** Two thirds to the long label, one third to the short one, so neither wraps at 360 dp. */
private const val STOW_WEIGHT = 2f
private const val TRASH_WEIGHT = 1f

private const val ICON_DP = 20

/** The name's place among the list's blocks: after the locate block. What **Edit** scrolls up to. */
private const val NAME_BLOCK_INDEX = 1

/** **Attach receipt** takes a photo or a PDF (#377); a photo is compressed afterwards, so it may arrive larger. */
private val RECEIPT_TYPES = listOf("image/jpeg", "image/png", "application/pdf")
private const val RECEIPT_READ_LIMIT = 4 * ReceiptLimits.DOCUMENT_MAX_BYTES

/** Between a property's key and its value, so a wrapped key never runs into the value beside it. */
private const val CELL_GAP_DP = 8

/** The photoless **Add a photo** row: one secondary target plus the dashed panel's own padding. */
private val ADD_PHOTO_DP = 72.dp

/** A secondary (outline) button's edge, docs/design/theme.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun monoOutlineEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(MONO_EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = MONO_EDGE_DISABLED_ALPHA))
}

private const val MONO_EDGE_DP = 1.5f
private const val MONO_EDGE_DISABLED_ALPHA = 0.12f
