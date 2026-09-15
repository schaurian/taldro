package com.taldro.app.ui.screens

import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanState
import com.taldro.app.ui.text.counterNumber

// The sheet's words and its colour role, as pure functions — no Compose, so a unit test pins the copy the owner
// reads instead of a screenshot doing it.
//
// Redesign 4.1, item 2: `resolve.variant` says the state IN ENGLISH and stops rendering `Resolution::simpleName`.
// Until step 5 the user of a trashed tag read the word "TrashedHere". The machine's own name is still on screen
// for the flows that need it — the debug-only `scan.state` node renders `ScanState.name` verbatim.

/** Which of `ExtendedColors`' twelve state roles this sheet wears. The composable maps it to the colours. */
enum class SheetRole {
    LIVE,
    TRASHED,
    UNKNOWN,
    REFUSED,
}

/**
 * The state line. Null only before there is a state to describe, which the caller renders as "Reading…".
 * A `Provisional` sheet is an unconfirmed `Here` and says the same thing the confirmed one will; the hairline
 * under it is what says it is not settled yet.
 */
fun sheetStateLabel(state: ScanState): String? =
    when (state) {
        is ScanState.Provisional -> LIVE_LABEL
        is ScanState.Resolved -> resolutionLabel(state.resolution)
        is ScanState.Failed -> FAILED_LABEL
        else -> null
    }

fun sheetStateRole(state: ScanState): SheetRole =
    when (state) {
        is ScanState.Provisional -> SheetRole.LIVE
        is ScanState.Failed -> SheetRole.REFUSED
        is ScanState.Resolved ->
            when (val r = state.resolution) {
                is Resolution.Here -> SheetRole.LIVE
                is Resolution.TrashedHere -> SheetRole.TRASHED
                is Resolution.Failed -> SheetRole.REFUSED
                // A retired number is the trace of a DELETED item, so it wears the trashed role rather than
                // the unknown one: "never seen" and "was deleted" must not look the same on the sheet.
                is Resolution.Unknown -> if (r.retired) SheetRole.TRASHED else SheetRole.UNKNOWN
                else -> SheetRole.UNKNOWN
            }
        else -> SheetRole.UNKNOWN
    }

private fun resolutionLabel(r: Resolution): String =
    when (r) {
        is Resolution.Here -> LIVE_LABEL
        is Resolution.TrashedHere -> TRASHED_LABEL
        is Resolution.Elsewhere -> "In another inventory"
        is Resolution.Several -> "Found in ${r.matches.size} inventories"
        is Resolution.Unknown -> if (r.retired) RETIRED_LABEL else "This tag is not used yet"
        is Resolution.Failed -> FAILED_LABEL
    }

/**
 * The place block's one line when there is no chain to draw (redesign 4.3). Never a blank `Text`: a headline
 * that cannot be filled in has to say so, and a trashed item's former location is gone for good — the API
 * cannot answer it and the owner does not want it to (10, "9.1 REPLACED").
 */
fun notRecordedCopy(state: ScanState): String =
    if (state is ScanState.Resolved && state.resolution is Resolution.TrashedHere) {
        "Where it was is no longer recorded."
    } else {
        "Location not recorded"
    }

/**
 * Whether the sheet's create fields still hold UNSAVED input — the one thing a scan arriving behind the sheet
 * must not destroy (5.9), and therefore the one thing that keeps that scan waiting.
 *
 * The NUMBER box counts as well as the name: a number somebody typed is input exactly as a name is, and a
 * scan that replaced the sheet under it threw it away in silence. It counts only when it DIFFERS from
 * [seededNumber] though — a trashed hit pre-fills the box with the trashed item's own number, and treating
 * that as unsaved input would queue every scan behind a sheet nobody has typed into.
 *
 * A name that has been **sent** is no longer unsaved: the create is carrying it, the field is about to be torn
 * down with the sheet, and 5.9 says the create and the release happen in the same transition. Reporting it
 * dirty for the whole of the write is what broke e2e flow 06: `Create` released the waiting scan, the released
 * scan re-entered against a context that still said dirty, `resolved × Scanned{dirty}` queued it again, and
 * `scan.queuedChip` never cleared. `sent` goes back to false when a create comes back refused or failed, which
 * re-arms this for the retry.
 */
fun sheetFieldDirty(
    typed: String,
    number: String,
    seededNumber: String,
    sent: Boolean,
): Boolean = (typed.isNotBlank() || number != seededNumber) && !sent

/**
 * The helper line under the sheet's and Home's optional **Number** box, and the whole question the box raises:
 * what does an EMPTY one do? It is answered per inventory, so the box cannot answer it by itself.
 *
 * Nothing is said once something has been typed: neither line is true of a box with a number in it, and "gets
 * the next number automatically" under a number somebody just wrote would be a straightforward lie. The web
 * half's `NewPage` says the same two sentences for the same reason.
 */
fun numberHint(
    typed: String,
    numbering: Numbering,
    nextNumber: Int,
): String? =
    when {
        typed.isNotBlank() -> null
        numbering == Numbering.OFF -> "No number unless you give one"
        // The number itself, not a promise about one. It is ONE short line on purpose: under a narrow box in a
        // `ThumbBar` that caps at 45 %, "Gets the next number automatically" wrapped to three lines and at
        // 200 % text pushed **Add** past the bar's edge. It is also simply more useful — the reader can
        // compare it against the labels already on the shelf.
        else -> counterNumber(nextNumber)?.let { "Next: $it" } ?: "Every number is used"
    }

/** The sheet's own words for a retired number; the body below it says what an owner can do about it. */
const val RETIRED_LABEL: String = "That number is retired"

private const val LIVE_LABEL = "In this inventory"
private const val TRASHED_LABEL = "In the trash"
private const val FAILED_LABEL = "Could not read that tag"
