package com.taldro.app.net

import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.plan.PlanCopy

/** One failing field of a 422 `validation_failed`; `field` is what `<screen>.fieldError.<field>` is keyed by. */
data class FieldError(
    val field: String,
    val message: String,
)

/**
 * Every error the app can see (spec 6.7). `code` is the API `code`, or `network` / `timeout` / `overflow` for the
 * client-side ones, and is what every `*.errorCode` node renders, so flows assert on codes and never on copy.
 */
sealed interface TaldroError {
    val status: Int?
    val message: String
    val requestId: String?
    val code: String

    data class Unauthorized(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unauthorized"
    }

    data class InvalidCredentials(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invalid_credentials"
    }

    data class Forbidden(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`. Three of the API's 403s share the `forbidden` code and differ only here
         * (`api/src/error.rs`): `registration_closed` when an invite-only server refuses a registration with no
         * code, `session_required` when an API token tries to mint a token, `token_read_only` when a read-only
         * token attempts anything but GET or HEAD. The first is the one 403 in this app a person can act on.
         * Last, with a default, so every existing positional construction still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "forbidden"
    }

    data class NotFound(
        val resource: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`, which one 404 in the API carries: a scoped lookup of a RETIRED number answers
         * `{ "resource": "tag", "reason": "retired" }` (API section 9). It is the only way a client can tell
         * "nothing here has ever held this" from "an item held it as its number and was deleted", and the
         * second is a fact about the inventory's own history that the reader who cannot find the box needs.
         * Last, with a default, so every existing positional construction still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "not_found"
    }

    data class Timeout(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "timeout"
    }

    data class EmailTaken(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "email_taken"
    }

    data class TagTaken(
        val tag: String,
        val itemId: String,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "tag_taken"
    }

    /**
     * 409 `number_retired`: the string belonged to an item that was purged, and this inventory retires the
     * numbers of deleted items. [tag] is `details.tag` — the string itself, which the message quotes back.
     * Distinct from [TagTaken] because there is no holder to name and no item to open: nothing holds it.
     */
    data class NumberRetired(
        val tag: String,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "number_retired"
    }

    /** 409 `numbers_exhausted`: the inventory numbers automatically and has nothing left up to `999-999`. */
    data class NumbersExhausted(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "numbers_exhausted"
    }

    data class Cycle(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "cycle"
    }

    data class LastOwner(
        val inventoryIds: List<String>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "last_owner"
    }

    data class NotTrashed(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "not_trashed"
    }

    data class InviteExpired(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invite_expired"
    }

    /**
     * `410 gone`: a mail link that expired (`token_expired`) or was already used (`token_used`). No surface in
     * the Android app can receive this -- the three mails link to the web (`api/src/mail/link.rs`) and this app
     * claims no app-link path for `/verify` or `/reset`. It is named anyway, because an unmapped code becomes
     * [Server], whose `code` is the word "server", and that is what every `*.errorCode` node would render.
     */
    data class Gone(
        val reason: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "gone"
    }

    /** `409 token_name_taken`: the account already has an API token with this name (names are unique per user). */
    data class TokenNameTaken(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "token_name_taken"
    }

    data class PayloadTooLarge(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "payload_too_large"
    }

    data class UnsupportedMedia(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unsupported_media_type"
    }

    data class Validation(
        val fields: List<FieldError>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "validation_failed"
    }

