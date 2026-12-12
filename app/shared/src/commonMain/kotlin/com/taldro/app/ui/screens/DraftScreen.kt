package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.platform.ImageSource
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.AiDisclosure
import com.taldro.app.ui.components.DraftedChip
import com.taldro.app.ui.components.DraftedMark
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.TagBadges
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.draftedField
import com.taldro.app.vm.DRAFT_QUANTITY
import com.taldro.app.vm.DraftEvent
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.DraftViewModel
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PlacePickerState
import com.taldro.app.vm.ReceiptCopy
import com.taldro.app.vm.addCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.coroutines.cancellation.CancellationException

/**
 * A photograph of a thing you do not own yet, and the form it fills in.
 *
 * It renders and decides nothing: which of the API's answers becomes which sentence, what a draft fills and
 * what it only offers, and when anything is written are all `DraftViewModel`'s. The one rule visible here is
 * that **Add** is the only control that writes: everything above it is a suggestion nobody has accepted, and
 * the photograph survives every failure so a refused draft costs a correction rather than a second picture.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class) // BackHandler, as `FindPanel` uses it.
fun DraftScreen(
    vm: DraftViewModel,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    onClose: () -> Unit,
    onCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** #378: **Add n to it** landed; the host closes the form and opens that item. */
    onAdded: (String, Int) -> Unit = { _, _ -> },
    /** #378: **Open** on a row pushes the item over the form. */
    onOpenItem: (String) -> Unit = {},
    /** #377: **AI read a receipt**, the capture stage's third mode; null hides it (no `ai.receipts` here). */
    onReceipt: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is DraftEvent.Created -> onCreated(event.itemId)
                is DraftEvent.Added -> onAdded(event.itemId, event.n)
            }
        }
    }
    // Back closes the in-screen picker before it leaves the screen (#374).
    BackHandler(enabled = state.placePicker != null) { vm.closePlacePicker() }
    // A camera opened from the form's **Add a photo** goes back to the form, with what was typed (review r1).
    val backToForm = state.stage == DraftStage.Capturing && state.photoFromForm
    BackHandler(enabled = backToForm) { vm.backToForm() }
    // The permission is asked for on entry and answered by CameraPreview's launcher, exactly as PhotoScreen
    // does it: the request goes into the scanner's BUFFERED channel and waits for that collector.
    LaunchedEffect(codeScanner, cameraState, state.stage) {
        if (state.stage == DraftStage.Capturing && cameraState == CodeScannerState.PermissionRequired) {
            codeScanner?.requestPermission()
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.DRAFT_ROOT),
    ) {
        ScreenHeader(
            title = "New item",
            backTag = Tags.DRAFT_BACK,
            onBack = { if (backToForm) vm.backToForm() else onClose() },
        )
        when (state.stage) {
            DraftStage.Capturing ->
                CaptureStage(codeScanner, imageSource, vm, scope, Modifier.weight(1f), onReceipt)

            DraftStage.Editing ->
                state.placePicker?.let { picker ->
                    PlacePicker(
                        picker,
                        PlacePickerActions(
                            setQuery = vm::setPlaceQuery,
                            pick = vm::pickPlace,
                            confirm = vm::confirmPlace,
                            cancel = vm::closePlacePicker,
                        ),
                        Modifier.weight(1f),
                    )
                } ?: DraftForm(
                    state = state,
                    actions =
                        DraftFormActions(
                            setName = vm::setName,
                            setDescription = vm::setDescription,
                            clearDraftedName = vm::clearDraftedName,
                            clearDraftedDescription = vm::clearDraftedDescription,
                            setPropertyKey = vm::setPropertyKey,
                            setPropertyValue = vm::setPropertyValue,
                            removeProperty = vm::removeProperty,
                            addProperty = vm::addProperty,
                            acceptTag = vm::acceptTag,
                            retake = vm::retake,
                            takePhoto = vm::takePhoto,
                            draftNow = vm::draftNow,
                            changePlace = vm::openPlacePicker,
                            openDuplicate = onOpenItem,
                            addToDuplicate = vm::addToDuplicate,
                            dismissDuplicate = vm::dismissDuplicate,
                        ),
                    modifier = Modifier.weight(1f),
                )
        }
        state.error?.let {
            ErrorBanner(error = it, tag = Tags.DRAFT_ERROR, codeTag = Tags.DRAFT_ERROR_CODE)
        }
        // **Add** is hidden while the picker is open: the picker's own confirm is the one primary then.
        if (state.stage == DraftStage.Editing && state.placePicker == null) {
            // Only **Add** is here. The manual draft lives in the form, beside the notice that makes a
            // person reach for it, and `ThumbBar` caps at 45 % of the screen: two stacked full-width
            // controls in it is what pushes a primary off the bottom edge.
            ThumbBar {
                // Print label (#420): nothing at all while this inventory has no printer.
                PrintLabelSwitch(state = vm.printState.collectAsState().value, onToggle = vm::setPrintOn)
                Button(
                    onClick = vm::save,
                    enabled = state.canSave,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.DRAFT_SAVE),
                ) { Text("Add") }
            }
        }
    }
}

