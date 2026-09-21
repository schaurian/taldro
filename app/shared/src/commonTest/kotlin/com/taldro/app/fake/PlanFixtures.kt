package com.taldro.app.fake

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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.time.Instant

// --- Plans and capacity (#186) ---

/** The spec's example key id, and a second one for "the account holds two keys". Never a key. */
const val KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H8J"
const val HOME_KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H9K"

/**
 * A plan key's SHAPE and nothing more: the payload decodes to `{"jti":"app-test"}` and the "signature" is the
 * words "not-a-real-signature". A fixture that looked like a real key is a fixture somebody eventually pastes
 * somewhere -- the reason `createdTokenBody` says EXAMPLE_ONLY.
 */
const val PLAN_KEY: String = "taldro-plan-v1.eyJqdGkiOiJhcHAtdGVzdCJ9.bm90LWEtcmVhbC1zaWduYXR1cmU"

/** Every pure test's clock. Noon UTC, so `formatDate` prints the same day in every zone from UTC-11 to UTC+11. */
val NOW: Instant = Instant.parse("2026-10-20T12:00:00Z")

fun at(iso: String): Instant = Instant.parse(iso)

/** Free, nothing held, on a server that redeems keys: what every account has until it pastes one. */
fun freePlan(): PlanDto =
    PlanDto(
        held = emptyList(),
        items = ItemsDto(limit = 2000, readOnly = false, used = 1204),
        plan = PlanName.FREE,
        redeemable = true,
        source = PlanSource.NONE,
        status = PlanStatus.NONE,
    )

fun heldPlan(
    keyId: String = KEY_ID,
    plan: PlanName = PlanName.TEAMS,
    licensee: String = "Acme GmbH",
    status: PlanStatus = PlanStatus.ACTIVE,
    expiresAt: Instant = at("2027-10-01T12:00:00Z"),
): HeldPlanDto = HeldPlanDto(expiresAt = expiresAt, keyId = keyId, licensee = licensee, plan = plan, status = status)

/** The spec's own example: 2 400 this month, 300 carried over, 1 741 left, the next grant on 14 Nov. */
@Suppress("LongParameterList") // One default per field a case varies; a builder would be the same list, renamed.
fun planAi(
    pooled: Boolean = true,
    period: BillingPeriod = BillingPeriod.MONTH,
    remaining: Long? = 1741,
    resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
    granted: Long? = 2400,
    rolledOver: Long? = 300,
): PlanAiDto =
    PlanAiDto(
        perSeat = 300,
        period = period,
        periodEnd = at("2026-11-14T12:00:00Z"),
        periodStart = at("2026-10-14T12:00:00Z"),
        pooled = pooled,
        granted = granted,
        remaining = remaining,
        resetsAt = resetsAt,
        rolledOver = rolledOver,
    )

/** The spec's `GET /me/plan` example: a Teams key this account redeemed, in force. */
fun teamsPlan(): PlanDto =
    PlanDto(
        held = listOf(heldPlan()),
        items = ItemsDto(limit = 20000, readOnly = false, used = 18432),
        plan = PlanName.TEAMS,
        redeemable = true,
        source = PlanSource.ACCOUNT,
        status = PlanStatus.ACTIVE,
        ai = planAi(),
        expiresAt = at("2027-10-01T12:00:00Z"),
        graceUntil = at("2027-10-15T12:00:00Z"),
        keyId = KEY_ID,
        licensee = "Acme GmbH",
        seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 6),
        startsAt = at("2026-10-01T12:00:00Z"),
    )

/** The same key after its term: Free WITH whose plan it was (API Task 12), the key still listed. */
fun lapsedPlan(): PlanDto =
    freePlan().copy(
        status = PlanStatus.LAPSED,
        source = PlanSource.ACCOUNT,
        licensee = "Acme GmbH",
        startsAt = at("2025-10-01T12:00:00Z"),
        expiresAt = at("2026-10-01T12:00:00Z"),
        graceUntil = at("2026-10-15T12:00:00Z"),
        keyId = KEY_ID,
        held = listOf(heldPlan(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z"))),
    )

private val planJson = Json { explicitNulls = false }

/**
 * The body the fake server answers with: the DTO through the GENERATED serializer, so what the client decodes
 * in a test is what it would decode from the API, and a fixture can never drift from the contract's shape.
 */
fun PlanDto.body(): JsonElement = planJson.encodeToJsonElement(PlanDto.serializer(), this)

/** `details` of a plan refusal on an existing route: the reason and whichever numbers it carries. */
fun planRefusalDetails(
    reason: String,
    vararg numbers: Pair<String, Long>,
): JsonObject =
    buildJsonObject {
        put("reason", JsonPrimitive(reason))
        numbers.forEach { (name, value) -> put(name, JsonPrimitive(value)) }
    }
