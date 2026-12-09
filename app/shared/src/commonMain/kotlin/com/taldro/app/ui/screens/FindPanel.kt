package com.taldro.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.FindState
import com.taldro.app.api.generated.models.FindCandidate
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.platform.ImageSource
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.LocateRow
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.locateLineOfPath
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.FindUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Everything the find surface can do, as plain lambdas, so an instrumented test composes it without a view
 * model, a graph or an engine -- the shape [DraftFormActions] and `SignInActions` already use here.
 */
@Suppress("LongParameterList") // One lambda per control; a class of lambdas is the same list with a name.
class FindActions(
    val captured: (ByteArray?) -> Unit = {},
    val captureFailed: (Throwable) -> Unit = {},
    val findNow: () -> Unit = {},
    val createFromPhoto: () -> Unit = {},
    val tryAnother: () -> Unit = {},
    /** A candidate row: the thing this could be, on its own screen. */
    val openItem: (String) -> Unit = {},
    val close: () -> Unit = {},
)

/**
 * **AI photo**: a photograph of the thing in your hand, matched against this inventory (#342).
 *
 * An in-composition overlay of the look-up panel, not a route (plan, decided question 2) -- the same shape
 * [LookupPanel] itself is of Home, with the same scrim, the same `BackHandler` and the same `ScanContext`
 * discipline. A find has no addressable state: the answer belongs to a photograph that exists only in memory,
 * and a destination that could not restore it would be a destination that lies.
 *
 * It reports the context DIRTY for as long as it is up and settles it on the way out, exactly as the look-up
 * field does. A camera over a look-up must not let a queued NFC scan land underneath it and open a resolve
 * sheet behind the photograph somebody is about to take.
 *
 * `ui/web/src/ai/FindByPhoto.tsx` is the reference, state for state: the named sure answer with the rest
 * behind **Not it?**, the unsure list in the API's own order, the empty panel that names what it looked for --
 * and **Create it from this photo** in all three, for a writer only, spending nothing.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
@Suppress("LongMethod") // One surface, top to bottom; splitting it would hide the order it is read in.
fun FindPanel(
    state: FindUiState,
    actions: FindActions,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    // Dirty while this is up, clean whichever way it leaves -- Close, Back, the scrim, or a parent that stops
    // composing it. A surface that forgot the last of those strands a scan that queued behind it.
    DisposableEffect(Unit) {
        onDirtyChanged(true)
        onDispose { onDirtyChanged(false) }
    }
    // The permission is asked for on entry and answered by `CameraPreview`'s launcher, exactly as the draft
    // screen does it: the request goes into the scanner's BUFFERED channel and waits for that collector.
    //
    // It is NOT optional, and a real run against staging is what proved it: without this the surface opened
    // on a blank viewfinder, **Take photo** produced no bytes, and the find could never be made at all --
    // on any device where the camera permission had not already been granted somewhere else in the app.
    LaunchedEffect(codeScanner, cameraState, state.photo) {
        if (state.photo == null && cameraState == CodeScannerState.PermissionRequired) {
            codeScanner?.requestPermission()
        }
    }
    BackHandler(true) { actions.close() }

    Box(modifier = modifier.fillMaxSize().testTag(Tags.FIND_ROOT)) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(Tags.FIND_SCRIM)
                    // Not a control a screen reader should land on: a full-screen nameless target. The panel's
                    // own Close (and Back) are the accessible way out.
                    .semantics { hideFromAccessibility() }
                    .background(MaterialTheme.extended.scrim)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        actions.close()
                    },
        )
        // A sheet: `--popover`, a `--border` edge and the light-mode shadow (theme.md section 7).
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = homeScanFloatingEdge(),
            shadowElevation = homeScanFloatingShadow(),
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(top = TOP_GAP_DP.dp)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = FIND_GUTTER_DP.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        AiCopy.FIND_OPTION,
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(
                        onClick = actions.close,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.FIND_CLOSE),
                    ) { Text("Close") }
                }
                if (state.photo == null) {
                    FindCapture(codeScanner, imageSource, actions, scope, Modifier.weight(1f))
                } else {
                    FindAnswerBody(state, actions, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * The capture, exactly as the draft screen takes it (plan, decided question 5): `CameraPreview` for the
 * viewfinder and the platform [ImageSource] for the shot, so one compression path produces the bytes the
 * provider reads and the bytes an item created from the answer would carry.
 */