/**
 * `null` means the person cancelled the picker; a throw means the camera or the picker refused. The two are
 * not the same answer (spec 11.5), which is why this wrapper exists rather than one `runCatching`.
 */
@Suppress("TooGenericExceptionCaught")
private suspend fun DraftViewModel.take(source: suspend () -> ByteArray?) {
    try {
        captured(source())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        captureFailed(failure)
    }
}

@Composable
private fun CaptureStage(
    codeScanner: CodeScanner?,
    imageSource: ImageSource,
    vm: DraftViewModel,
    scope: CoroutineScope,
    modifier: Modifier = Modifier,
    onReceipt: (() -> Unit)? = null,
) {
    Box(modifier.fillMaxSize()) {
        // Composed for every camera state, as on the photo screen: `CameraPreview` owns the sole permission
        // launcher, and gating it on Ready strands `requestPermission()` on its CompletableDeferred forever.
        if (codeScanner != null) {
            CameraPreview(codeScanner, Modifier.fillMaxSize().testTag(Tags.DRAFT_PREVIEW))
        }
        Row(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { scope.launch { vm.take { imageSource.pick() } } },
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.DRAFT_PICK),
            ) { Text("Gallery") }
            Button(
                onClick = { scope.launch { vm.take { imageSource.capture() } } },
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.DRAFT_SHUTTER),
            ) { Text("Take photo") }
        }
        // #377: the third mode. Its own screen, because a receipt is read as a document, not drafted as a thing.
        if (onReceipt != null) {
            OutlinedButton(
                onClick = onReceipt,
                shape = MaterialTheme.shapes.medium,
                border = monoOutlineEdge(),
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp)
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.RECEIPT_ENTRY_MODE),
            ) { Text(CAPTURE_RECEIPT_LABEL) }
        }
    }
}

/**
 * The capture stage's receipt entry says what the web's New item says, "AI read a receipt" (design review r2:
 * Android read "Receipt (AI)" where the web read "AI read a receipt" for the same control).
 */
internal const val CAPTURE_RECEIPT_LABEL: String = ReceiptCopy.ENTRY

/**
 * Everything the form can do, as plain lambdas, so an instrumented test composes it without a view model,
 * a graph or an engine -- the shape `SignInActions` and `TokensActions` already use here.
 */
@Suppress("LongParameterList") // One lambda per control; a class of lambdas is the same list with a name.
class DraftFormActions(
    val setName: (String) -> Unit = {},
    val setDescription: (String) -> Unit = {},
    /** A drafted chip was dismissed: the value AND the mark go, in one call. See `DraftViewModel`. */
    val clearDraftedName: () -> Unit = {},
    val clearDraftedDescription: () -> Unit = {},
    val setPropertyKey: (Int, String) -> Unit = { _, _ -> },
    val setPropertyValue: (Int, String) -> Unit = { _, _ -> },
    val removeProperty: (Int) -> Unit = {},
    val addProperty: () -> Unit = {},
    val acceptTag: (String) -> Unit = {},
    val retake: () -> Unit = {},
    /** **Add a photo** on a form opened without one (review r1): to the camera, keeping what is typed. */
    val takePhoto: () -> Unit = {},
    val draftNow: () -> Unit = {},
    /** #374: **Change** on the Goes in row opens the in-screen picker. */
    val changePlace: () -> Unit = {},
    /** #378: a row's **Open**, **Add n to it** and ✕. */
    val openDuplicate: (String) -> Unit = {},
    val addToDuplicate: (DuplicateMatch) -> Unit = {},
    val dismissDuplicate: (String) -> Unit = {},
)