    data class BadRequest(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`, which the plans contract gives one 400: `plan_key_malformed` (#186), the only thing
         * that tells a pasted string that is not a plan key from any other malformed request. Last, with a
         * default, so every existing positional construction still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "bad_request"
    }

    /**
     * `409 conflict` (#186): a good plan key that cannot be redeemed HERE -- claimed by another account
     * (`plan_key_claimed`), older than the key this account already holds for the same customer
     * (`plan_key_superseded`), or on a server whose plan its operator sets (`plan_instance_key`). The API's
     * first GENERIC 409; its other 409s are specific codes with variants of their own above. No status is mapped
     * to it: a 409 without the envelope is an ingress, not the API (plans plan, decided question 7).
     */
    data class Conflict(
        val reason: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "conflict"
    }

    /**
     * `403 forbidden` with one of the plan's five reasons (#186), on a route that existed before plans: an item
     * write over the limit, an invite with no seat left, an AI action with nothing left to spend.
     *
     * Its own variant and NOT a [Forbidden], on purpose. Three screens map every `Forbidden` to a sentence of
     * their own -- "You can only view this inventory" on Trash and Settings, "Only an owner can do that" on
     * Members -- and every one of those sentences is false for a plan refusal. A separate variant cannot fall
     * into those arms; it falls through to `message`, which is where the plan's words are. The API's own words
     * stay on [apiMessage] and are shown nowhere. [code] is still the wire's `forbidden`, so every `*.errorCode`
     * node and every flow go on asserting what the API said.
     *
     * [message] is `PlanCopy.refusalSentence` with no screen context: the one place the `net` package reads a
     * copy object, on purpose -- it is what makes a write surface added later speak the plan's words without
     * knowing plans exist (plans plan, decided question 6).
     */
    data class PlanRefused(
        val refusal: PlanRefusal,
        override val status: Int?,
        val apiMessage: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "forbidden"
        override val message: String get() = PlanCopy.refusalSentence(refusal)
    }

    /**
     * `429 rate_limited`: one export per inventory per 60 s (export design, "Cooldown"), and
     * `details.retry_after_seconds` says how long is left. Its own variant rather than a `Server`
     * 429, because it is not a fault and because the number is the whole content of the message --
     * a `*.errorCode` node rendering "server" here would tell the reader nothing they can act on.
     */
    data class RateLimited(
        val retryAfterSeconds: Long?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "rate_limited"
    }

    /** 500 `internal`, 501 `not_implemented`, 502 `bad_gateway`, 503 `unavailable`, and an unparsable body. */
    data class Server(
        override val status: Int,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason` on a 503. `unavailable` is two facts under one code: `email_disabled` -- this server
         * sends no mail, which is a sentence worth saying -- and the database or the password-hash budget being
         * at capacity, which is a wait. Only this field separates them. Defaulted and last so that every
         * `is TaldroError.Server` branch in the app keeps matching exactly what it matched before.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String
            get() =
                when (status) {
                    500 -> "internal"
                    // The AI routes answer 502 when the PROVIDER is down, which is a different fact from a
                    // taldro fault and a different one again from a busy server. Every `*.errorCode` node
                    // renders this string, and "server" there says nothing a flow or a bug report can use.
                    // Every route of a contract PR answers this until its implementation lands, and a client
                    // that rendered the word "server" for it would be reporting a fault where the API is
                    // saying "not yet".
                    501 -> "not_implemented"
                    502 -> "bad_gateway"
                    503 -> "unavailable"
                    else -> "server"
                }
    }

    /**
     * `409 proposal_stale` (#460): something an AI proposal names changed since the ask, so nothing was written.
     * [proposal] is `details.proposal`, the server's fresh view of it, which the card draws in place of the old
     * one -- null only when the body did not carry a readable one.
     */
    data class ProposalStale(
        val proposal: ProposalView?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "proposal_stale"
    }

    /** `409 proposal_closed` (#460): the proposal is confirmed, cancelled or expired, or the undo is past. */
    data class ProposalClosed(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "proposal_closed"
    }

    data class Network(
        val cause: Throwable,
    ) : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = cause.message ?: "No connection"
        override val requestId: String? get() = null
        override val code: String get() = "network"
    }

    /**
     * Client only: the server (or a local pre-check) answered a write with a REFUSAL rather than an error —
     * the tag is taken, the box is inside the thing, the member may only look. It is not retryable and it is
     * not a fault; it is the answer, and the sheet has to be able to show it (`sheetBannerError`).
     */
    data class Refused(
        override val message: String,
    ) : TaldroError {
        override val status: Int? get() = null
        override val requestId: String? get() = null
        override val code: String get() = "refused"
    }

    /** Client only: the scan channel was full (spec 5.6). */
    data object Overflow : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = "Too many scans at once"
        override val requestId: String? get() = null
        override val code: String get() = "overflow"
    }
}
