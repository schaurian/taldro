package com.taldro.app.ui.text

import com.taldro.app.auth.AuthCopy
import com.taldro.app.net.TaldroError

/**
 * Every word the import says, in one object.
 *
 * **Nothing here is written on this side.** The web client ships the identical strings from
 * `ui/web/src/routes/inventories/importCopy.ts`, and the "Exact copy" table of
 * `docs/superpowers/plans/2026-09-18-import.md` is what the two are diffed on. A change here is a change to
 * that table and to the web's file with it; `ImportCopyTest` is what stops this side moving alone.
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
    const val TOO_LARGE: String = "That file is larger than this server accepts for an import. The limit is 100 MB."
    const val NOT_A_ZIP: String = "That file is not a zip archive."
    const val NOT_AN_EXPORT: String = "That zip is not a taldro export."
    const val TOO_NEW: String = "That export was made by a newer version of taldro than this server runs."
    const val SERVER_BUSY: String = "Another import is running on this server. Try again in a moment."
    const val TOO_MANY_ITEMS: String = "That export has more items than this server allows in one inventory."
    const val FAILED: String = "The import did not finish."

    fun done(
        name: String,
        items: Long,
        photos: Long,
    ): String = "Imported $name: $items items, $photos photos."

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