/**
 * The filled, unsaved form. Everything on it is a suggestion nobody has accepted yet; **Add**, which lives
 * in the bar above this, is the only control that writes.
 *
 * Public rather than private so `DraftFormTest` and `AiScreenshotTest` can compose it on a device without a
 * view model, a graph or an engine -- `androidApp`'s instrumented source set is a different module, so
 * `internal` would not reach it. `ItemActionRow` is exposed for the same reason and by the same precedent.
 */
@Composable
@Suppress("LongMethod") // One form, top to bottom; splitting it would hide the order the fields are read in.
fun DraftForm(
    state: DraftUiState,
    actions: DraftFormActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = GUTTER_DP.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The photo first, and for two reasons that are the same reason: it is the one thing the person
        // already has in their hand, and it is what the AI action runs on (`NewPage.tsx`).
        SectionHeading(AiCopy.SECTION_PHOTO, first = true)
        state.photo?.let { bytes ->
            val bitmap = remember(bytes) { runCatching { bytes.decodeToImageBitmap() }.getOrNull() }
            // The NODE exists for as long as the photograph does, decodable or not. "The photo is always
            // kept" is a rule about the bytes, and a screen that showed nothing when a decoder happened to
            // refuse them would say the opposite -- to a person and to the test that pins it.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(PREVIEW_DP.dp)
                    .testTag(Tags.DRAFT_PREVIEW),
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (state.photo == null) {
            // The form opened by **Add details** has no photograph yet (review r1). The web's form offers
            // **Add a photo** and, once there is one, **AI draft from photo**; so does this one -- the capture
            // comes back here with everything typed kept, and the AI action below is the camera path's own.
            OutlinedButton(
                onClick = actions.takePhoto,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_ADD_PHOTO),
            ) { Text(if (state.canDraft) ADD_PHOTO_AI else ADD_PHOTO) }
        } else {
            TextButton(
                onClick = actions.retake,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_RETAKE),
            ) { Text("Retake") }
        }
        ProgressHairline(visible = state.drafting)
        // Here rather than in the bar, because it is the answer to the line just above it: the switch was
        // off, or an automatic attempt failed and the person may want another. After a success there is
        // nothing left to draft and it is composed nowhere. `state.drafting` is the one addition: while the
        // call is in flight the action itself carries the progress, as it does on the web, so the sentence
        // is not a second line above the control it describes.
        val offersDraft = state.canDraftNow && (!state.autoDraft || state.notice != null)
        if (state.drafting || offersDraft) {
            DraftAiBlock(
                counter = state.counter,
                generic = state.generic,
                drafting = state.drafting,
                onDraftNow = actions.draftNow,
                disclosure = false,
            )
        }
        // Review #5: who does the AI. Not inside the block above, which is composed only while there is a draft
        // to offer: with the automatic draft on, the photograph goes to the provider without a press, so the
        // line stays for as long as this screen can draft at all, before, during and after.
        if (state.canDraft) {
            AiDisclosure(generic = state.generic, tag = Tags.DRAFT_DISCLOSURE)
        }
        // Under the action that produced it, which is where a failure belongs -- and composed by the FORM
        // rather than by the block above, because a 403 that spends the last action also empties the counter
        // and takes `canDraftNow` with it. Inside the block, the sentence explaining the refusal would
        // disappear together with the control that was refused.
        state.notice?.let { line ->
            Text(
                line,
                Modifier.testTag(Tags.DRAFT_NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                state.noticeCode.orEmpty(),
                Modifier.testTag(Tags.DRAFT_NOTICE_CODE),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SectionHeading(AiCopy.SECTION_WHAT)
        MarkedField(
            value = state.name,
            onValueChange = actions.setName,
            label = "Name",
            drafted = state.nameDrafted,
            fieldTag = Tags.DRAFT_NAME,
            markTag = Tags.DRAFT_MARK_NAME,
            onClearDrafted = actions.clearDraftedName,
        )
        // #378: directly under the name, the web's place for it.
        state.duplicateRows.forEach { match ->
            DuplicateRow(
                match = match,
                addCount = addCount(match, DRAFT_QUANTITY),
                failed = state.dupAddFailed == match.id,
                adding = state.dupAdding != null,
                onOpen = { actions.openDuplicate(match.id) },
                onAdd = { actions.addToDuplicate(match) },
                onDismiss = { actions.dismissDuplicate(match.id) },
            )
        }
        MarkedField(
            value = state.description,
            onValueChange = actions.setDescription,
            label = "Description",
            drafted = state.descriptionDrafted,
            fieldTag = Tags.DRAFT_DESCRIPTION,
            markTag = Tags.DRAFT_MARK_DESCRIPTION,
            onClearDrafted = actions.clearDraftedDescription,
        )
        // #374. Not drawn when the screen was opened inside a place: that place is the person's already.
        if (!state.placeFixed) PlaceRow(state, onChange = actions.changePlace)
        // Last, because somebody may never open it -- and both halves of it are the same kind of thing: a
        // detail about the object that is not its name.
        SectionHeading(AiCopy.SECTION_DETAILS)
        state.properties.forEachIndexed { index, row ->
            Row(
                modifier = Modifier.fillMaxWidth().testTag(Tags.draftProp(index)),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = row.key,
                    onValueChange = { actions.setPropertyKey(index, it) },
                    label = { Text("Key") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).testTag(Tags.draftPropKey(index)),
                )
                OutlinedTextField(
                    value = row.value,
                    onValueChange = { actions.setPropertyValue(index, it) },
                    label = { Text("Value") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .weight(1f)
                            .draftedField(row.drafted)
                            .testTag(Tags.draftPropValue(index)),
                )
                if (row.drafted) DraftedMark(Tags.draftPropMark(index))
                TextButton(
                    onClick = { actions.removeProperty(index) },
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.draftPropRemove(index)),
                ) { Text("Remove") }
            }
        }
        TextButton(
            onClick = actions.addProperty,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_PROP_ADD),
        ) { Text("Add a property") }
        TagBadges(state.tags)
        // Outlined, not filled, and one tap each: a suggestion is not a tag until somebody says so. A tag is
        // unique across the whole inventory and shares its namespace with item numbers, so a guessed one is
        // a 409 that would refuse the whole create.
        state.suggestedTags.forEachIndexed { index, tag ->
            OutlinedButton(
                onClick = { actions.acceptTag(tag) },
                shape = MaterialTheme.shapes.medium,
                border = monoOutlineEdge(),
                modifier =
                    Modifier
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .semantics { contentDescription = "Add the tag $tag" }
                        .testTag(Tags.draftSuggestedTag(index)),
            ) { Text(tag) }
        }
    }
}

