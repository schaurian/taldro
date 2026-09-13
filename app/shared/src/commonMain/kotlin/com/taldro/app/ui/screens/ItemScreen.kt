package com.taldro.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.imageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.scan.CodeScanner
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.ItemField
import com.taldro.app.vm.ItemUiState
import com.taldro.app.vm.ItemViewModel

/**
 * One item (4.5). Every edit is its own Save / Cancel pair in the `ThumbBar`; crumbs go through
 * `Navigator.openAncestor`, children through `pushItem`, Move through `BrowseRoute(pickMoveOf)`. The screen
 * re-fetches on every `ON_RESUME` of its back-stack entry, which is the only refresh rule.
 */
@Composable
fun ItemScreen(
    vm: ItemViewModel,
    navigator: Navigator,
    images: ImageLoader?,
    codeScanner: CodeScanner? = null,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    // 4.5: the QR fill of the tag field. Task 11 composed item.tagCamera with an inert onClick.
    var tagCameraOpen by rememberSaveable { mutableStateOf(false) }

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
        // `statusBarsPadding`: `ItemHeader` is the first child, so the photo — and **Add photo**, the control
        // inside it — ran under the status bar and the clock. `navigationBarsPadding`: the `ThumbBar`'s row of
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
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                item {
                    ItemHeader(state, images) {
                        navigator.openPhoto(vm.itemId, capture = state.item?.image == null)
                    }
                }
                item { CrumbRow(state, navigator) }
                item { NameBlock(state, vm) }
                item { DescriptionBlock(state, vm) }
                item { QuantityBlock(state, vm) }
                item { PropertiesBlock(state, vm) }
                item { TagsBlock(state, vm, onOpenCamera = { tagCameraOpen = true }) }
                items(state.children.size) { index -> ChildRow(state.children[index], images, navigator) }
                item { ChildrenFooter(state) }
                item { BrowseChildren(state, vm, navigator) }
            }
            ItemThumbBar(state, vm, navigator)
        }
        if (tagCameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = { tag ->
                    vm.setTagDraft(tag.value)
                    tagCameraOpen = false
                },
                onClose = { tagCameraOpen = false },
                modifier = Modifier.fillMaxSize(),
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
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
        Text(
            text = "That item is gone",
            style = MaterialTheme.typography.itemName,
            modifier = Modifier.testTag(Tags.ITEM_GONE),
        )
        Button(
            onClick = onBack,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_GONE_BACK),
        ) { Text("Back") }
    }
}

@Composable
private fun ItemHeader(
    state: ItemUiState,
    images: ImageLoader?,
    onOpenPhoto: () -> Unit,
) {
    val item = state.item
    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        if (item?.image != null) {
            // Viewing the photo is a read, so the image opens `Photo` for every role; `state.editable` still
            // gates **Add photo**, and `PhotoScreen` hides Replace and Delete when `canEdit` is false.
            AsyncImage(
                model = item.imageRef(),
                imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                contentDescription = "Photo of ${item.name}",
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .testTag(Tags.ITEM_IMAGE)
                        .clickable(onClick = onOpenPhoto),
            )
        } else {
            TextButton(
                onClick = onOpenPhoto,
                enabled = state.editable,
                modifier = Modifier.height(48.dp).testTag(Tags.ITEM_ADD_PHOTO),
            ) {
                Text("Add photo")
            }
        }
        if (state.flashing) {
            Surface(
                color = MaterialTheme.extended.liveContainer,
                modifier = Modifier.fillMaxWidth().height(8.dp).testTag(Tags.ITEM_FLASH),
            ) { Box(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun CrumbRow(
    state: ItemUiState,
    navigator: Navigator,
) {
    Breadcrumb(
        root = null,
        rootTag = null,
        crumbs = state.crumbs,
        tagFor = { id -> Tags.itemCrumb(id) },
        onRoot = { },
        onCrumb = { id -> navigator.openAncestor(id) },
    )
}

@Composable
private fun NameBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    if (state.editing == ItemField.Name) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_NAME_FIELD),
        )
    } else {
        Text(
            text = state.item?.name.orEmpty(),
            style = MaterialTheme.typography.itemName,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Name) }
                    .testTag(Tags.ITEM_NAME),
        )
    }
    FieldError(state, "name")
}

@Composable
private fun DescriptionBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    if (state.editing == ItemField.Description) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            label = { Text("Description") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_DESCRIPTION_FIELD),
        )
    } else {
        Text(
            text = state.item?.description.orEmpty(),
            style = MaterialTheme.typography.body,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Description) }
                    .testTag(Tags.ITEM_DESCRIPTION),
        )
    }
    FieldError(state, "description")
}

