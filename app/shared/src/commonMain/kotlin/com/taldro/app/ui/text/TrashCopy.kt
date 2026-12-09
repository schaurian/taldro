package com.taldro.app.ui.text

/**
 * What the trash says back (#169, parity rows T8 and E6).
 *
 * A restore reattaches the subtree to its nearest LIVE ancestor, so an item whose own container is still in the
 * trash comes back somewhere else -- and the trash row simply disappeared from the listing, leaving the reader
 * to find out by looking. The web says it in a toast (`ui/web/src/routes/trash/TrashPage.tsx::restoredMessage`,
 * `role="status"` region); this app has no toast region and the redesign's rule is that it answers in the row
 * it changed, so the same sentences land in the row that vanished, for a moment, before it goes.
 *
 * **Every sentence here is the web's, character for character**, and `TrashCopyMappingTest` holds them to it.
 * A copy that lives on one platform and drifts on the other is two products.
 *
 * The one Android-only rendering is [EMPTIED]: the web's `The trash has been emptied.` is a toast and this is
 * the empty state's TITLE, and no title in this app carries terminal punctuation ("The trash is empty", "No
 * inventories yet"). Same words, no full stop. The web owes no mirror for it -- there is no new sentence.
 */
object TrashCopy {
    /**
     * The web's `trashRetentionLine`, from `GET /server`'s `retention.trash_days` (review r1, #10). Null when the
     * server does not say, which draws no line rather than "after a while".
     */
    fun retention(days: Int?): String? =
        when (days) {
            null -> null
            0 -> "Trashed items stay until you empty the trash."
            else -> "Trashed items are removed for good after ${com.taldro.app.ai.AiCopy.daysWord(days)}."
        }

    /**
     * Where the restore actually put it, from the API's OWN answer: `parentId` in the restored `ItemDto` is
     * where the item landed, which is not always where it was. Never the row's stored path -- the row is what
     * the listing said BEFORE the write, and an item whose container is still in the trash has just moved.
     */
    fun restored(
        name: String,
        parentId: String?,
    ): String =
        if (parentId == null) {
            "$name has been restored to the top level — a restore puts an item in its nearest surviving " +
                "container, and its own may still be in the trash."
        } else {
            "$name has been restored into its nearest surviving container."
        }

    /** A purge from a trash row: `purge_item` is irreversible and the row says so on its way out. */
    fun purged(name: String): String = "$name is gone for good."

    /**
     * **Empty the trash**, in the empty state the press leaves behind — the one answer that is not a row,
     * because after a `purge_all` there is no row left to answer in. See the class comment for the full stop.
     */
    const val EMPTIED: String = "The trash has been emptied"

    /** The empty state under [EMPTIED], and under "The trash is empty" when nothing was emptied here. */
    const val EMPTY_BODY: String = "Anything you remove lands here first, with everything that was inside it."

    /** The empty state's title when this screen did not empty the trash itself. */
    const val EMPTY_TITLE: String = "The trash is empty"
}