/**
 * Which nodes [DraftAiBlock] tags. One bundle rather than four parameters: the two surfaces that compose the
 * block have four nodes each, every one of them already named in [Tags], and a caller that passed three of
 * the four would leave one node wearing the other screen's name.
 */
data class AiActionTags(
    val action: String = Tags.DRAFT_ACTION,
    val notes: String = Tags.DRAFT_ACTION_NOTES,
    val counter: String = Tags.DRAFT_COUNTER,
    val generic: String = Tags.DRAFT_GENERIC,
    val disclosure: String = Tags.DRAFT_DISCLOSURE,
)

/**
 * One AI action, and everything it has to say underneath it.
 *
 * `ui/web/src/ai/AiAction.tsx`, composable for composable. What it replaces: an outline button that came LAST,
 * under a dimmed counter and a dimmed "generic model" string -- three things of equal weight, none of them the
 * action, and the two notes read before the control they qualify. Here the button is the one filled control in
 * the scrolling form, and the two notes are one quiet line beneath it.
 *
 * While the call is in flight the LABEL is the progress, with the polite live region on the button rather than
 * on a separate sentence above it: the label change is the announcement, and the button keeps its own role,
 * which is the one thing somebody moving through this form by control needs it to keep.
 *
 * [PRIMARY_TARGET_DP] rather than [SECONDARY_TARGET_DP]: this is now the primary action of the screen it is on,
 * and the target size says so.
 *
 * The find surface reuses it whole (#342), which is why [label], [runningLabel] and [tags] exist: **AI
 * photo** is the same shape of control -- one filled primary that spends, one quiet line of notes under it --
 * and a second copy of it would be a second place for the counter rule to be got wrong. The defaults are the
 * draft screen's, so every existing call site and `DraftActionTest` are unchanged.
 *
 * Public, not `internal`, for the reason [DraftForm] is: `androidApp`'s instrumented source set is a different
 * module, and `DraftActionTest` composes this from fixed state -- which is also the only way to reach the
 * `counter.exhausted` arm, since [DraftUiState.canDraftNow] keeps the whole block off the screen at zero. That
 * guard is the second net, not the first, and it is here because the web's `AiAction` carries the same one.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun DraftAiBlock(
    counter: AiCounter,
    generic: Boolean,
    drafting: Boolean,
    onDraftNow: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = AiCopy.ACTION,
    runningLabel: String = AiCopy.PROGRESS,
    tags: AiActionTags = AiActionTags(),
    disclosure: Boolean = true,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            onClick = onDraftNow,
            // A refusal this screen can make itself: at zero the request could only be a 403.
            enabled = !counter.exhausted && !drafting,
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = PRIMARY_TARGET_DP.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(tags.action),
        ) { Text(if (drafting) runningLabel else label) }
        if (counter.text != null || generic) {
            // A `FlowRow`, not a `Row`: a plan's counter sentence can be long, and an unweighted sibling in a
            // `Row` is measured against the whole remaining width first -- the wrap that took a property row
            // from its words in 0.13.0 (`ROW_ACTION_MAX_DP`). Here the second span moves to its own line
            // instead. The two spans keep their own tags rather than being one joined string, so every flow
            // and test that already reads `draft.counter` or `draft.generic` is unchanged.
            FlowRow(Modifier.testTag(tags.notes)) {
                counter.text?.let {
                    Text(
                        it,
                        Modifier.testTag(tags.counter),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (counter.text != null && generic) {
                    Text(
                        NOTE_SEPARATOR,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (generic) {
                    Text(
                        AiCopy.GENERIC_MODEL,
                        Modifier.testTag(tags.generic),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // Review #5: who does the AI, every time and not only in the one-off consent dialog. [disclosure] false is
        // the draft screen, which draws the line itself because it must outlive this block.
        if (disclosure) AiDisclosure(generic = generic, tag = tags.disclosure)
    }
}

/**
 * One section's name, and nothing else.
 *
 * A heading, never a card: this screen is already one surface, and a panel inside it at the same radius reads
 * as a second widget rather than as a section (`NewPage.tsx`'s `Section`, and the reason it asks its three
 * editors for their unframed form). `titleMedium` is the item screen's own section size, reused rather than
 * re-invented, because an item added here lands on that screen a second later.
 *
 * The 12 dp on top and the column's own 12 dp make the 24 dp this app puts between two blocks; the first
 * heading takes none, because the screen header is already above it.
 */
