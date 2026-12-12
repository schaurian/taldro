package com.taldro.app.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.images.ImageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.offersCreate
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ItemNumberLine
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.PhotoPlaceholder
import com.taldro.app.ui.components.QuantityStepper
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.TagBadges
import com.taldro.app.ui.components.isContainer
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.text.formatDate
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.numberMono
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.SheetModel
import com.taldro.app.vm.SheetPath
import com.taldro.app.vm.SheetStrip
import com.taldro.app.vm.StripTile

/**
 * The sheet body. Pure rendering of [SheetModel]: every action is one [ScanInput] — the crumbs and the strip
 * tiles included — so the sheet decides nothing and the machine is what closes it.
 *
 * The order is redesign 4.1's and it is fixed: the handle (the host's, above this), THE STATE IN ENGLISH, THE
 * PLACE as the headline, the thing itself second, the place strip, and the actions in a bottom band that lands
 * under the thumb at 45 %. The place is first because the owner's sentence is "if someone scans it, he wanna
 * know where it belongs"; the thing is second because you already know what you are holding.
 */
@Composable
fun ResolveSheet(
    model: SheetModel,
    images: ImageLoader?,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val writes = model.writesEnabled && !model.viewer
    val resolution = (model.state as? ScanState.Resolved)?.resolution
    // The typed name for the two variants that can create on this tag — `Unknown`, and, since redesign 10.5,
    // `TrashedHere`. Hoisted out of the bodies because the field is content and **Create** is in the action
    // band, and they are one control. Re-keyed on the tag, so the next scan opens an empty field.
    val createKey = resolution?.takeIf { it.offersCreate }?.tag
    var typed by remember(createKey) { mutableStateOf("") }

    /**
     * What the number box starts holding. Empty for a fresh tag; for a TRASHED hit it is the trashed item's
     * OWN number, because the thing in the person's hand is wearing that label and the new item is meant to
     * inherit it — the owner's "if I create a new the old should not be found anymore" applies to the number
     * exactly as it does to the tags. `CreateController` then keeps that string out of `tags`, so the two
     * never collide.
     */
    val seededNumber = (resolution as? Resolution.TrashedHere)?.item?.number.orEmpty()
    // The OPTIONAL number the new item starts with (API section 9). Hoisted and re-keyed with the name for the
    // same reason. Empty is not "no number": it is an ABSENT field, which lets an `auto` inventory hand out
    // the next one — the owner's "every item added gets a number".
    var typedNumber by remember(createKey) { mutableStateOf(seededNumber) }
    // The sheet stays on its variant for the whole POST — `Create` leaves the state alone (5.9) — so without
    // this latch the button is still live, still full, and a second tap opens a second row whose POST the first
    // one has already beaten to the tag: a refused `tag_taken` row for a create that in fact succeeded. It is
    // released again if that write comes back failed, so the name can be sent a second time on purpose.
    var sent by remember(createKey) { mutableStateOf(false) }
    LaunchedEffect(model.error) {
        if (model.error != null) {
            sent = false
            // The name is unsaved input again: the write that was carrying it came back refused or failed, so a
            // scan arriving now must wait behind the sheet exactly as it would have before the tap.
            onDirtyChanged(sheetFieldDirty(typed, typedNumber, seededNumber, sent = false))
        }
    }
    // Hoisted with the text: on a trashed sheet the field sits below the fold at 45 %, and **Create a new item on
    // this tag** with nothing typed brings it up rather than sitting there disabled with no field in sight.
    val nameFocus = remember(createKey) { FocusRequester() }
    // The field's text dies with the sheet, so the sheet reports clean on the way out — the same contract
    // `UnknownBody` had, moved up to where the text now lives.
    DisposableEffect(createKey) { onDispose { if (createKey != null) onDirtyChanged(false) } }
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.RESOLVE_SHEET)
                // The window is edge-to-edge and the band is bottom-anchored, so without this the last row of
                // actions sits under the gesture bar. The handle above already gives the top its air.
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTopRow(model.state, onInput)
        // A scan is waiting behind this sheet (5.9); the chip is task 7's, tagged `scan.queuedChip`. It is the
        // only node carrying that tag: `ScanIdleContent` draws none while the resume is a sheet (step 1), and
        // the Stow panel that also composes it is never on screen with the sheet.
        if (model.queued) QueuedChip()
        if (model.viewer) {
            Text(
                text = "Viewer in this inventory",
                style = MaterialTheme.typography.body,
                modifier = Modifier.testTag(Tags.RESOLVE_VIEWER_NOTE),
            )
        }
        // The Failed body renders its own resolve.error beside Retry; a second banner would repeat both tags.
        model.error?.takeUnless { showsOwnError(model.state) }?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.RESOLVE_ERROR,
                codeTag = Tags.RESOLVE_ERROR_CODE,
            )
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetContent(
                model = model,
                images = images,
                writes = writes,
                typed = typed,
                typedNumber = typedNumber,
                sent = sent,
                nameFocus = nameFocus,
                onInput = onInput,
                // Both fields report `ScanContext.dirty` from HERE, where both values are in scope, and
                // synchronously on the keystroke: `ScanViewModel.setDirty` writes the context itself for
                // exactly this reason — a scan broadcast in the same breath as the typing must find the flag
                // already set, or it replaces the sheet instead of waiting behind it (5.9).
                onTyped = {
                    typed = it
                    // Editing after a refused or failed create is the other way back to a live button.
                    sent = false
                    onDirtyChanged(sheetFieldDirty(it, typedNumber, seededNumber, sent = false))
                },
                onTypedNumber = {
                    typedNumber = it
                    sent = false
                    onDirtyChanged(sheetFieldDirty(typed, it, seededNumber, sent = false))
                },
            )
        }
        // 4.1, item 6: the actions sit in the sheet's bottom band, not at the end of a scroll, so at 45 % they
        // are the part under the thumb.
        // `onSent` runs AFTER the button has posted `Create` (see `ResolvedActions`), and that order is the
        // whole fix for 5.9: the reducer's `queuedCreate` writes and releases the waiting scan together, and the
        // released scan is reduced against `ScanContext.dirty` as it stands THEN. Clearing the flag here is
        // synchronous — `ScanViewModel.setDirty` writes the context itself — while `Create` and the
        // `FieldSettled` this sends travel the same channel in the order they were posted, so `FieldSettled`
        // lands after the create, against a state that is no longer `Queued`, and does nothing.
        SheetActions(model, writes, typed, typedNumber, sent, nameFocus, onInput) {
            sent = true
            onDirtyChanged(false)
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun SheetContent(
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    typed: String,
    typedNumber: String,
    sent: Boolean,
    nameFocus: FocusRequester,
    onInput: (ScanInput) -> Unit,
    onTyped: (String) -> Unit,
    onTypedNumber: (String) -> Unit,
) {
    when (val state = model.state) {
        is ScanState.Resolving ->
            ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
        is ScanState.Provisional -> {
            PlaceBlock(model, onInput)
            // The guess carries the number too, since the index keys on it (API section 9). Without it the
            // provisional sheet — which wears the SAME "In this inventory" label as the confirmed one, and is
            // what a fast local hit shows first — dropped the number for the 150 ms before the server answered,
            // so the one line a person holding a printed label is looking for flickered in rather than being
            // there from the first frame.
            ThingRow(
                state.guess.name,
                state.guess.thumbUrl?.let { ImageRef(it) },
                images,
                number = state.guess.number,
            )
            ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
            PlaceStrip(model.strip, images, enabled = !model.queued, onInput = onInput)
        }
        is ScanState.Resolved ->
            ResolvedContent(
                state = state,
                model = model,
                images = images,
                writes = writes,
                typed = typed,
                typedNumber = typedNumber,
                sent = sent,
                nameFocus = nameFocus,
                onInput = onInput,
                onTyped = onTyped,
                onTypedNumber = onTypedNumber,
            )
        is ScanState.Failed -> FailedContent(state)
        else -> Unit
    }
}

@Composable
@Suppress("LongParameterList")
private fun ResolvedContent(
    state: ScanState.Resolved,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    typed: String,
    typedNumber: String,
    sent: Boolean,
    nameFocus: FocusRequester,
    onInput: (ScanInput) -> Unit,
    onTyped: (String) -> Unit,
    onTypedNumber: (String) -> Unit,
) {
    when (val r = state.resolution) {
        is Resolution.Here -> {
            PlaceBlock(model, onInput)
            // A box has no quantity (design review r2): "- 1 +" beside a box asked how many boxes there are,
            // which nobody counts. A single thing keeps its stepper.
            val box = r.item.isContainer()
            ThingRow(
                r.item.name,
                r.item.thumbRef(),
                images,
                number = r.item.number,
                container = box,
                trailing =
                    if (box) {
                        null
                    } else {
                        {
                            QuantityStepper(
                                value = state.pendingQuantity ?: r.item.quantity,
                                onDelta = { onInput(ScanInput.Quantity(it)) },
                                minusTag = Tags.RESOLVE_QTY_MINUS,
                                plusTag = Tags.RESOLVE_QTY_PLUS,
                                valueTag = Tags.RESOLVE_QTY_VALUE,
                                enabled = writes && !model.queued,
                            )
                        }
                    },
            )
            TagBadges(r.item.tags)
            PlaceStrip(model.strip, images, enabled = !model.queued, onInput = onInput)
            ElsewhereExpander(r.elsewhere, images)
        }
        is Resolution.TrashedHere -> {
            PlaceBlock(model, onInput)
            ThingRow(r.item.name, r.item.thumbRef(), images, number = r.item.number, container = r.item.isContainer())
            TagBadges(r.item.tags)
            TrashedLine(r.item)
            // No strip: a trashed box's contents went into the trash with it, and the index holds neither.
            if (writes) {
                CreateNameField(typed, sent, nameFocus, autofocus = false, onTyped)
                CreateNumberField(typedNumber, model.numbering, model.nextNumber, onTypedNumber)
                // A new item takes EVERY tag the trashed one holds, not only the one scanned, so the old one is
                // found by none of them (redesign 10.5). The sheet has no editor to drop one, so it says so.
                if (r.item.tags.size > 1) {
                    Text(
                        text = "The new item takes all ${r.item.tags.size} of its tags.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // 4.4: `Elsewhere` and `Several` render the same photo, name and location every other variant does.
        // Until step 5 they called no header at all, so the two variants where "where is it" matters most
        // showed a bare name, no thumbnail and no location.
        is Resolution.Elsewhere -> ForeignMatches(listOf(r.match), images, enabled = true, onPick = null)
        is Resolution.Several ->
            // N6, as everywhere else on this sheet: `queued()` has no `Pick` arm (`ScanMachine`), so while a
            // scan waits behind the sheet these rows are DISABLED rather than live and inert.
            ForeignMatches(
                r.matches,
                images,
                enabled = !model.queued,
                onPick = { n -> onInput(ScanInput.Pick(n)) },
            )
        is Resolution.Unknown ->
            if (r.retired) {
                RetiredBody(r.tag)
            } else {
                Text(
                    text = "New tag",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag(Tags.RESOLVE_NAME),
                )
                Text(text = r.tag, style = MaterialTheme.typography.tagMono)
                if (writes) {
                    CreateNameField(typed, sent, nameFocus, autofocus = true, onTyped)
                    CreateNumberField(typedNumber, model.numbering, model.nextNumber, onTypedNumber)
                }
            }
        is Resolution.Failed -> FailedContent(ScanState.Failed(state.tag, r.error, r.guess))
    }
}

@Composable
private fun FailedContent(state: ScanState.Failed) {
    Text(
        text = state.guess?.name ?: "Could not read that tag",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    ErrorBanner(
        error = state.error,
        tag = Tags.RESOLVE_ERROR,
        codeTag = Tags.RESOLVE_ERROR_CODE,
    )
}

/** 4.1, item 2: the state in English, in its `ExtendedColors` role, with a 24 dp leading icon. */
@Composable
private fun SheetTopRow(
    state: ScanState,
    onInput: (ScanInput) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = sheetStateLabel(state)
        val role = sheetStateRole(state)
        val tint = roleColor(role)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            if (label != null) {
                Icon(
                    imageVector = stateIcon(state, role),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(
                text = label ?: "Reading…",
                style = MaterialTheme.typography.labelMedium,
                color = if (label == null) MaterialTheme.colorScheme.onSurface else tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(Tags.RESOLVE_VARIANT),
            )
        }
        TextButton(
            shape = MaterialTheme.shapes.medium,
            onClick = { onInput(ScanInput.Dismiss) },
            modifier = Modifier.testTag(Tags.RESOLVE_DISMISS),
        ) {
            Text("Dismiss")
        }
    }
}

@Composable
private fun roleColor(role: SheetRole): Color =
    when (role) {
        SheetRole.LIVE -> MaterialTheme.extended.live
        SheetRole.TRASHED -> MaterialTheme.extended.trashed
        SheetRole.UNKNOWN -> MaterialTheme.extended.unknown
        SheetRole.REFUSED -> MaterialTheme.extended.refused
    }

private fun stateIcon(
    state: ScanState,
    role: SheetRole,
): ImageVector {
    val r = (state as? ScanState.Resolved)?.resolution
    return when {
        r is Resolution.Elsewhere || r is Resolution.Several -> TaldroIcons.Nfc
        role == SheetRole.LIVE -> TaldroIcons.Place
        role == SheetRole.TRASHED -> TaldroIcons.Trash
        role == SheetRole.REFUSED -> TaldroIcons.Close
        else -> TaldroIcons.Question
    }
}

/**
 * `SheetModel.error` is the state's own error on a `Failed` sheet and the newest failed Tape row's on a resolved
 * one (task 7). A `Failed` body shows its error itself, so the sheet-level banner stands down for it.
 */
private fun showsOwnError(state: ScanState): Boolean =
    state is ScanState.Failed || (state is ScanState.Resolved && state.resolution is Resolution.Failed)

/**
 * 4.1, item 3 — THE PLACE, AND IT IS THE HEADLINE. The ancestors as tappable crumbs, and the
 * IMMEDIATE PARENT last, alone, at 21/650 inside a 48 dp `primaryContainer` chip: the largest and the only
 * coloured thing above the fold. Redesign 4.3's three states are drawn as three different things and never as
 * the blank line this used to compose whenever `path` was null.
 */
@Composable
private fun PlaceBlock(
    model: SheetModel,
    onInput: (ScanInput) -> Unit,
) {
    val enabled = !model.queued
    Column(
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PATH),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // No "IN" label over it (design review r2): it was the one all-caps word in the app, and the pin on the
        // parent chip already says "where", as it does on the item screen.
        when (val place = model.place) {
            is SheetPath.Known -> KnownPlace(place, enabled, onInput)
            SheetPath.Building -> PathSkeleton()
            // BOTH of 4.3's not-recorded sentences are reachable from here, and a review has read this block as
            // having one dead arm once already. `TrashedHere` gets the trashed sentence. A LIVE hit gets the
            // generic one whenever the chain is genuinely unknown: `ScanPipeline` answers a failed `FetchPath`
            // GET with `PathUnavailable`, `ScanMachine` sets `pathUnavailable` on this sheet's own state, and
            // `ScanViewModel.localPath` then returns `NotRecorded` rather than a skeleton nothing will fill —
            // the index cannot complete the chain either, or it would have. Only `Provisional` never reaches
            // it, because a guess is never asked for a path.
            SheetPath.NotRecorded ->
                Text(
                    text = notRecordedCopy(model.state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
    }
}

@Composable
private fun KnownPlace(
    place: SheetPath.Known,
    enabled: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Crumbs(place.crumbs.dropLast(1).map { it.id to it.name }, enabled, onInput)
    val parent = place.crumbs.lastOrNull()
    // At the top level there is no parent to name, and "Top level" IS a level: the chip opens
    // `BrowseRoute(parentId = null)`, the same place the crumb of a root box would open.
    ParentChip(
        name = parent?.name ?: "Top level",
        itemId = parent?.id,
        enabled = enabled,
        onInput = onInput,
    )
}

/** The ancestors above the parent, wrapping to at most two lines; each one a 48 dp target that opens it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Crumbs(
    crumbs: List<Pair<String, String>>,
    enabled: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    if (crumbs.isEmpty()) return
    FlowRow(modifier = Modifier.fillMaxWidth()) {
        crumbs.forEachIndexed { n, (id, name) ->
            TextButton(
                shape = MaterialTheme.shapes.medium,
                onClick = { onInput(ScanInput.OpenCrumb(id)) },
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag(Tags.resolveCrumb(id)),
            ) {
                // The separator rides on the crumb before it, so the chain is one node per crumb and a bare
                // "›" is never a node of its own — spec 3.2's "every affordance carries a word".
                Text(
                    text = if (n < crumbs.lastIndex) "$name  ›" else name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ParentChip(
    name: String,
    itemId: String?,
    enabled: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled) { onInput(ScanInput.OpenCrumb(itemId)) }
                .testTag(Tags.RESOLVE_PARENT),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(imageVector = TaldroIcons.Place, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 4.3's middle state: a `surfaceVariant` bar, not a spinner and not a blank line. */
@Composable
private fun PathSkeleton() {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.width(SKELETON_WIDTH_DP.dp).height(SKELETON_HEIGHT_DP.dp),
        content = {},
    )
}

/** 4.1, item 4 — the thing itself, SECOND: a 64 dp reserved photo, the name, and whatever the variant adds. */
@Composable
private fun ThingRow(
    name: String,
    thumb: Any?,
    images: ImageLoader?,
    number: String? = null,
    container: Boolean? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReservedPhoto(thumb, images, THUMB_DP, Modifier.testTag(Tags.RESOLVE_THUMB), container = container)
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = NAME_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag(Tags.RESOLVE_NAME),
            )
            trailing?.invoke()
        }
        // Its own FULL-WIDTH line, under the whole row and not inside the name's column: this sheet is what a
        // person holding a printed label reads, so the number is the one thing on it that must not be cut. The
        // name keeps both of its lines; the number gets the sheet's whole width, which fits a 64-character
        // custom one at the default scale. Past that it middle-ellipsises, keeping the tail that tells two
        // near-identical numbers apart. `SHEET_MIN_DP` pays for this line, so it is inside the collapsed
        // viewport rather than scrollable-to.
        ItemNumberLine(
            number = number,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_NUMBER),
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

/**
 * The one miss that is a fact rather than an absence (API section 9): the string was an item's NUMBER, that
 * item was purged, and this inventory keeps deleted items' numbers taken. There is no create to offer —
 * claiming it is a 409 `number_retired` every time — so the sheet ends the search in words and says where the
 * rule lives. Mirrors the web's `LookupView` empty state.
 */
@Composable
private fun RetiredBody(tag: String) {
    Text(
        text = "This number belonged to an item that was deleted",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    ItemNumberLine(tag, Modifier.testTag(Tags.RESOLVE_NUMBER))
    Text(
        text =
            "Numbers of deleted items stay taken in this inventory, so nothing carries it now. " +
                "An owner can change that in the inventory's settings.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(Tags.RESOLVE_RETIRED),
    )
}

/**
 * The OPTIONAL number the new item starts with. Empty is the common case and the right one: it leaves
 * `number` absent, so an `auto` inventory hands out the next counter value, and the helper line says which of
 * the two this inventory does. Nothing is said once something has been typed — neither line is true of a box
 * with a number already in it.
 */
@Composable
private fun CreateNumberField(
    typedNumber: String,
    numbering: Numbering,
    nextNumber: Int,
    onTypedNumber: (String) -> Unit,
) {
    OutlinedTextField(
        value = typedNumber,
        onValueChange = onTypedNumber,
        singleLine = true,
        label = { Text("Number") },
        textStyle = MaterialTheme.typography.numberMono,
        supportingText = numberHint(typedNumber, numbering, nextNumber)?.let { hint -> { Text(hint) } },
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_CREATE_NUMBER),
    )
}

/**
 * A reserved square box on `surfaceVariant`, painted whether or not there is an image, so nothing jumps when
 * the bytes land and a photoless item is a deliberate empty box rather than a hole (redesign 3, shared rules).
 */
@Composable
private fun ReservedPhoto(
    thumb: Any?,
    images: ImageLoader?,
    sizeDp: Int,
    modifier: Modifier = Modifier,
    container: Boolean? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.size(sizeDp.dp),
    ) {
        // A photoless thing whose kind is known draws the same box or item glyph Browse and the trash draw
        // (design review r2: a blank grey square on the sheet, the box icon everywhere else). The provisional
        // guess does not know the kind yet, so it keeps the plain reserved square until the answer lands.
        if (thumb == null && container != null) {
            PhotoPlaceholder(container = container)
            return@Surface
        }
        AsyncImage(
            model = thumb,
            imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * The trashed sheet's one factual line. `deleted_at` is on every `ItemDto` and was rendered nowhere; the count
 * is claimed only when the server reports one, so the sheet never asserts that a box took things with it that
 * it cannot see. Redesign 10 withdrew the former location — the owner's "when I delete something it should be
 * gone" — so there is nothing else true to say here.
 */
@Composable
private fun TrashedLine(item: ItemDto) {
    val since = item.deletedAt?.let { "In the trash since ${formatDate(it)}" } ?: "In the trash"
    val inside = if (item.childCount > 0) " — ${item.childCount} things inside it went with it" else ""
    Text(
        text = since + inside,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.extended.trashed,
    )
}

/**
 * 4.1, item 5 — THE PLACE STRIP. A scanned box shows what is inside it; anything else shows what shares its
 * box, with the scanned thing FIRST, ringed 2 dp in `primary` and captioned "this one". This is what turns the
 * sheet from a record of an item into a picture of a place: the reader recognises the shelf faster than they
 * parse "Home › Garage › Shelf B › Bin 4".
 */
@Composable
private fun PlaceStrip(
    strip: SheetStrip?,
    images: ImageLoader?,
    enabled: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    if (strip == null) return
    Column(
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_STRIP),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = strip.heading, style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(strip.tiles.size) { n -> StripTileCell(strip.tiles[n], images, enabled, onInput) }
        }
    }
}

@Composable
private fun StripTileCell(
    tile: StripTile,
    images: ImageLoader?,
    enabled: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .width(TILE_DP.dp)
                .clickable(enabled = enabled) { onInput(ScanInput.OpenNeighbour(tile.itemId)) }
                .testTag(Tags.resolveTile(tile.itemId)),
    ) {
        val ring =
            if (tile.scanned) {
                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium)
            } else {
                Modifier
            }
        ReservedPhoto(tile.thumbUrl?.let { ImageRef(it) }, images, sizeDp = TILE_DP, modifier = ring)
        Text(
            text = tile.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (tile.scanned) {
            Text(
                text = "this one",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * 4.4 — the two variants that get told the truth instead of a guess. Each match is a row with the reserved
 * photo, the name, and a location line: the inventory the tag was found in. On `Several` the row IS the
 * control, as it has always been (`resolve.match.<n>` → `Pick`); on `Elsewhere` the single row is the record
 * and **Switch** in the band is the decision, so switching stays a decision rather than a leap.
 *
 * [enabled] is N6's rule reaching the one sheet control that was left out of it: `Several`'s rows were the only
 * action still live while a scan waited behind the sheet, and `queued()` drops `Pick`, so the tap did nothing
 * at all. A disabled `clickable` carries the `Disabled` semantics flag, which is what the reader — and the
 * test — sees. A row with no [onPick] is a record and not a control, so it takes no clickable either way.
 */
@Composable
private fun ForeignMatches(
    matches: List<LookupMatch>,
    images: ImageLoader?,
    enabled: Boolean,
    onPick: ((Int) -> Unit)?,
) {
    matches.forEachIndexed { n, match ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .let { if (onPick != null) it.clickable(enabled = enabled) { onPick(n) } else it }
                    .testTag(Tags.resolveMatch(n)),
        ) {
            ReservedPhoto(
                match.item.thumbRef(),
                images,
                THUMB_DP,
                Modifier.testTag(Tags.resolveMatchThumb(n)),
                container = match.item.isContainer(),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = match.item.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(Tags.resolveMatchName(n)),
                )
                // The inventory is the whole of the location the app knows without a second membership read;
                // the sheet says that much rather than nothing.
                Text(
                    text = match.inventory.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 4.4: the dead `AssistChip(onClick = { })` labelled "Also in <inventory>" becomes a real control that expands
 * those matches INLINE. It does not switch — switching from a live local hit is not a decision this sheet
 * offers — it answers "the same tag is on something over there, and here is what".
 */
@Composable
private fun ElsewhereExpander(
    elsewhere: List<LookupMatch>,
    images: ImageLoader?,
) {
    if (elsewhere.isEmpty()) return
    var open by remember(elsewhere) { mutableStateOf(false) }
    TextButton(
        shape = MaterialTheme.shapes.medium,
        onClick = { open = !open },
        modifier = Modifier.heightIn(min = 48.dp).testTag(Tags.RESOLVE_ELSEWHERE_CHIP),
    ) {
        val label =
            if (elsewhere.size == 1) {
                "Also in ${elsewhere.first().inventory.name}"
            } else {
                "Also in ${elsewhere.size} other inventories"
            }
        Text(if (open) "$label — hide" else "$label — show")
    }
    if (open) ForeignMatches(elsewhere, images, enabled = true, onPick = null)
}

/**
 * The name for the item this tag is about to carry. `Unknown` asks for focus as it opens — that variant exists
 * to be typed into; `TrashedHere` does not, because its primary action is **Restore** and a keyboard raised
 * over the sheet would bury it.
 *
 * The text it edits is hoisted into `ResolveSheet`, and so is the `ScanContext.dirty` report made from it
 * ([sheetFieldDirty]) — that is what makes a scan arriving behind it wait as `Queued` rather than replace the
 * sheet under the user's hands, and what lets it through again once the name has been sent.
 */
@Composable
private fun CreateNameField(
    typed: String,
    sent: Boolean,
    focus: FocusRequester,
    autofocus: Boolean,
    onTyped: (String) -> Unit,
) {
    if (autofocus) {
        // Inside the branch: a viewer's sheet has no field, and requesting focus with nothing attached throws.
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    OutlinedTextField(
        value = typed,
        // `onTyped` clears `sent` and reports `ScanContext.dirty` for both fields at once; see its definition.
        onValueChange = onTyped,
        singleLine = true,
        label = { Text("Name") },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(Tags.RESOLVE_CREATE_NAME),
    )
    // The write has no other sign on the sheet: `ProgressHairline` is composed for `Resolving` and
    // `Provisional`, and neither is this state. The two never overlap, so the tag is on one node at a time.
    ProgressHairline(visible = sent, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
}

/** The slot every variant's primary action sits in, so a flow can tap `resolve.primary` whatever the variant. */
@Composable
private fun PrimarySlot(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PRIMARY)) { content() }
}

/**
 * 4.1, item 6. The `resolve.primary` slot, then a wrapping row of 48 dp secondaries. While a scan waits behind
 * the sheet the reducer answers `Create`, `Dismiss` and `Back` and drops every other input (9f), so each
 * variant shows its controls DISABLED rather than live and inert — N6's rule for the Stow panel, applied to the
 * sheet. The name field and **Create** stay live: they are what releases the waiting scan.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("LongParameterList", "LongMethod")
private fun SheetActions(
    model: SheetModel,
    writes: Boolean,
    typed: String,
    typedNumber: String,
    sent: Boolean,
    nameFocus: FocusRequester,
    onInput: (ScanInput) -> Unit,
    onSent: () -> Unit,
) {
    val enabled = !model.queued
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val state = model.state) {
            // No mutating control on an unconfirmed guess (5.4): the writing buttons arrive with the
            // confirmation, so a provisional sheet offers the one read.
            is ScanState.Provisional ->
                PrimarySlot { SheetButton("Open", Tags.RESOLVE_OPEN, true) { onInput(ScanInput.Open) } }
            is ScanState.Failed ->
                PrimarySlot { SheetButton("Retry", Tags.RESOLVE_RETRY, enabled) { onInput(ScanInput.Retry) } }
            is ScanState.Resolved ->
                ResolvedActions(state, writes, enabled, typed, typedNumber, sent, nameFocus, onInput, onSent)
            else -> Unit
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
private fun ResolvedActions(
    state: ScanState.Resolved,
    writes: Boolean,
    enabled: Boolean,
    typed: String,
    typedNumber: String,
    sent: Boolean,
    nameFocus: FocusRequester,
    onInput: (ScanInput) -> Unit,
    onSent: () -> Unit,
) {
    when (val r = state.resolution) {
        is Resolution.Here -> {
            PrimarySlot { SheetButton("Open", Tags.RESOLVE_OPEN, enabled) { onInput(ScanInput.Open) } }
            if (writes) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (r.item.parentId != null) {
                        SheetSecondary("Take out of box", Tags.RESOLVE_CHECK_OUT, enabled) {
                            onInput(ScanInput.CheckOut)
                        }
                    }
                    SheetSecondary("Move…", Tags.RESOLVE_PUT_IN_BOX, enabled) {
                        onInput(ScanInput.PutInBox)
                    }
                    SheetSecondary("Put things in this", Tags.RESOLVE_STOW_INTO, enabled) {
                        onInput(ScanInput.StowInto)
                    }
                }
            }
        }
        // Redesign 10.5, the owner's words: "I want the option to find the old one or create a new one. If i
        // create a new the old should not be found anymore." EXACTLY TWO actions — and "Open (read-only)" is
        // gone, because a trashed record is not what the person holding the tag came for.
        is Resolution.TrashedHere ->
            if (writes) {
                PrimarySlot { SheetButton("Restore", Tags.RESOLVE_RESTORE, enabled) { onInput(ScanInput.Restore) } }
                // Live while nothing is typed, unlike `Unknown`'s: this sheet's field is below the fold and not
                // focused, so the tap with an empty name is what brings it up (and the keyboard with it).
                SheetButton("Create a new item on this tag", Tags.RESOLVE_CREATE, !sent) {
                    if (typed.isBlank()) {
                        nameFocus.requestFocus()
                    } else {
                        onInput(ScanInput.Create(typed, typedNumber))
                        onSent()
                    }
                }
            } else {
                // A viewer can write neither, so the read they used to have is all that is left.
                PrimarySlot { SheetButton("Open", Tags.RESOLVE_OPEN, enabled) { onInput(ScanInput.Open) } }
            }
        is Resolution.Elsewhere ->
            PrimarySlot {
                SheetButton("Switch to ${r.match.inventory.name}", Tags.RESOLVE_SWITCH, enabled, maxLines = 2) {
                    onInput(ScanInput.Switch)
                }
            }
        // `Several` has no one primary: each match row above IS its own control (`resolve.match.<n>`).
        is Resolution.Several -> Unit
        // A RETIRED number offers nothing at all: `offersCreate` is false for it, so the reducer would drop the
        // input, and a button that is refused by construction is worse than no button. The body says why.
        is Resolution.Unknown ->
            if (writes && !r.retired) {
                PrimarySlot {
                    SheetButton("Create item", Tags.RESOLVE_CREATE, typed.isNotBlank() && !sent) {
                        onInput(ScanInput.Create(typed, typedNumber))
                        onSent()
                    }
                }
                SheetSecondary(
                    "Attach to an existing item…",
                    Tags.RESOLVE_ATTACH,
                    // Attach leaves the sheet, which a waiting scan would outlive with nowhere to land; the
                    // queued chip above says why it is inert until the field settles (5.9).
                    enabled,
                ) { onInput(ScanInput.Attach) }
            }
        is Resolution.Failed ->
            PrimarySlot { SheetButton("Retry", Tags.RESOLVE_RETRY, enabled) { onInput(ScanInput.Retry) } }
    }
}

@Composable
private fun SheetButton(
    label: String,
    tag: String,
    enabled: Boolean,
    // "Switch to <inventory>" carries a name the user chose, and at one line everything past about twenty
    // characters became an ellipsis — the button named no inventory at all. The others are fixed copy that
    // fits, so they keep the single line and the taller button stays the exception.
    maxLines: Int = 1,
    onClick: () -> Unit,
) {
    Button(
        shape = MaterialTheme.shapes.medium,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP.dp).testTag(tag),
    ) {
        Text(label, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetSecondary(
    label: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 14 sp and 12 dp of side padding — the token file's in-content control, at the 48 dp thumb target — so the
    // three secondaries of a live item fit ONE row on a 411 dp phone. At 16 sp they wrapped to two, and the band
    // grew until it pushed the place, the headline, below the fold of a 45 % sheet (seen on the e2e AVD).
    OutlinedButton(
        shape = MaterialTheme.shapes.medium,
        border = homeScanOutline(enabled),
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.heightIn(min = SECONDARY_DP.dp).testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val THUMB_DP = 64
private const val TILE_DP = 72
private const val PRIMARY_DP = 56
private const val SECONDARY_DP = 48
private const val SKELETON_WIDTH_DP = 160
private const val SKELETON_HEIGHT_DP = 24

/** The thing row's text budget: two lines, and a numbered item spends one of them on its number. */
private const val NAME_LINES = 2
