package com.taldro.app.job

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7, the `Unknown` variant's *Create*: `POST …/items` with the name, the parent and the scanned tag.
 * A resolution that already names a holder in this inventory is refused without a call; the server's 409
 * `tag_taken` is the guard for the race, and a 422 is not retryable (the same body would be refused again).
 */
class CreateController(
    val name: String,
    val parentId: String?,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
    /**
     * A number the person TYPED, or null. Null is sent as an ABSENT field, never as an explicit `null`:
     * absent lets an `auto` inventory give the item the next number from its counter, which is the owner's
     * "every item added gets a number" (API section 9). Only a typed value overrides it.
     *
     * Last, with a default, so the dozen fixtures that build this controller positionally keep reading; the
     * one production caller — `ControllerFactory` — passes it by name.
     */
    val number: String? = null,
) : JobController {
    override val ref: JobRef = JobRef.Create(name, parentId, number)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val label = name.ifBlank { r.tag }
        if (r is Resolution.Failed) return failedOutcome(r.error, label, null, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, null)
        // Only a LIVE holder is refused without a request. A TRASHED one yields its tag to the item this
        // create is about to make (redesign 10.5, API #106): the request goes out, the server moves the
        // `item_tags` row inside `lock_inventory`, and the trashed item stays in the trash without the tag —
        // which is the owner's rule, "if I create a new the old should not be found anymore".
        val holder = (r as? Resolution.Here)?.item
        if (holder != null) return refusedOutcome(RefusalReason.TagTaken(holder.id), holder.name, holder.id)
        val wanted = number?.trim()?.ifBlank { null }
        val body = CreateItem(name = name, number = wanted, parentId = parentId, tags = tagsFor(r, wanted))
        return when (val res = items.create(body)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Created(res.value.id)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken ->
                        refusedOutcome(RefusalReason.TagTaken(e.itemId), index.labelFor(e.itemId, label), e.itemId)
                    // Neither is retryable and neither is a fault: the same body would be refused again, and
                    // a number nothing holds is an answer the person has to read, not a transport blip.
                    is TaldroError.NumberRetired -> refusedOutcome(RefusalReason.NumberRetired(e.tag), label, null)
                    is TaldroError.NumbersExhausted -> refusedOutcome(RefusalReason.NumbersExhausted, label, null)
                    is TaldroError.Validation -> failedOutcome(e, label, null, retryable = false)
                    else -> failedOutcome(e, label, null)
                }
        }
    }

    /**
     * The tags the new item takes. For a trashed hit that is EVERY tag the trashed item holds, the scanned one
     * first — the owner's rule is "if I create a new one the old should not be found anymore with the NFC or QR
     * code or number", and one physical thing can carry all three as three tags. API #106 moves only the tags a
     * write names, so creating on the scanned tag alone would leave the old item findable by the other two. The
     * sheet has no tag editor to drop one before saving, so all of them go (the sheet shows them first).
     * `TrashedHere.item` is the lookup's full `ItemDto`, so no fetch is needed to know them.
     *
     * **A string is never sent as both.** Tags and numbers share one namespace, and the API refuses a request
     * that puts one string in both places with a 422 "must not also be a tag" (section 9). Two strings have to
     * come out of the tag list for that reason:
     *
     *  - [number], the one this create is claiming — the sheet pre-fills it with the trashed item's own
     *    number, so on a trashed hit the two overlap by construction and every such create was a guaranteed
     *    422 before this filter;
     *  - the trashed item's own `number`, even when this create claims no number at all. It is not one of its
     *    `tags` (the API is explicit that the number is not among them), and sending it as one would turn a
     *    printed NUMBER label into a tag on the new item while the counter handed that item a different
     *    number — two strings on the thing, and neither of them the one on the label.
     */
    private fun tagsFor(
        r: Resolution,
        number: String?,
    ): List<String> {
        val taken = setOfNotNull(number, (r as? Resolution.TrashedHere)?.item?.number)
        val tags =
            when (r) {
                is Resolution.TrashedHere -> (listOf(r.tag) + r.item.tags).distinct()
                else -> listOf(r.tag)
            }
        return tags.filterNot { it in taken }
    }
}