@Composable
private fun SectionHeading(
    title: String,
    first: Boolean = false,
) {
    Text(
        title,
        Modifier
            .padding(top = if (first) 0.dp else SECTION_GAP_DP.dp)
            // So a screen reader can jump section to section rather than field by field through the form.
            .semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

/**
 * A text field and, beside its label, the mark that says a machine wrote what is in it.
 *
 * [onClearDrafted] is null where a mark is not undoable, and on this screen it never is: name and description
 * both get the chip, which is the mark AND its undo in one control. The property rows deliberately keep the
 * plain [DraftedMark] -- a property row already carries its own **Remove**, and a second dismiss inside it
 * would be the two-controls-for-one-thought the chip exists to end.
 */
@Composable
@Suppress("LongParameterList") // Seven values, each of which the caller must state; none has a sane default.
private fun MarkedField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    drafted: Boolean,
    fieldTag: String,
    markTag: String,
    onClearDrafted: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).draftedField(drafted).testTag(fieldTag),
        )
        if (drafted) {
            // The chip keeps `markTag`, so flow 22's `draft.markName` assertion means what it always meant:
            // a non-empty name came back from the draft and it is marked.
            if (onClearDrafted == null) DraftedMark(markTag) else DraftedChip(label, onClearDrafted, markTag)
        }
    }
}

