package com.taldro.app.ui.text

import com.taldro.app.auth.AuthCopy
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
import com.taldro.app.vm.ReceiptCopy

/**
 * Every word the import says, in one object.
 *
 * **Nothing here is written on this side.** The web client ships the identical strings from
 * `ui/web/src/routes/inventories/importCopy.ts`, and the "Exact copy" table of
 * `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md` is what the two are diffed on. A change
 * here is a change to that table and to the web's file with it; `ImportCopyTest` is what stops this side
 * moving alone.
 *
 * [failure] branches on the API `code`, exactly as the web's `importFailure` does, and never renders the
 * API's own message -- "entry 12: invalid utf-8 in name" is not a sentence. The one exception is a 422 that
 * names an archive ENTRY rather than `format` or `version`: there the entry is the only thing that tells a
 * person which file in their archive is the problem, so it is shown as the detail of [damaged].
 *
 * A plan refusal (#186) is worded by `PlanCopy`, the plans wording table, and only followed here by
 * [NOTHING_KEPT].
 */
object ImportCopy {
    const val TITLE: String = "Import"
    const val ACTION: String = "Import an inventory"
    const val HELPER: String =
        "Restore a zip made by Export inventory, from this server or another one. " +
            "It becomes a new inventory that only you are in."
    const val MEMBERS_NOTE: String = "Other members are not brought across; you become the owner."
    const val PICK: String = "Choose a file"
    const val BUSY: String = "Importing…"
    const val WORKING: String = "Reading the file and building the inventory. This can take a few minutes."
    const val CANCELLED: String = "No file chosen."
    const val NOTHING_KEPT: String = "Nothing was created — an import is all or nothing."
    const val TOO_LARGE: String =
        "The items in that file come to more than this server takes in one import (12 MB)."
    const val NOT_A_ZIP: String = "That file is not a zip archive."
    const val NOT_AN_EXPORT: String = "That zip is not a taldro export."
    const val TOO_NEW: String = "That export was made by a newer version of taldro than this server runs."
    const val SERVER_BUSY: String = "Another import is running on this server. Try again in a moment."
    const val TOO_MANY_ITEMS: String = "That export has more items than this server allows in one inventory."
    const val FAILED: String = "The import did not finish."
    const val STAY: String = "Leaving pauses the upload; you can continue later with the same file."
    const val CONTINUE: String = "Continue uploading photos"
    const val FORGET: String = "Stop uploading photos"

    /** `1 item`, `3 items`: the web's `count`, the one plural rule of the table. */
    fun count(
        n: Long,
        one: String,
        many: String,
    ): String = if (n == 1L) "1 $one" else "$n $many"

    fun done(
        name: String,
        items: Long,
        tally: PhotoTally,
    ): String {
        val made = "Imported $name: ${count(items, "item", "items")}"
        if (tally.expected == 0L) return "$made."
        return "$made, ${tally.arrived} of ${count(tally.expected, "photo", "photos")}."
    }

    fun missed(
        reason: PhotoReason,
        n: Long,
    ): String {
        val one = n == 1L
        return when (reason) {
            PhotoReason.TRASHED ->
                if (one) {
                    "1 photo belongs to an item in the trash and was not brought across."
                } else {
                    "$n photos belong to items in the trash and were not brought across."
                }
            PhotoReason.TOO_LARGE ->
                if (one) {
                    "1 photo is larger than this server accepts."
                } else {
                    "$n photos are larger than this server accepts."
                }
            PhotoReason.UNSUPPORTED ->
                if (one) {
                    "1 photo is in a format this server does not store."
                } else {
                    "$n photos are in a format this server does not store."
                }
            PhotoReason.UNREADABLE ->
                if (one) "1 photo could not be read from the file." else "$n photos could not be read from the file."
            PhotoReason.GONE ->
                if (one) {
                    "1 photo was not uploaded because its item was deleted in the meantime."
                } else {
                    "$n photos were not uploaded because their items were deleted in the meantime."
                }
        }
    }

