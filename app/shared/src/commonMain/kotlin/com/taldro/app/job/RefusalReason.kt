package com.taldro.app.job

import com.taldro.app.api.generated.models.LookupMatch

/** Why a controller refused a resolution without writing anything (spec 5.7). */
sealed interface RefusalReason {
    data object Self : RefusalReason

    data object AlreadyThere : RefusalReason

    /**
     * The scanned string is this item's own NUMBER, not a free tag. The API refuses it with a 422 on `tags`
     * ("a tag list carrying the item's own number is a 422", section 9), and the item already resolves by it,
     * so there is nothing to add and nothing to fix — which is a different sentence from "it already has that
     * tag" and has to read as one.
     */
    data object AlreadyItsNumber : RefusalReason

    /**
     * 409 `number_retired`: the string belonged to an item that was deleted and this inventory keeps deleted
     * items' numbers taken. Unlike [TagTaken] there is no holder to name or open.
     */
    data class NumberRetired(
        val tag: String,
    ) : RefusalReason

    /** 409 `numbers_exhausted`: the inventory's counter has no number left up to `999-999`. */
    data object NumbersExhausted : RefusalReason

    data object Cycle : RefusalReason

    /** The banner names `matches[0].inventory` and offers Switch; `Several` lists them all (11.1). */
    data class Foreign(
        val matches: List<LookupMatch>,
    ) : RefusalReason

    data object Viewer : RefusalReason

    /** `details.item_id` from a 409 `tag_taken`, or the local holder's id. */
    data class TagTaken(
        val holderId: String,
    ) : RefusalReason
}
