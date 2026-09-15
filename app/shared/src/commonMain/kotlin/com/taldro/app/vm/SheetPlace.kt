package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError
import com.taldro.app.tape.RowStatus
import com.taldro.app.ui.text.NUMBERS_EXHAUSTED_MESSAGE
import com.taldro.app.ui.text.numberRetiredMessage

/**
 * Where the scanned thing is, as the sheet draws it — redesign 4.3's three states, and the reason they are a
 * sealed type rather than a nullable list: a `null` path and an empty one used to render the same blank line,
 * so "this is at the top level", "the chain has not arrived yet" and "there is no chain" were indistinguishable
 * on screen. The sheet has to say which of the three it means, because the place is now the headline.
 *
 * The chain itself is read from the local `TagIndex` snapshot with zero network calls (4.2) and is replaced,
 * silently, by the server's `ItemDetail.path` when that lands.
 */
sealed interface SheetPath {
    /**
     * The chain, root first. EMPTY is not "unknown": it is the top level, and the sheet says so in words.
     */
    data class Known(
        val crumbs: List<PathEntry>,
    ) : SheetPath

    /** A chain is on its way — the index has not got this item yet, or the single-item GET is in flight. */
    data object Building : SheetPath

    /**
     * Nothing is coming. A trashed item's former location does not exist server-side at any price (4.4), and
     * the owner does not want it back (10, "9.1 REPLACED").
     */
    data object NotRecorded : SheetPath
}

/** One tile in the place strip: a reserved square photo and a two-line name (redesign 4.1). */
data class StripTile(
    val itemId: String,
    val name: String,
    val thumbUrl: String?,
    /** The scanned thing itself: first in the row, ringed in `primary`, captioned "this one". */
    val scanned: Boolean,
)

/**
 * The strip under the thing: what is inside a scanned box, or what a scanned thing shares its box with.
 * [heading] is the whole copy, so the wording is pinned by a view-model test rather than by a screenshot.
 */
data class SheetStrip(
    val heading: String,
    val tiles: List<StripTile>,
) {
    companion object {
        /**
         * At most this many tiles. The strip is a horizontal `LazyRow` so the cost is drawing, not the list —
         * but `childrenOf(null)` on a flat inventory is every top-level item, up to `TagIndex.MAX_ITEMS`, and
         * building five thousand `StripTile`s on the frame a sheet opens is not worth a row nobody scrolls to
         * the end of. The heading keeps the true count.
         */
        const val MAX_TILES = 24
    }
}

/**
 * The error the SHEET shows for a finished write, from the row's status.
 *
 * A refusal is an answer, not a silence. `SheetModel.error` was built from `RowStatus.Failed` alone, so a
 * create the server answered 409 `tag_taken` — which is exactly what a trashed hit carrying three tags gets
 * when a LIVE item already holds one of them — produced no banner at all; and because the sheet's only reset
 * of its `sent` latch is the arrival of an error, **Create** stayed disabled with the typed name still in the
 * field until the 8 s auto-dismiss threw both away. The person was told nothing and could do nothing.
 *
 * [holderName] resolves a `TagTaken` holder's id to a name when the index has it, so the banner can say what
 * the tag is on rather than quoting an id at the reader.
 */
fun sheetBannerError(
    status: RowStatus?,
    holderName: (String) -> String? = { null },
): TaldroError? =
    when (status) {
        is RowStatus.Failed -> status.error
        is RowStatus.Refused -> status.reason.asError(holderName)
        else -> null
    }

private fun RefusalReason.asError(holderName: (String) -> String?): TaldroError =
    when (this) {
        is RefusalReason.TagTaken ->
            TaldroError.TagTaken(
                tag = "",
                itemId = holderId,
                status = null,
                message =
                    holderName(holderId)
                        ?.let { "That tag is already on $it" }
                        ?: "That tag is already on another item",
                requestId = null,
            )
        is RefusalReason.Foreign ->
            conflict(
                this.matches
                    .firstOrNull()
                    ?.inventory
                    ?.name
                    ?.let { "That tag is in $it" } ?: "That tag is in another inventory",
            )
        RefusalReason.Viewer -> conflict("You can only look in this inventory")
        RefusalReason.Self -> conflict("A thing cannot go inside itself")
        RefusalReason.AlreadyThere -> conflict("It is already there")
        RefusalReason.AlreadyItsNumber -> conflict("This item already carries that as its number")
        is RefusalReason.NumberRetired -> conflict(numberRetiredMessage(tag))
        RefusalReason.NumbersExhausted -> conflict(NUMBERS_EXHAUSTED_MESSAGE)
        RefusalReason.Cycle -> conflict("That box is inside the thing you are moving")
    }

private fun conflict(message: String): TaldroError = TaldroError.Refused(message)
