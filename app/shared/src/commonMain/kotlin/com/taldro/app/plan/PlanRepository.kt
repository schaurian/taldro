package com.taldro.app.plan

import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.RedeemRequest
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient

/**
 * The three calls of the plans contract (#186). An interface so that an instrumented test can drive the REAL
 * plan screen with answers of its own, without a server: `PlanKeyNotKeptTest` needs the stateful screen, and
 * the fake server lives in `commonTest`, where an instrumented test cannot reach it.
 */
interface PlanCalls {
    /** `GET /me/plan`: the plan this account is under, and every key it holds. */
    suspend fun plan(): ApiResult<PlanDto>

    /** `POST /me/plan/redeem`: the account's plan AFTER redeeming -- its strongest key, not necessarily this one. */
    suspend fun redeem(key: PlanKey): ApiResult<PlanDto>

    /** `DELETE /me/plan?key_id=`: always names the key (web plan, decided question 10). */
    suspend fun release(keyId: String): ApiResult<Unit>
}

/**
 * Over the generated `PlanApi`. It caches nothing: a plan is one small authenticated read, and a cached plan is
 * a plan that can disagree with the key just redeemed (plans plan, decided question 13).
 */
class PlanRepository(
    private val client: TaldroClient,
) : PlanCalls {
    override suspend fun plan(): ApiResult<PlanDto> = client.call { plan.getPlan() }

    /** The key travels here and nowhere else: in the body of one POST, never in a query, a path or a log line. */
    override suspend fun redeem(key: PlanKey): ApiResult<PlanDto> =
        client.call { plan.redeemPlan(RedeemRequest(key = normalizeKey(key.reveal()))) }

    /**
     * Without `key_id` the API releases "the one `GET /me/plan` shows", which is the STRONGEST key; a person
     * with a Teams and a Home key who removes the Home one must never lose Teams.
     */
    override suspend fun release(keyId: String): ApiResult<Unit> = client.call { plan.releasePlan(keyId = keyId) }
}