@Composable
private fun FindCapture(
    codeScanner: CodeScanner?,
    imageSource: ImageSource,
    actions: FindActions,
    scope: CoroutineScope,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        // Composed for every camera state, as on the draft and photo screens: `CameraPreview` owns the sole
        // permission launcher, and gating it on Ready strands `requestPermission()` forever.
        if (codeScanner != null) {
            CameraPreview(codeScanner, Modifier.fillMaxSize())
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { scope.launch { actions.take { imageSource.pick() } } },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.FIND_PICK),
            ) { Text("Gallery") }
            Button(
                onClick = { scope.launch { actions.take { imageSource.capture() } } },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.FIND_SHUTTER),
            ) { Text("Take photo") }
        }
    }
}

/**
 * The photograph, the control that spends, and whichever of the three answers came back.
 *
 * **Create it from this photo** and **Try another photo** are composed for EVERY state and not only the empty
 * one (plan, decided question 4): with this model an item the inventory does not hold still scores near the
 * nearest thing it does, so "could be one of these" is often the honest way of saying "none of these", and the
 * person looking at three rows that are not it needs the way forward on that screen.
 */
@Composable
@Suppress("LongMethod") // One answer, top to bottom.
private fun FindAnswerBody(
    state: FindUiState,
    actions: FindActions,
    modifier: Modifier = Modifier,
) {
    var showOthers by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.photo?.let { bytes ->
            val bitmap = remember(bytes) { runCatching { bytes.decodeToImageBitmap() }.getOrNull() }
            // The NODE exists for as long as the photograph does, decodable or not: "the photo stays on
            // screen whatever the provider answered" is a rule about the bytes, and a surface that showed
            // nothing when a decoder happened to refuse them would say the opposite.
            Box(Modifier.fillMaxWidth().height(FIND_PREVIEW_DP.dp).testTag(Tags.FIND_PREVIEW)) {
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
        // The one control that spends, in the shape the draft screen already gives it: one filled primary,
        // the counter and the model note as one quiet line under it. Disabled at zero, because there the
        // request could only be a 403.
        DraftAiBlock(
            counter = state.counter,
            generic = state.generic,
            drafting = state.working,
            onDraftNow = actions.findNow,
            label = AiCopy.FIND_OPTION,
            runningLabel = AiCopy.FIND_WORKING,
            tags =
                AiActionTags(
                    action = Tags.FIND_ACTION,
                    notes = Tags.FIND_ACTION_NOTES,
                    counter = Tags.FIND_COUNTER,
                    generic = Tags.FIND_GENERIC,
                    disclosure = Tags.FIND_DISCLOSURE,
                ),
        )
        // A plan's refusal is an explanation and not a fault, so it is the plan's OWN banner where the action
        // is (#186): the plan's sentence, the wire code, **See your plan**, the request id, and no Retry --
        // the same request would be refused again. Everything else, the `501` window included, is one line.
        state.refusal?.let {
            ErrorBanner(error = it, tag = Tags.FIND_REFUSAL, codeTag = Tags.FIND_REFUSAL_CODE)
        }
        state.notice?.let { line ->
            Text(
                line,
                Modifier.testTag(Tags.FIND_NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                state.noticeCode.orEmpty(),
                Modifier.testTag(Tags.FIND_NOTICE_CODE),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        state.state?.let { answer ->
            Text(
                AiCopy.FIND_TITLE,
                Modifier.testTag(Tags.FIND_TITLE).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Answer(
                answer = answer,
                showOthers = showOthers,
                onToggleOthers = { showOthers = !showOthers },
                onOpen = actions.openItem,
            )
        }
        // The way forward belongs to an ANSWER, and is composed only where there is one -- the web's rule,
        // composable for composable (`FindByPhoto.tsx`): a create offered before anything came back would be
        // a control with no draft to carry, and a disabled one beside it says "you may, just not yet", which
        // is not what is true. A FAILURE gets the way BACK on its own: the line above says what happened and
        // this is what clears it, so the next photograph reads as a fresh try.
        if (state.answer != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = FIND_GUTTER_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.canWrite) {
                    Button(
                        onClick = actions.createFromPhoto,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = PRIMARY_TARGET_DP.dp)
                                .testTag(Tags.FIND_CREATE),
                    ) { Text(AiCopy.FIND_CREATE) }
                }
                TryAnother(actions, Modifier.weight(1f))
            }
        } else if (state.notice != null || state.refusal != null) {
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = FIND_GUTTER_DP.dp)) {
                TryAnother(actions, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TryAnother(
    actions: FindActions,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        border = homeScanOutline(),
        onClick = actions.tryAnother,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.FIND_AGAIN),
    ) { Text(AiCopy.FIND_AGAIN) }
}

/**
 * Whichever of the three answers came back, under "Found with AI".
 *
 * Its own composable rather than a `when` inside the body above, because the body already owns the
 * photograph, the action, the refusal and the way forward -- five things in one function was one past what
 * anybody can hold, and detekt counted it before a reviewer had to.
 *
 * [showOthers] is hoisted: what **Not it?** reveals belongs to the surface, which is where a new photograph
 * closes it again.
 */
@Composable
private fun Answer(
    answer: FindState,
    showOthers: Boolean,
    onToggleOthers: () -> Unit,
    onOpen: (String) -> Unit,
) {
    when (answer) {
        is FindState.Sure -> {
            Heading(answer.heading)
            CandidateList(listOf(answer.best), from = 0, onOpen = onOpen)
            if (answer.others.isNotEmpty()) {
                TextButton(
                    onClick = onToggleOthers,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.FIND_NOT_IT),
                ) { Text(AiCopy.FIND_NOT_IT) }
                // Composed only when it is OPEN, rather than merely hidden: a panel that is present
                // but zero-high is still read out, still reachable and still found by every test that
                // looks for a name -- which is the opposite of "one answer, and the rest out of the
                // way".
                if (showOthers) CandidateList(answer.others, from = 1, onOpen = onOpen)
            }
        }

        is FindState.Maybe -> {
            Heading(answer.heading)
            answer.note?.let {
                Text(
                    it,
                    Modifier.testTag(Tags.FIND_WORDS_NOTE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CandidateList(answer.candidates, from = 0, onOpen = onOpen)
        }

        is FindState.None ->
            EmptyState(
                title = answer.heading,
                body = answer.body,
                modifier = Modifier.testTag(Tags.FIND_NONE),
            )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        Modifier.testTag(Tags.FIND_HEADING).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

/**
 * The candidates, as the row this app already draws for a list whose things could be anywhere: [LocateRow],
 * with the SERVER's own `path` (plan, decided question 3). One row for a match and a candidate, not two that
 * look alike -- and the `score` is deliberately nowhere: it ranks inside one answer and means nothing between
 * two, so a percentage beside a name would be a number nobody can act on and a promise the next answer breaks.
 *
 * [from] is the row's position in the API's ranking, which is what [Tags.findRow] names: the rest of a `sure`
 * answer starts at 1, so the tags stay the ranking's own numbering however the disclosure is drawn.
 */
@Composable
private fun CandidateList(
    candidates: List<FindCandidate>,
    from: Int,
    onOpen: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(Tags.FIND_LIST)
            .semantics { contentDescription = AiCopy.FIND_LIST_LABEL },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        candidates.forEachIndexed { index, candidate ->
            LocateRow(
                item = candidate.toItemDto(),
                locate = locateLineOfPath(candidate.path),
                rowTag = Tags.findRow(from + index),
                // Never composed -- `onEnter` is null, because a find answers "what is this" and not "what is
                // inside it" -- but [LocateRow] demands a name for it, and two nodes may not share one.
                enterTag = Tags.findRowOpen(from + index),
                onOpen = { onOpen(candidate.id) },
                onEnter = null,
            )
        }
    }
}

/**
 * The generator flattened the contract's `#[serde(flatten)] item: ItemDto` into `FindCandidate`'s own
 * properties, exactly as it did for `SearchHit` (`MeaningHit.toItemDto`), so the item a row draws has to be
 * rebuilt here rather than read off a nested field.
 */
private fun FindCandidate.toItemDto(): ItemDto =
    ItemDto(
        childCount = childCount,
        createdAt = createdAt,
        description = description,
        id = id,
        inventoryId = inventoryId,
        name = name,
        properties = properties,
        quantity = quantity,
        tags = tags,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        image = image,
        number = number,
        parentId = parentId,
    )

/**
 * `null` means the person cancelled the picker; a throw means the camera or the picker refused. The two are
 * not the same answer (spec 11.5), which is why this wrapper exists rather than one `runCatching`.
 */
@Suppress("TooGenericExceptionCaught")
private suspend fun FindActions.take(source: suspend () -> ByteArray?) {
    try {
        captured(source())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        captureFailed(failure)
    }
}

/** The look-up panel's own scrim weight, so every overlay that dims Home dims it the same. */
private const val FIND_GUTTER_DP = 16
private const val FIND_PREVIEW_DP = 220

/** The surface stops short of the top edge, so the scrim says there is a screen underneath it. */
private const val TOP_GAP_DP = 24
