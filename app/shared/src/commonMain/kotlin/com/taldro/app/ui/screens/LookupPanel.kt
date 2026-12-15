package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended

/**
 * Manual entry (redesign spec 3.2). An in-composition overlay of Home, not a route: it is a panel over a scrim,
 * held in the screen's own `rememberSaveable` state, and Back or **Close** takes it away.
 *
 * What it replaces is the whole point. Typing a code in was a LONG-PRESS on an unlabelled status line whose
 * `onClick` was an empty lambda — undiscoverable by construction. The strip above now carries a worded 34 dp
 * **Look up** button, and this is what it opens.
 *
 * The field reports `ScanContext.dirty` while it holds text and settles it on submit, on close and on disposal,
 * exactly as the sheet's Unknown field does (ResolveSheet `UnknownBody`): dirty from `onValueChange`, clean
 * before the input goes out, and clean from a `DisposableEffect` whichever way the panel leaves. A field that
 * forgets the last of those strands a scan queued behind it. [onDirtyChanged] is `ScanViewModel::setDirty`,
 * whose `false` also releases a queued scan.
 *
 * Submission is unchanged: `vm.submitManual` sends a `ScannedTag` with `ScanSource.MANUAL` through the same
 * pipeline as an NFC read, so a typed code and a waved tag are the same event from here on.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
@Suppress("LongParameterList", "LongMethod")
fun LookupPanel(
    onSubmit: (String) -> Unit,
    onCamera: () -> Unit,
    onClose: () -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    initial: String = "",
    /**
     * `GET /server`'s `ai.find` (#342). False composes NO **AI photo** option at all -- on a server with no
     * provider its only possible answer is a 503, and on one older than the route a 404. Defaulted so every
     * other caller of this panel is unchanged.
     */
    aiFind: Boolean = false,
    onFind: () -> Unit = {},
    /**
     * Look up's **All inventories** (design review r2, P1-5): non-null composes the web's "This inventory / All
     * inventories" switch, and a submit with All selected goes here instead of [onSubmit]. Null keeps the panel
     * as it was, for the callers that have no cross-inventory lookup to offer.
     */
    onSubmitEverywhere: ((String) -> Unit)? = null,
) {
    var typed by rememberSaveable(initial) { mutableStateOf(initial) }
    var everywhere by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // Whichever way this panel goes away — Close, Back, a submit, the camera — the context settles, and a scan
    // that queued behind the field is released rather than stranded. Keyed on nothing, so typing never runs it.
    DisposableEffect(Unit) { onDispose { onDirtyChanged(false) } }
    // Back closes the panel and nothing else. Without this, Back on the never-popped base of the stack is the
    // system's — it would leave the app with the keyboard still up — which is not what "Back takes it away" means.
    // `BackHandler` is Compose Multiplatform's, which 1.9 marks experimental, as `CameraPanel` already opts in.
    BackHandler(true) {
        onDirtyChanged(false)
        onClose()
    }

    val submit = {
        val value = typed.trim()
        if (value.isNotEmpty()) {
            onDirtyChanged(false)
            if (everywhere && onSubmitEverywhere != null) onSubmitEverywhere(value) else onSubmit(value)
            onClose()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Tap outside closes, exactly as the sheet's scrim dismisses (TaldroApp `ResolveSheetHost`): a real control,
        // so it carries its own tag. And it has to be one — a scrim that only paints lets a tap outside the panel
        // fall through to the Home row underneath it.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(Tags.SCAN_LOOKUP_SCRIM)
                    // Not a control a screen reader should land on: a full-screen nameless target. The panel's
                    // own Close (and Back) are the accessible way out.
                    .semantics { hideFromAccessibility() }
                    .background(MaterialTheme.extended.scrim)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onDirtyChanged(false)
                        onClose()
                    },
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // A sheet: `--popover`, a `--border` edge and the light-mode shadow (theme.md section 7).
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.large,
                border = homeScanFloatingEdge(),
                shadowElevation = homeScanFloatingShadow(),
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = NfcCopy.lookupLead(NfcCopy.topEdge),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onSubmitEverywhere != null) {
                        AccountSegments(
                            options = listOf(false, true),
                            selected = everywhere,
                            label = { all -> if (all) LOOKUP_SCOPE_ALL else LOOKUP_SCOPE_HERE },
                            tag = { all -> if (all) Tags.SCAN_LOOKUP_SCOPE_ALL else Tags.SCAN_LOOKUP_SCOPE_HERE },
                            onSelect = { everywhere = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = typed,
                        onValueChange = {
                            typed = it
                            onDirtyChanged(it.isNotBlank())
                        },
                        singleLine = true,
                        label = { Text("Tag or code") },
                        textStyle = MaterialTheme.typography.body,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .focusRequester(focus)
                                .testTag(Tags.SCAN_MANUAL_ENTRY),
                    )
                    Button(
                        onClick = submit,
                        enabled = typed.isNotBlank(),
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = PRIMARY_TARGET_DP.dp)
                                .testTag(Tags.SCAN_MANUAL_SUBMIT),
                    ) {
                        Text("Look up")
                    }
                    OutlinedButton(
                        border = homeScanOutline(),
                        onClick = {
                            onDirtyChanged(false)
                            onCamera()
                        },
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .testTag(Tags.SCAN_CAMERA),
                    ) {
                        Text("Scan a QR code")
                    }
                    // The third way in, under the two that are exact (#342): a photograph of the thing
                    // itself, matched against this inventory by the provider. It SPENDS, so it says AI
                    // (owner rule, 2026-09-22), and the line under it is what it does -- the hint belongs
                    // here, before anything is taken, and not inside the surface it opens.
                    if (aiFind) {
                        OutlinedButton(
                            border = homeScanOutline(),
                            onClick = {
                                onDirtyChanged(false)
                                onFind()
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                                    .testTag(Tags.FIND_OPTION),
                        ) {
                            Text(AiCopy.FIND_OPTION)
                        }
                        Text(
                            text = AiCopy.FIND_HINT,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag(Tags.FIND_HINT),
                        )
                    }
                    TextButton(
                        onClick = {
                            onDirtyChanged(false)
                            onClose()
                        },
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .testTag(Tags.SCAN_LOOKUP_CLOSE),
                    ) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

/** The web's words for the switch (`LookupView.tsx`, `LOOKUP_SCOPE_HERE` / `LOOKUP_SCOPE_ALL`). */
internal const val LOOKUP_SCOPE_HERE = "This inventory"
internal const val LOOKUP_SCOPE_ALL = "All inventories"

/** The sheet's own scrim weight, so the two overlays that dim Home dim it the same. */
