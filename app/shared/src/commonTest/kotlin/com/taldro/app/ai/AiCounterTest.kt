package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AiSeatDto
import com.taldro.app.api.generated.models.AllowanceDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * What stands where the taste counter stood (web plan, Task 9; plans plan, decided question 9): the web's
 * `aiCounter`, case for case, so a person meets the same line beside **Draft from photo** on both clients.
 */
class AiCounterTest {
    private fun allowance(
        remaining: Long?,
        resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
        pooled: Boolean = true,
    ) = AllowanceDto(
        periodEnd = at("2026-11-14T12:00:00Z"),
        periodStart = at("2026-10-14T12:00:00Z"),
        pooled = pooled,
        granted = 2400,
        remaining = remaining,
        resetsAt = resetsAt,
        rolledOver = 300,
    )

    private fun onPlan(
        plan: PlanName = PlanName.TEAMS,
        allowance: AllowanceDto? = null,
        seat: AiSeatDto? = null,
        access: AiAccess = AiAccess.TASTE,
    ) = MyAi(access = access, allowance = allowance, plan = plan, planStatus = PlanStatus.ACTIVE, seat = seat)

    /** On Free nothing changes: the taste counter is slice 1's, character for character. */
    @Test
    fun keeps_the_taste_counter_exactly_as_it_was() {
        assertEquals(
            AiCounter("3 free AI actions left", exhausted = false),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 3), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCounter("0 free AI actions left", exhausted = true),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 0), AiWhere.INVENTORY, NOW),
        )
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(MyAi(access = AiAccess.ALL), AiWhere.ACCOUNT, NOW))
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(null, AiWhere.ACCOUNT, NOW))
    }

    /**
     * A plan's allowance stands where the taste counter stood, and at zero it says when more arrive instead of a
     * zero (spec, *Clients*). Unbounded is no counter at all.
     * Mutation: `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left until 14 Nov".
     */
    @Test
    fun counts_a_plan_s_allowance_and_says_when_more_arrive_instead_of_a_zero() {
        assertEquals(
            AiCounter("1 741 AI actions left until 14 Nov", exhausted = false),
            AiCopy.aiCounter(onPlan(allowance = allowance(1741)), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCounter("No AI actions left until 14 Nov", exhausted = true),
            AiCopy.aiCounter(onPlan(allowance = allowance(0)), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCopy.NO_COUNTER,
            AiCopy.aiCounter(onPlan(plan = PlanName.ENTERPRISE, allowance = allowance(null)), AiWhere.INVENTORY, NOW),
        )
    }

    /**
     * **MUST-RUN mutation MC3.** A lapsed plan answers `plan_expired`, not the taste (API decided question 24), so
     * the counter says the plan lapsed rather than offering an action the API would refuse.
     * Mutation: delete the `LAPSED` branch of `aiCounter` -> this body has no seat, no allowance, plan `FREE` and
     * no taste, so it falls through to `NO_COUNTER` and the first assertion fails. Nothing else returns
     * `AI_LAPSED`.
     */
    @Test
    fun says_the_plan_lapsed_rather_than_counting_a_taste_the_next_action_would_refuse() {
        val lapsed = MyAi(access = AiAccess.TASTE, plan = PlanName.FREE, planStatus = PlanStatus.LAPSED)
        assertEquals(AiCounter(PlanCopy.AI_LAPSED, exhausted = true), AiCopy.aiCounter(lapsed, AiWhere.INVENTORY, NOW))
        assertEquals(PlanCopy.AI_LAPSED_ACCOUNT, AiCopy.aiCounter(lapsed, AiWhere.ACCOUNT, NOW).text)
    }

    @Test
    fun says_a_home_seat_is_taken_by_others_and_that_a_plan_without_ai_has_none() {
        val home = allowance(80, resetsAt = null, pooled = false)
        assertEquals(
            AiCounter(PlanCopy.AI_SEATS_TAKEN, exhausted = true),
            AiCopy.aiCounter(
                onPlan(PlanName.HOME, home, AiSeatDto(held = false, of = 2, used = 2)),
                AiWhere.INVENTORY,
                NOW,
            ),
        )
        assertEquals(
            "80 AI actions left",
            AiCopy
                .aiCounter(
                    onPlan(PlanName.HOME, home, AiSeatDto(held = true, of = 2, used = 2)),
                    AiWhere.INVENTORY,
                    NOW,
                ).text,
        )
        assertEquals(
            AiCounter(PlanCopy.AI_NOT_INCLUDED, exhausted = true),
            AiCopy.aiCounter(onPlan(), AiWhere.INVENTORY, NOW),
        )
        assertEquals(PlanCopy.AI_NOT_INCLUDED_ACCOUNT, AiCopy.aiCounter(onPlan(), AiWhere.ACCOUNT, NOW).text)
        // Under `all` nothing is counted and AI works: there is nothing to say.
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(onPlan(access = AiAccess.ALL), AiWhere.INVENTORY, NOW))
    }

    /**
     * Both notices read the plan's reasons before their own two. A draft is a create, so the item limit can
     * refuse one too.
     * Mutation: drop `PlanCopy.planRefusalLine(error, PlanContext.AI) ?:` from `noticeForAsk` -> the first
     * assertion reads "No answer this time".
     */
    @Test
    fun the_two_notices_word_the_plan_s_refusals() {
        fun refused(
            reason: PlanReason,
            limit: Long? = null,
            used: Long? = null,
        ) = TaldroError.PlanRefused(PlanRefusal(reason, limit = limit, used = used), 403, "x", "r")
        assertEquals(PlanCopy.AI_NOT_INCLUDED, AiCopy.noticeForAsk(refused(PlanReason.NO_AI)))
        assertEquals(PlanCopy.AI_SEATS_TAKEN, AiCopy.noticeFor(refused(PlanReason.SEATS_USED)))
        assertEquals("No AI actions left on this plan", AiCopy.noticeForAsk(refused(PlanReason.ALLOWANCE_USED)))
        assertEquals(
            PlanCopy.itemsFullRefused(2000),
            AiCopy.noticeFor(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000)),
        )
        assertEquals(
            AiCopy.EXHAUSTED,
            AiCopy.noticeFor(TaldroError.Forbidden(403, "x", "r", reason = AiCopy.REASON_ALLOWANCE_USED)),
        )
    }
}
