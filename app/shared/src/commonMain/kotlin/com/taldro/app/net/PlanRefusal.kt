package com.taldro.app.net

import kotlin.time.Instant

/**
 * The five `details.reason` values with which the plans contract (#186) refuses a write, an invite, a
 * registration or an AI action on a route that EXISTED before plans. All five are `403 forbidden`, never a new
 * top-level code (spec, *New refusals on existing routes*). The key refusals of `POST /me/plan/redeem` are not
 * here: they are answers on the plan's own route and `PlanCopy.keyRefusalLine` words them from `Forbidden`,
 * `BadRequest` and `Conflict`.
 */
enum class PlanReason(
    val wire: String,
) {
    ITEMS_EXCEEDED("plan_items_exceeded"),
    SEATS_USED("plan_seats_used"),
    ALLOWANCE_USED("plan_allowance_used"),
    EXPIRED("plan_expired"),
    NO_AI("plan_no_ai"),
    ;

    companion object {
        fun fromWire(wire: String?): PlanReason? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One plan refusal and the numbers it carries, exactly as the API sent them: `limit`, `used` and `adding` for
 * the item limit, `seats` and `used` for a seat, `resets_at` for a spent allowance, `expired_at` for a lapse.
 * A number or a date the body does not carry -- or carries garbled -- is null, and the wording falls back to
 * the sentence that needs none (`PlanCopy.refusalSentence`).
 */
data class PlanRefusal(
    val reason: PlanReason,
    val limit: Long? = null,
    val used: Long? = null,
    val adding: Long? = null,
    val seats: Long? = null,
    val resetsAt: Instant? = null,
    val expiredAt: Instant? = null,
)
