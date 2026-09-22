package com.taldro.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.platform.ImageSource
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.DraftedMark
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.TagBadges
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.draftedField
import com.taldro.app.vm.DraftEvent
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.DraftViewModel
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
fun DraftScreen(
    vm: DraftViewModel,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    onClose: () -> Unit,
    onCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()

    LaunchedEffect(vm) {
        vm.events.collect { event -> if (event is DraftEvent.Created) onCreated(event.itemId) }
    }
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
        ScreenHeader(title = "New item", backTag = Tags.DRAFT_BACK, onBack = onClose)
        when (state.stage) {
            DraftStage.Capturing ->
                CaptureStage(codeScanner, imageSource, vm, scope, Modifier.weight(1f))

            DraftStage.Editing ->
                DraftForm(
                    state = state,
                    actions =
                        DraftFormActions(
                            setName = vm::setName,
                            setDescription = vm::setDescription,
                            setPropertyKey = vm::setPropertyKey,
                            setPropertyValue = vm::setPropertyValue,
                            removeProperty = vm::removeProperty,
                            addProperty = vm::addProperty,
                            acceptTag = vm::acceptTag,
                            retake = vm::retake,
                            draftNow = vm::draftNow,
                        ),
                    modifier = Modifier.weight(1f),
                )
        }
        state.error?.let {
            ErrorBanner(error = it, tag = Tags.DRAFT_ERROR, codeTag = Tags.DRAFT_ERROR_CODE)
        }
        if (state.stage == DraftStage.Editing) {
            // Only **Add** is here. The manual draft lives in the form, beside the notice that makes a
            // person reach for it, and `ThumbBar` caps at 45 % of the screen: two stacked full-width
            // controls in it is what pushes a primary off the bottom edge.
            ThumbBar {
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
    }
}

/**
 * Everything the form can do, as plain lambdas, so an instrumented test composes it without a view model,
 * a graph or an engine -- the shape `SignInActions` and `TokensActions` already use here.
 */
@Suppress("LongParameterList") // One lambda per control; a class of lambdas is the same list with a name.
class DraftFormActions(
    val setName: (String) -> Unit = {},
    val setDescription: (String) -> Unit = {},
    val setPropertyKey: (Int, String) -> Unit = { _, _ -> },
    val setPropertyValue: (Int, String) -> Unit = { _, _ -> },
    val removeProperty: (Int) -> Unit = {},
    val addProperty: () -> Unit = {},
    val acceptTag: (String) -> Unit = {},
    val retake: () -> Unit = {},
    val draftNow: () -> Unit = {},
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
        TextButton(
            onClick = actions.retake,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_RETAKE),
        ) { Text("Retake") }
        ProgressHairline(visible = state.drafting)
        if (state.drafting) {
            Text(
                AiCopy.PROGRESS,
                Modifier.testTag(Tags.DRAFT_PROGRESS).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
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
        state.counter.text?.let {
            Text(
                it,
                Modifier.testTag(Tags.DRAFT_COUNTER),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.generic) {
            Text(
                AiCopy.GENERIC_MODEL,
                Modifier.testTag(Tags.DRAFT_GENERIC),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Here rather than in the bar, because it is the answer to the line just above it: the switch was
        // off, or an automatic attempt failed and the person may want another. After a success there is
        // nothing left to draft and it is composed nowhere.
        if (state.canDraftNow && (!state.autoDraft || state.notice != null)) {
            Button(
                onClick = actions.draftNow,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.DRAFT_ACTION),
            ) { Text(AiCopy.ACTION) }
        }
        MarkedField(
            value = state.name,
            onValueChange = actions.setName,
            label = "Name",
            drafted = state.nameDrafted,
            fieldTag = Tags.DRAFT_NAME,
            markTag = Tags.DRAFT_MARK_NAME,
        )
        MarkedField(
            value = state.description,
            onValueChange = actions.setDescription,
            label = "Description",
            drafted = state.descriptionDrafted,
            fieldTag = Tags.DRAFT_DESCRIPTION,
            markTag = Tags.DRAFT_MARK_DESCRIPTION,
        )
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
                modifier =
                    Modifier
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .semantics { contentDescription = "Add the tag $tag" }
                        .testTag(Tags.draftSuggestedTag(index)),
            ) { Text(tag) }
        }
    }
}

/** A text field and, beside its label, the word that says a machine wrote what is in it. */
@Composable
@Suppress("LongParameterList") // Six values, each of which the caller must state; none has a sane default.
private fun MarkedField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    drafted: Boolean,
    fieldTag: String,
    markTag: String,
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
        if (drafted) DraftedMark(markTag)
    }
}

private const val GUTTER_DP = 16
private const val PREVIEW_DP = 220