@Composable
private fun QuantityBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    val editing = state.editing == ItemField.Quantity
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text =
                if (editing) {
                    state.draft
                } else {
                    state.item
                        ?.quantity
                        ?.toString()
                        .orEmpty()
                },
            style = MaterialTheme.typography.itemName,
            modifier =
                Modifier
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Quantity) }
                    .testTag(Tags.ITEM_QUANTITY),
        )
        if (editing) {
            TextButton(
                onClick = { vm.stepQuantity(-1) },
                modifier = Modifier.size(48.dp).testTag(Tags.ITEM_QTY_MINUS),
            ) { Text("-") }
            TextButton(
                onClick = { vm.stepQuantity(1) },
                modifier = Modifier.size(48.dp).testTag(Tags.ITEM_QTY_PLUS),
            ) { Text("+") }
        }
    }
    FieldError(state, "quantity")
}

@Composable
private fun PropertiesBlock(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    state.properties.forEachIndexed { index, entry ->
        val draft = state.property?.takeIf { it.index == index }
        Row(
            Modifier.fillMaxWidth().testTag(Tags.itemProp(index)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PropertyCell(
                text = draft?.key ?: entry.first,
                editing = draft != null,
                tag = Tags.itemPropKey(index),
                enabled = state.editable,
                onEdit = { vm.editProperty(index) },
                onChange = vm::setPropertyKey,
            )
            PropertyCell(
                text = draft?.value ?: entry.second,
                editing = draft != null,
                tag = Tags.itemPropValue(index),
                enabled = state.editable,
                onEdit = { vm.editProperty(index) },
                onChange = vm::setPropertyValue,
            )
            if (state.editable) {
                // `enabled`, like every sibling destructive control on this screen and on `Browse`:
                // `removeProperty` refuses while a write is in flight, so without it the 600 ms hold ran to a
                // full ring and then did nothing at all.
                HoldToConfirm(
                    onConfirmed = { vm.removeProperty(entry.first) },
                    enabled = !state.busy,
                    modifier = Modifier.size(48.dp).testTag(Tags.itemPropRemove(index)),
                ) { Text("Remove") }
            }
        }
    }
    val adding = state.property?.takeIf { it.originalKey == null }
    if (adding != null) {
        Row(
            Modifier.fillMaxWidth().testTag(Tags.itemProp(adding.index)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PropertyCell(adding.key, true, Tags.itemPropKey(adding.index), true, { }, vm::setPropertyKey)
            PropertyCell(adding.value, true, Tags.itemPropValue(adding.index), true, { }, vm::setPropertyValue)
        }
    }
    // The property editor's own refusal (a blank key). Composed once for the whole block, not per row: a
    // server 422 names `properties.<key>` and still goes to the banner, so this node carries one message at a
    // time and 9.3's one-node-one-tag rule holds.
    FieldError(state, ItemViewModel.PROPERTIES_FIELD)
    if (state.editable) {
        TextButton(onClick = vm::addProperty, modifier = Modifier.height(48.dp).testTag(Tags.ITEM_PROP_ADD)) {
            Text("Add property")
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
private fun RowScope.PropertyCell(
    text: String,
    editing: Boolean,
    tag: String,
    enabled: Boolean,
    onEdit: () -> Unit,
    onChange: (String) -> Unit,
) {
    if (editing) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            singleLine = true,
            modifier = Modifier.weight(1f).testTag(tag),
        )
    } else {
        Text(
            text = text,
            style = MaterialTheme.typography.body,
            modifier = Modifier.weight(1f).clickable(enabled = enabled) { onEdit() }.testTag(tag),
        )
    }
}

@Composable
private fun TagsBlock(
    state: ItemUiState,
    vm: ItemViewModel,
    onOpenCamera: () -> Unit,
) {
    state.tags.forEachIndexed { index, tag ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tag, style = MaterialTheme.typography.tagMono, modifier = Modifier.testTag(Tags.itemTag(index)))
            if (state.editable) {
                // `enabled`, for the same reason as the property Remove above: `removeTag` refuses while a
                // write is in flight, and a hold that fills its ring and does nothing is a broken control.
                HoldToConfirm(
                    onConfirmed = { vm.removeTag(tag) },
                    enabled = !state.busy,
                    modifier = Modifier.size(48.dp).testTag(Tags.itemTagRemove(index)),
                ) { Text("Remove") }
            }
        }
    }
    // 4.5: one field, three fills. The field is composed whenever the item is editable and no other editor is
    // open — nothing opens it — and **Scan NFC tag** only while it is blank, so a typed value and an armed NFC
    // read can never contend (the machine queues any scan whose context is dirty). **Scan QR code** stays
    // composed with the field: it reaches no part of the pipeline, so it inherits none of that restriction, and
    // a user three characters into a long code must not have to erase them to reach the camera.
    val noOtherEditor = state.editing == null && state.property == null
    if (state.editable && !state.linking && noOtherEditor) {
        OutlinedTextField(
            value = state.tagDraft,
            onValueChange = vm::setTagDraft,
            // Not singleLine: a QR payload is a URL 40-100 characters long, and the whole reason it lands in
            // the field rather than being written is that you can read and trim it before **Save**.
            maxLines = 3,
            label = { Text("Tag") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_TAG_FIELD),
        )
        FieldError(state, ItemViewModel.TAGS_FIELD)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.tagDraft.isBlank()) {
                TextButton(
                    onClick = vm::addTagByScan,
                    modifier = Modifier.height(48.dp).testTag(Tags.ITEM_TAG_ADD_BY_SCAN),
                ) { Text("Scan NFC tag") }
            }
            // 4.5: the payload lands in the field, where it can be read and trimmed before **Save** — the
            // deliberate difference from **Scan NFC tag**, which reaches the pipeline. Composed on
            // `state.editable` and not on `codeScanner != null`: on a camera-less phone or a denied
            // permission, `CameraPanel`'s own panel is what says so.
            TextButton(
                onClick = onOpenCamera,
                modifier = Modifier.height(48.dp).testTag(Tags.ITEM_TAG_CAMERA),
            ) { Text("Scan QR code") }
        }
    }
    if (state.linking) {
        Surface(color = MaterialTheme.extended.unknownContainer, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Hold the new tag to the phone",
                    color = MaterialTheme.extended.onUnknownContainer,
                    modifier = Modifier.weight(1f).testTag(Tags.ITEM_LINKING_BANNER),
                )
                TextButton(
                    onClick = vm::cancelLinking,
                    modifier = Modifier.height(48.dp).testTag(Tags.ITEM_LINKING_CANCEL),
                ) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ChildRow(
    child: ItemDto,
    images: ImageLoader?,
    navigator: Navigator,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable { navigator.pushItem(child.id) }
            .testTag(Tags.itemChild(child.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = child.thumbRef(),
            imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Text(child.name, style = MaterialTheme.typography.body, modifier = Modifier.weight(1f))
        if (child.childCount > 0) Text("${child.childCount}", style = MaterialTheme.typography.body)
    }
}

@Composable
private fun ChildrenFooter(state: ItemUiState) {
    if (state.childrenCapped) Text("first 1000", style = MaterialTheme.typography.body)
}

/**
 * 4.5: the way into this item's own level in `Browse`, where **New item** is. `Browse` composes an **Enter**
 * chevron only on rows with `child_count > 0` (4.7), so without this the level of a box with no children is
 * unreachable and nothing could ever be created inside one. Composed for every role: opening a level is a read.
 */
@Composable
private fun BrowseChildren(
    state: ItemUiState,
    vm: ItemViewModel,
    navigator: Navigator,
) {
    if (state.item == null || state.trashed) return
    TextButton(
        onClick = { navigator.openBrowse(BrowseRoute(parentId = vm.itemId)) },
        modifier = Modifier.height(48.dp).testTag(Tags.ITEM_BROWSE_CHILDREN),
    ) { Text("Browse & add inside") }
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

/** 3.3: the bottom 40 % holds the primary and every destructive action, and the Save / Cancel pair. */
@Composable
private fun ItemThumbBar(
    state: ItemUiState,
    vm: ItemViewModel,
    navigator: Navigator,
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
            Text(
                text = "In trash since ${state.item?.deletedAt}",
                color = MaterialTheme.extended.onTrashedContainer,
                modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_TRASHED_BANNER),
            )
        }
        when {
            state.dirty ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = vm::save,
                        enabled = !state.busy,
                        modifier = Modifier.height(56.dp).weight(1f).testTag(Tags.ITEM_SAVE),
                    ) { Text("Save") }
                    TextButton(
                        onClick = vm::cancel,
                        modifier = Modifier.height(48.dp).testTag(Tags.ITEM_CANCEL),
                    ) { Text("Cancel") }
                }
            state.trashed && state.canEdit ->
                Button(
                    onClick = vm::restore,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.ITEM_RESTORE),
                ) { Text("Restore") }
            state.editable ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { navigator.openBrowse(BrowseRoute(pickMoveOf = vm.itemId)) },
                        modifier = Modifier.height(56.dp).testTag(Tags.ITEM_MOVE),
                    ) { Text("Move…") }
                    Button(
                        onClick = {
                            navigator.popToScan()
                            vm.stowInto()
                        },
                        modifier = Modifier.height(56.dp).testTag(Tags.ITEM_STOW_INTO),
                    ) { Text("Put things in this") }
                    TrashControl(state, vm)
                }
            else ->
                Text("Viewer in ${state.inventoryName.orEmpty()}", style = MaterialTheme.typography.body)
        }
    }
}

/** 4.5: `HoldToConfirm` when the item has children, a plain 48 dp target otherwise. */
@Composable
private fun TrashControl(
    state: ItemUiState,
    vm: ItemViewModel,
) {
    val hasChildren = (state.item?.childCount ?: 0) > 0
    if (hasChildren) {
        HoldToConfirm(
            onConfirmed = vm::trash,
            enabled = !state.busy,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_TRASH),
        ) { Text("Trash") }
    } else {
        Button(
            onClick = vm::trash,
            enabled = !state.busy,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_TRASH),
        ) { Text("Trash") }
    }
}
