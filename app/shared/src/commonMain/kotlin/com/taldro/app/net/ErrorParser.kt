package com.taldro.app.net

import com.taldro.app.api.generated.models.ProposalView
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.ceil
import kotlin.time.Instant

/**
 * The `{ "error": { code, message, details, request_id } }` envelope of API section 8 turned into a `TaldroError`
 * (spec 6.7). An unparsable body is `Server(status)`; a timeout anywhere in the cause chain is `Timeout`; anything
 * else thrown by the engine is `Network`. `call {}` and `raw {}` rethrow `CancellationException` before they get here.
 */
object ErrorParser {
    /** The `details.resource` value `api/openapi.json` enumerates for an inventory; read in this task (spec 6.8). */
    const val RESOURCE_INVENTORY: String = "inventory"

    /** `422 receipt_no_text` (#377), carried as [TaldroError.Server.reason]. */
    const val RECEIPT_NO_TEXT: String = "receipt_no_text"

    private const val GENERIC = "Something went wrong"
    private const val TIMED_OUT = "The server took too long"
    private const val MAX_CAUSE_DEPTH = 8

    private val reader =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    @Suppress("CyclomaticComplexMethod")
    fun parse(
        status: Int,
        body: String?,
        requestId: String?,
    ): TaldroError {
        val envelope =
            body
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { reader.parseToJsonElement(it) }.getOrNull() }
                ?.let { it as? JsonObject }
                ?.get("error") as? JsonObject
        val code = envelope?.string("code") ?: return TaldroError.Server(status, GENERIC, requestId)
        val message = envelope.string("message") ?: code
        val id = envelope.string("request_id") ?: requestId
        val details = envelope["details"]
        return when (code) {
            "unauthorized" -> TaldroError.Unauthorized(status, message, id)
            "invalid_credentials" -> TaldroError.InvalidCredentials(status, message, id)
            // A plan refusal is its own variant (#186): see `TaldroError.PlanRefused` for why it must not be a
            // `Forbidden`. Every other 403 -- the key refusals of `POST /me/plan/redeem` included -- is unchanged.
            "forbidden" ->
                planRefusal(details)?.let { TaldroError.PlanRefused(it, status, message, id) }
                    ?: TaldroError.Forbidden(status, message, id, reason = details.string("reason"))
            // The API's first generic 409 (#186). No status maps here: a 409 without the envelope is not the API.
            "conflict" -> TaldroError.Conflict(details.string("reason"), status, message, id)
            "not_found" ->
                TaldroError.NotFound(
                    resource = details.string("resource"),
                    status = status,
                    message = message,
                    requestId = id,
                    reason = details.string("reason"),
                )
            "timeout" -> TaldroError.Timeout(status, message, id)
            "email_taken" -> TaldroError.EmailTaken(status, message, id)
            "tag_taken" ->
                TaldroError.TagTaken(
                    tag = details.string("tag").orEmpty(),
                    itemId = details.string("item_id").orEmpty(),
                    status = status,
                    message = message,
                    requestId = id,
                )
            // The number half of the tags' namespace (API section 9). `number_retired` carries `details.tag`
            // and no holder — nothing holds a retired string — so it cannot be folded into `tag_taken`, whose
            // whole value is naming the item that has it.
            "number_retired" -> TaldroError.NumberRetired(details.string("tag").orEmpty(), status, message, id)
            "numbers_exhausted" -> TaldroError.NumbersExhausted(status, message, id)
            "cycle" -> TaldroError.Cycle(status, message, id)
            "last_owner" -> TaldroError.LastOwner(details.strings("inventory_ids"), status, message, id)
            "not_trashed" -> TaldroError.NotTrashed(status, message, id)
            "invite_expired" -> TaldroError.InviteExpired(status, message, id)
            "payload_too_large" -> TaldroError.PayloadTooLarge(status, message, id)
            "unsupported_media_type" -> TaldroError.UnsupportedMedia(status, message, id)
            "validation_failed" -> TaldroError.Validation(details.fieldErrors(), status, message, id)
            "bad_request" -> TaldroError.BadRequest(status, message, id, reason = details.string("reason"))
            "rate_limited" ->
                TaldroError.RateLimited(details.secondsUp("retry_after_seconds"), status, message, id)
            "gone" -> TaldroError.Gone(details.string("reason"), status, message, id)
            "token_name_taken" -> TaldroError.TokenNameTaken(status, message, id)
            "proposal_stale" -> TaldroError.ProposalStale(details.proposal(), status, message, id)
            "proposal_closed" -> TaldroError.ProposalClosed(status, message, id)
            "unavailable" -> TaldroError.Server(status, message, id, reason = details.string("reason"))
            // #377: a PDF without a text layer (422). A `Server` with its own reason, so the receipt screen can
            // say "photograph it" and every other screen keeps the API's sentence.
            "receipt_no_text" -> TaldroError.Server(status, message, id, reason = RECEIPT_NO_TEXT)
            else -> TaldroError.Server(status, message, id)
        }
    }

    fun fromThrowable(t: Throwable): TaldroError =
        if (t.isTimeout()) TaldroError.Timeout(null, t.message ?: TIMED_OUT, null) else TaldroError.Network(t)

    /** The plan's five reasons and their numbers (#186); null for every other 403, which stays a `Forbidden`. */
    private fun planRefusal(details: JsonElement?): PlanRefusal? {
        val reason = PlanReason.fromWire(details.string("reason")) ?: return null
        return PlanRefusal(
            reason = reason,
            limit = details.long("limit"),
            used = details.long("used"),
            adding = details.long("adding"),
            seats = details.long("seats"),
            resetsAt = details.instant("resets_at"),
            expiredAt = details.instant("expired_at"),
        )
    }

    /** `details.proposal` of a `409 proposal_stale`, or null when it is missing or unreadable. */
    private fun JsonElement?.proposal(): ProposalView? =
        (this as? JsonObject)?.get("proposal")?.let {
            runCatching { reader.decodeFromJsonElement(ProposalView.serializer(), it) }.getOrNull()
        }

    /** RFC 3339 or null. A date the client cannot read is a sentence without a date, never a crash. */
    private fun JsonElement?.instant(name: String): Instant? =
        string(name)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    private fun Throwable.isTimeout(): Boolean {
        var cause: Throwable? = this
        var depth = 0
        while (cause != null && depth < MAX_CAUSE_DEPTH) {
            if (cause is HttpRequestTimeoutException ||
                cause is SocketTimeoutException ||
                cause is ConnectTimeoutException
            ) {
                return true
            }
            cause = cause.cause
            depth += 1
        }
        return false
    }

    private fun JsonElement?.string(name: String): String? =
        ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.long(name: String): Long? =
        ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    /**
     * A wait in whole seconds, rounded UP, as the web's `retryAfterSeconds` rounds it (`Math.ceil`). The API sends
     * whole seconds today; read as a whole number, a fractional 0.4 would be no number at all, and every line
     * built on it ("Try again in 1 second" on the web) would read "Try again shortly" here (#186).
     */
    private fun JsonElement?.secondsUp(name: String): Long? =
        ((this as? JsonObject)?.get(name) as? JsonPrimitive)
            ?.contentOrNull
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() }
            ?.let { ceil(it).toLong() }

    private fun JsonElement?.strings(name: String): List<String> =
        ((this as? JsonObject)?.get(name) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()

    private fun JsonElement?.fieldErrors(): List<FieldError> =
        (this as? JsonArray)
            ?.mapNotNull { entry ->
                val field = entry.string("field") ?: return@mapNotNull null
                FieldError(field, entry.string("message").orEmpty())
            }.orEmpty()
}