/**
 * **Goes in**: where the new item will be created, why, and the one control that changes it (#374). The
 * reason is a polite live region because it arrives while somebody is still typing.
 */
@Composable
fun PlaceRow(
    state: DraftUiState,
    onChange: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag(Tags.DRAFT_PLACE)) {
        Text(PlaceCopy.LABEL, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.placeName ?: PlaceCopy.TOP,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag(Tags.DRAFT_PLACE_NAME),
                )
                val path = PlaceCopy.path(state.placePath)
                if (path.isNotEmpty()) Text(path, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(
                shape = MaterialTheme.shapes.medium,
                onClick = onChange,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_PLACE_CHANGE),
            ) { Text(PlaceCopy.CHANGE) }
        }
        state.placeReason?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.DRAFT_PLACE_REASON).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

class PlacePickerActions(
    val setQuery: (String) -> Unit = {},
    val pick: (PlacePick) -> Unit = {},
    val confirm: () -> Unit = {},
    val cancel: () -> Unit = {},
)

/**
 * The in-screen picker. In the screen's own composition and not a `ModalBottomSheet`, because Maestro selects
 * by id in ONE Compose root (`HomeScreen.kt`'s `SortMenu` records the same decision). Select, then confirm --
 * `ItemPicker.tsx`'s rule, for the same reason: a list that scrolls must not act on one tap.
 */
@Composable
fun PlacePicker(
    picker: PlacePickerState,
    actions: PlacePickerActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().padding(horizontal = GUTTER_DP.dp).testTag(Tags.PLACE_PICKER),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            PlaceCopy.PICK_TITLE,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        OutlinedTextField(
            shape = MaterialTheme.shapes.medium,
            value = picker.query,
            onValueChange = actions.setQuery,
            singleLine = true,
            label = { Text(PlaceCopy.PICK_SEARCH) },
            modifier = Modifier.fillMaxWidth().testTag(Tags.PLACE_PICKER_SEARCH),
        )
        ProgressHairline(visible = picker.loading)
        LazyColumn(Modifier.weight(1f)) {
            item {
                PickRow(PlaceCopy.TOP, picker.picked != null && picker.picked.id == null, Tags.PLACE_PICKER_TOP) {
                    actions.pick(PlacePick(null, PlaceCopy.TOP))
                }
            }
            items(picker.rows, key = { it.id }) { row ->
                PickRow(row.name, picker.picked?.id == row.id, Tags.PLACE_PICKER_ROW) {
                    actions.pick(PlacePick(row.id, row.name))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                shape = MaterialTheme.shapes.medium,
                onClick = actions.cancel,
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PLACE_PICKER_CANCEL),
            ) { Text(PlaceCopy.PICK_CANCEL) }
            Button(
                shape = MaterialTheme.shapes.medium,
                onClick = actions.confirm,
                enabled = picker.picked != null,
                modifier = Modifier.weight(1f).heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PLACE_PICKER_CONFIRM),
            ) { Text(PlaceCopy.pickConfirm(picker.picked?.name)) }
        }
    }
}

@Composable
private fun PickRow(
    name: String,
    selected: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECONDARY_TARGET_DP.dp)
            .selectable(selected = selected, onClick = onPick, role = Role.RadioButton)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 8.dp))
    }
}

/** The web's ` · ` between the counter and the model note. Its own span, so neither tag carries the other's. */
private const val NOTE_SEPARATOR = " · "
private const val GUTTER_DP = 16
private const val PREVIEW_DP = 220
private const val SECTION_GAP_DP = 12

/** A secondary (outline) button's edge, docs/design/theme.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun monoOutlineEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(MONO_EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = MONO_EDGE_DISABLED_ALPHA))
}

private const val MONO_EDGE_DP = 1.5f
private const val MONO_EDGE_DISABLED_ALPHA = 0.12f

/** **Add a photo** on a form opened without one. */
const val ADD_PHOTO: String = "Add a photo"

/** The same control where this server drafts: it says what the photograph is for. */
const val ADD_PHOTO_AI: String = "Add a photo for an AI draft"
