package com.taldro.app.android

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.api.generated.models.PlanAiDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanSource
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.api.generated.models.SeatsDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCalls
import com.taldro.app.plan.PlanKey
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The instrumented tests' plans, the same states and numbers as `commonTest`'s `fake/PlanFixtures.kt` (which an
 * instrumented test cannot reach). Fixed instants at noon UTC and a fixed [NOW], so every date on screen is
 * the one the assertion names.
 */
@OptIn(ExperimentalTime::class)
object PlanSamples {
    const val KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H8J"
    const val HOME_KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H9K"

    /** A plan key's SHAPE only: `{"jti":"app-test"}` and the words "not-a-real-signature". */
    const val PLAN_KEY: String = "taldro-plan-v1.eyJqdGkiOiJhcHAtdGVzdCJ9.bm90LWEtcmVhbC1zaWduYXR1cmU"

    val NOW: Instant = Instant.parse("2026-10-20T12:00:00Z")

    fun at(iso: String): Instant = Instant.parse(iso)

    fun held(
        keyId: String = KEY_ID,
        plan: PlanName = PlanName.TEAMS,
        licensee: String = "Acme GmbH",
        status: PlanStatus = PlanStatus.ACTIVE,
        expiresAt: Instant = at("2027-10-01T12:00:00Z"),
    ): HeldPlanDto =
        HeldPlanDto(expiresAt = expiresAt, keyId = keyId, licensee = licensee, plan = plan, status = status)

    fun ai(
        remaining: Long? = 1741,
        pooled: Boolean = true,
        period: BillingPeriod = BillingPeriod.MONTH,
        resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
    ): PlanAiDto =
        PlanAiDto(
            perSeat = 300,
            period = period,
            periodEnd = at("2026-11-14T12:00:00Z"),
            periodStart = at("2026-10-14T12:00:00Z"),
            pooled = pooled,
            granted = if (remaining == null) null else 2400,
            remaining = remaining,
            resetsAt = resetsAt,
            rolledOver = if (remaining == null) null else 300,
        )

    fun free(): PlanDto =
        PlanDto(
            held = emptyList(),
            items = ItemsDto(limit = 2000, readOnly = false, used = 1204),
            plan = PlanName.FREE,
            redeemable = true,
            source = PlanSource.NONE,
            status = PlanStatus.NONE,
        )

    fun teams(): PlanDto =
        PlanDto(
            held = listOf(held()),
            items = ItemsDto(limit = 20000, readOnly = false, used = 18432),
            plan = PlanName.TEAMS,
            redeemable = true,
            source = PlanSource.ACCOUNT,
            status = PlanStatus.ACTIVE,
            ai = ai(),
            expiresAt = at("2027-10-01T12:00:00Z"),
            graceUntil = at("2027-10-15T12:00:00Z"),
            keyId = KEY_ID,
            licensee = "Acme GmbH",
            seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 6),
            startsAt = at("2026-10-01T12:00:00Z"),
        )

    fun grace(): PlanDto =
        teams().copy(
            status = PlanStatus.GRACE,
            expiresAt = at("2026-10-01T12:00:00Z"),
            graceUntil = at("2026-10-15T12:00:00Z"),
            ai = ai(resetsAt = null),
            held = listOf(held(status = PlanStatus.GRACE, expiresAt = at("2026-10-01T12:00:00Z"))),
        )

    fun lapsed(): PlanDto =
        free().copy(
            status = PlanStatus.LAPSED,
            source = PlanSource.ACCOUNT,
            licensee = "Acme GmbH",
            startsAt = at("2025-10-01T12:00:00Z"),
            expiresAt = at("2026-10-01T12:00:00Z"),
            graceUntil = at("2026-10-15T12:00:00Z"),
            keyId = KEY_ID,
            held = listOf(held(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z"))),
        )

    fun over(): PlanDto = teams().copy(items = ItemsDto(limit = 20000, readOnly = true, used = 20412))

    fun instance(): PlanDto =
        teams().copy(source = PlanSource.INSTANCE, redeemable = false, held = emptyList(), keyId = null)
}

/** Answers of its own, no server: an instrumented test cannot reach `commonTest`'s fake. Records what was asked. */
class FakePlanCalls(
    private val plan: PlanDto = PlanSamples.free(),
    private val redeemAnswer: ApiResult<PlanDto> =
        ApiResult.Err(TaldroError.Conflict("plan_key_claimed", 409, "claimed", "r1")),
    private val releaseAnswer: ApiResult<Unit> = ApiResult.Ok(Unit, null),
) : PlanCalls {
    val redeemed = mutableListOf<String>()
    val released = mutableListOf<String>()

    override suspend fun plan(): ApiResult<PlanDto> = ApiResult.Ok(plan, null)

    override suspend fun redeem(key: PlanKey): ApiResult<PlanDto> {
        redeemed += key.reveal()
        return redeemAnswer
    }

    override suspend fun release(keyId: String): ApiResult<Unit> {
        released += keyId
        return releaseAnswer
    }
}
