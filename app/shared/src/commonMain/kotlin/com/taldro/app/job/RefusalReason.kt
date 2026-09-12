package com.taldro.app.job

import com.taldro.app.api.generated.models.LookupMatch

/** Why a controller refused a resolution without writing anything (spec 5.7). */
sealed interface RefusalReason {
    data object Self : RefusalReason

    data object AlreadyThere : RefusalReason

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