    /** What arrived, then why the rest did not, in `PhotoReason`'s order -- the web's `REASONS` order. */
    fun summary(
        name: String,
        items: Long,
        tally: PhotoTally,
    ): String =
        (
            listOf(done(name, items, tally)) +
                PhotoReason.entries.filter { tally.missed(it) > 0 }.map { missed(it, tally.missed(it)) } +
                // #377: the web's `receipt.importMissed`, word for word.
                listOfNotNull(tally.receiptsMissed.takeIf { it > 0 }?.let { ReceiptCopy.importMissed(it.toInt()) })
        ).joinToString(" ")

    fun uploading(
        at: Int,
        total: Int,
    ): String = "Uploading photos: $at of $total."

    fun paused(
        at: Int,
        total: Int,
    ): String = "The photo upload paused at $at of $total: the connection dropped or the server was busy."

    fun pending(name: String): String =
        "Photos for $name are not all uploaded yet. Choose the file it was imported from to continue."

    fun wrongFile(name: String): String = "That is not the file $name was imported from."

    fun stoppedNoAccess(name: String): String = "The photo upload stopped: you can no longer change $name."

    fun stoppedGone(name: String): String =
        "The photo upload stopped: $name is gone, or you are no longer a member of it."

    /** A file refused before any request: the sentence the server would have answered, and the promise with it. */
    fun refusal(problem: ExportProblem): String {
        val sentence =
            when (problem) {
                ExportProblem.NOT_A_ZIP -> NOT_A_ZIP
                ExportProblem.NOT_AN_EXPORT -> NOT_AN_EXPORT
                ExportProblem.TOO_NEW -> TOO_NEW
                ExportProblem.TOO_LARGE -> TOO_LARGE
            }
        return "$sentence $NOTHING_KEPT"
    }

    fun damaged(detail: String): String = "That export file is damaged: $detail"

    /** `{when}` is [AuthCopy.whenAgain]: the shared mapping, singular at one included. */
    fun onceAMinute(retryAfterSeconds: Long?): String =
        "You can import once a minute. Try again ${AuthCopy.whenAgain(retryAfterSeconds)}."

    /**
     * One API failure, one sentence, plus the promise a person actually wants after one: that the server
     * kept nothing. Every branch appends [NOTHING_KEPT], because "all or nothing" is worthless to somebody
     * who cannot tell which half they got.
     */
    fun failure(error: TaldroError): String {
        val sentence =
            when (error) {
                is TaldroError.PayloadTooLarge -> TOO_LARGE
                is TaldroError.UnsupportedMedia -> NOT_A_ZIP
                is TaldroError.Validation -> validation(error)
                is TaldroError.RateLimited -> onceAMinute(error.retryAfterSeconds)
                // #186: the archive would take the plan past its item limit. The message is already the plan's
                // sentence with the numbers (`adding`, `limit`, `used`); NOTHING_KEPT follows it like every
                // other import failure.
                is TaldroError.PlanRefused -> error.message
                // `token_read_only` is the other reason a 403 lands here, and it is not a sentence about the
                // archive: a read-only API token cannot import at all, which FAILED says without claiming
                // the file is at fault.
                is TaldroError.Forbidden -> if (error.reason == PLAN_ITEM_LIMIT) TOO_MANY_ITEMS else FAILED
                // 503 `unavailable` is the slot and the memory budget; 500, 501 and 502 share this type and
                // are not a wait, so they fall through to FAILED with the rest.
                is TaldroError.Server -> if (error.code == UNAVAILABLE) SERVER_BUSY else FAILED
                else -> FAILED
            }
        return "$sentence $NOTHING_KEPT"
    }

    /**
     * `format` and `version` are the two field names the API guarantees; every other 422 carries the
     * offending archive ENTRY in `field`, which is the one detail worth putting in front of a person. A
     * 422 with no fields at all is a document this route does not produce, and "not a taldro export" is the
     * closest true thing to say about it.
     */
    private fun validation(error: TaldroError.Validation): String {
        val first = error.fields.firstOrNull() ?: return NOT_AN_EXPORT
        return when (first.field) {
            "format" -> NOT_AN_EXPORT
            "version" -> TOO_NEW
            else -> damaged("${first.field}: ${first.message}")
        }
    }

    private const val PLAN_ITEM_LIMIT = "plan_item_limit"
    private const val UNAVAILABLE = "unavailable"
}
