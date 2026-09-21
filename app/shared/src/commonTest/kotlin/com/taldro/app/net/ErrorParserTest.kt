package com.taldro.app.net

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

private fun envelope(
    code: String,
    message: String,
    details: String = "null",
): String = """{"error":{"code":"$code","message":"$message","details":$details,"request_id":"req-1"}}"""

class ErrorParserTest {
    @Test
    fun the_two_401_codes_are_different_errors() {
        val expired = ErrorParser.parse(401, envelope("unauthorized", "Token is gone"), null)
        assertIs<TaldroError.Unauthorized>(expired)
        assertEquals("Token is gone", expired.message)
        assertEquals("req-1", expired.requestId)
        assertIs<TaldroError.InvalidCredentials>(
            ErrorParser.parse(401, envelope("invalid_credentials", "Email or password is wrong"), null),
        )
    }

    @Test
    fun not_found_carries_the_resource_details_names() {
        val gone = ErrorParser.parse(404, envelope("not_found", "no", """{"resource":"inventory"}"""), null)
        assertIs<TaldroError.NotFound>(gone)
        assertEquals(ErrorParser.RESOURCE_INVENTORY, gone.resource)
        val item = ErrorParser.parse(404, envelope("not_found", "no", """{"resource":"item"}"""), null)
        assertEquals("item", assertIs<TaldroError.NotFound>(item).resource)
        assertNull(assertIs<TaldroError.NotFound>(ErrorParser.parse(404, envelope("not_found", "no"), null)).resource)
    }

    @Test
    fun tag_taken_carries_the_tag_and_the_item_holding_it() {
        val details = """{"tag":"04a1b2c3d4e5f6","item_id":"01930000-0000-7000-8000-000000000001"}"""
        val taken = ErrorParser.parse(409, envelope("tag_taken", "Already on Drill", details), null)
        assertIs<TaldroError.TagTaken>(taken)
        assertEquals("04a1b2c3d4e5f6", taken.tag)
        assertEquals("01930000-0000-7000-8000-000000000001", taken.itemId)
    }

    @Test
    fun last_owner_carries_every_inventory_id() {
        val details = """{"inventory_ids":["inv-1","inv-2"]}"""
        val last = ErrorParser.parse(409, envelope("last_owner", "Make someone else an owner", details), null)
        assertEquals(listOf("inv-1", "inv-2"), assertIs<TaldroError.LastOwner>(last).inventoryIds)
    }

    @Test
    fun validation_failed_carries_every_failing_field() {
        val details = """[{"field":"email","message":"is not an email"},{"field":"password","message":"too short"}]"""
        val invalid = ErrorParser.parse(422, envelope("validation_failed", "Check the form", details), null)
        assertEquals(
            listOf(FieldError("email", "is not an email"), FieldError("password", "too short")),
            assertIs<TaldroError.Validation>(invalid).fields,
        )
    }

    @Test
    fun every_remaining_code_of_api_section_11_maps_to_its_case() {
        assertIs<TaldroError.BadRequest>(ErrorParser.parse(400, envelope("bad_request", "Malformed JSON"), null))
        assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "View only"), null))
        assertIs<TaldroError.Timeout>(ErrorParser.parse(408, envelope("timeout", "Too slow"), null))
        assertIs<TaldroError.EmailTaken>(ErrorParser.parse(409, envelope("email_taken", "Taken"), null))
        assertIs<TaldroError.Cycle>(ErrorParser.parse(409, envelope("cycle", "That contains this"), null))
        assertIs<TaldroError.NotTrashed>(ErrorParser.parse(409, envelope("not_trashed", "It is live"), null))
        assertIs<TaldroError.InviteExpired>(ErrorParser.parse(410, envelope("invite_expired", "Used up"), null))
        assertIs<TaldroError.PayloadTooLarge>(ErrorParser.parse(413, envelope("payload_too_large", "Big"), null))
        assertIs<TaldroError.UnsupportedMedia>(
            ErrorParser.parse(415, envelope("unsupported_media_type", "Not an image"), null),
        )
        assertIs<TaldroError.Server>(ErrorParser.parse(500, envelope("internal", "Sorry"), null))
        assertIs<TaldroError.Server>(ErrorParser.parse(503, envelope("unavailable", "Not ready"), null))
    }

    @Test
    fun the_code_property_is_what_the_errorCode_nodes_render() {
        val codes =
            listOf(
                "bad_request" to 400,
                "unauthorized" to 401,
                "invalid_credentials" to 401,
                "forbidden" to 403,
                "not_found" to 404,
                "timeout" to 408,
                "email_taken" to 409,
                "cycle" to 409,
                "not_trashed" to 409,
                "invite_expired" to 410,
                "payload_too_large" to 413,
                "unsupported_media_type" to 415,
                "validation_failed" to 422,
                "rate_limited" to 429,
                "internal" to 500,
                "unavailable" to 503,
            )
        for ((code, status) in codes) {
            assertEquals(code, ErrorParser.parse(status, envelope(code, code), null).code, code)
        }
        assertEquals("network", TaldroError.Network(IllegalStateException("no route")).code)
        assertEquals("overflow", TaldroError.Overflow.code)
    }

    /**
     * The export's cooldown (export design): the wait is in the envelope, and a client that renders
     * "server" instead has thrown away the only thing the reader can act on.
     */
    @Test
    fun a_rate_limited_429_keeps_the_seconds_it_was_told_to_wait() {
        val limited =
            ErrorParser.parse(
                429,
                envelope("rate_limited", "try again in 41s", """{"retry_after_seconds":41}"""),
                null,
            )
        assertIs<TaldroError.RateLimited>(limited)
        assertEquals(41L, limited.retryAfterSeconds)
        assertEquals("rate_limited", limited.code)
    }

    @Test
    fun an_unknown_code_is_a_server_error_keeping_its_status() {
        val unknown = ErrorParser.parse(418, envelope("teapot", "I am a teapot"), null)
        assertIs<TaldroError.Server>(unknown)
        assertEquals(418, unknown.status)
        assertEquals("I am a teapot", unknown.message)
        assertEquals("server", unknown.code)
    }

    @Test
    fun an_unparsable_body_is_a_server_error_with_the_status() {
        for (body in listOf(null, "", "<html>502 Bad Gateway</html>", """{"oops":true}""")) {
            val error = ErrorParser.parse(502, body, "req-h")
            assertIs<TaldroError.Server>(error)
            assertEquals(502, error.status)
            assertEquals("req-h", error.requestId)
        }
    }

    @Test
    fun the_request_id_falls_back_to_the_header() {
        val withoutId = """{"error":{"code":"forbidden","message":"no","details":null}}"""
        assertEquals("req-header", ErrorParser.parse(403, withoutId, "req-header").requestId)
        assertEquals("req-1", ErrorParser.parse(403, envelope("forbidden", "no"), "req-header").requestId)
    }

    @Test
    fun timeouts_map_to_timeout_and_everything_else_to_network() {
        assertIs<TaldroError.Timeout>(ErrorParser.fromThrowable(SocketTimeoutException("slow", null)))
        assertIs<TaldroError.Timeout>(ErrorParser.fromThrowable(ConnectTimeoutException("slow", null)))
        assertIs<TaldroError.Timeout>(
            ErrorParser.fromThrowable(IllegalStateException("wrapped", SocketTimeoutException("slow", null))),
        )
        val offline = ErrorParser.fromThrowable(IllegalStateException("no route to host"))
        assertIs<TaldroError.Network>(offline)
        assertEquals("network", offline.code)
        assertNull(offline.status)
    }

    @Test
    fun a_not_found_carries_the_reason_a_retired_number_s_lookup_gives() {
        val body =
            """
            {"error":{"code":"not_found","message":"Nothing here carries that",
             "details":{"resource":"tag","reason":"retired"},"request_id":"req-9"}}
            """.trimIndent()
        val error = ErrorParser.parse(404, body, null)
        val notFound = error as TaldroError.NotFound
        assertEquals("tag", notFound.resource)
        assertEquals("retired", notFound.reason, "without it, a retired number and an unused tag read the same")
    }

    @Test
    fun the_two_number_conflicts_are_their_own_errors() {
        val retired =
            ErrorParser.parse(
                409,
                envelope("number_retired", "gone", details = """{"tag":"000-042"}"""),
                null,
            )
        assertEquals(TaldroError.NumberRetired("000-042", 409, "gone", "req-1"), retired)
        assertEquals("number_retired", retired.code)

        val exhausted =
            ErrorParser.parse(
                409,
                envelope("numbers_exhausted", "all used"),
                null,
            )
        assertEquals("numbers_exhausted", exhausted.code)
        assertEquals(TaldroError.NumbersExhausted(409, "all used", "req-1"), exhausted)
    }

    /**
     * Three of the API's 403s differ only in `details.reason` (`api/src/error.rs`: `RegistrationClosed`,
     * `SessionRequired`, `TokenReadOnly` all answer `forbidden`). Without the field a client can say "you may
     * not" and nothing more, and "this server is invite-only" is the one 403 in this app a person can act on.
     * Mutation: drop `reason = details.string("reason")` from the `"forbidden"` arm -> the first
     * `assertEquals("registration_closed", ...)` fails.
     */
    @Test
    fun a_forbidden_keeps_the_reason_the_auth_routes_send() {
        val closed =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"registration_closed"}"""), null)
        assertIs<TaldroError.Forbidden>(closed)
        assertEquals("registration_closed", closed.reason)
        val session =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"session_required"}"""), null)
        assertEquals("session_required", assertIs<TaldroError.Forbidden>(session).reason)
        val readOnly =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"token_read_only"}"""), null)
        assertEquals("token_read_only", assertIs<TaldroError.Forbidden>(readOnly).reason)
        // The two the AI routes send. Both are ANSWERS rather than faults, and `details.reason` is the only
        // thing that tells them apart -- which makes them the one 403 in this app a person can act on.
        val used = ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"ai_allowance_used"}"""), null)
        assertEquals("ai_allowance_used", assertIs<TaldroError.Forbidden>(used).reason)
        val unverified =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"email_unverified"}"""), null)
        assertEquals("email_unverified", assertIs<TaldroError.Forbidden>(unverified).reason)
        assertNull(assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "no"), null)).reason)
    }

    /**
     * 502 is the PROVIDER being down, and every `*.errorCode` node in the app renders `TaldroError.code`.
     * "server" there says nothing at all; "bad_gateway" is the API's own code for it and is what a flow and
     * a bug report can be written against.
     * Mutation: remove the `502 -> "bad_gateway"` arm -> `assertEquals("bad_gateway", ...)` reads "server".
     */
    @Test
    fun a_502_is_named_bad_gateway() {
        val gateway = ErrorParser.parse(502, envelope("bad_gateway", "upstream"), null)
        assertIs<TaldroError.Server>(gateway)
        assertEquals("bad_gateway", gateway.code)
        assertEquals("unavailable", ErrorParser.parse(503, envelope("unavailable", "busy"), null).code)
    }

    /**
     * `503 unavailable` is two different facts sharing one code: "this server sends no mail" and "the database
     * is at capacity". Only `details.reason` tells them apart, and only the first is something to say out loud
     * -- the second is a wait. `Server` keeps its status and its `code`, so nothing that already matches on
     * `TaldroError.Server` changes behaviour; the reason is a new, defaulted field beside them.
     * Mutation: remove the `"unavailable"` arm -> `assertEquals("email_disabled", ...)` reads null.
     */
    @Test
    fun an_unavailable_keeps_the_reason_that_says_mail_is_off() {
        val off = ErrorParser.parse(503, envelope("unavailable", "no mail", """{"reason":"email_disabled"}"""), null)
        assertIs<TaldroError.Server>(off)
        assertEquals("email_disabled", off.reason)
        assertEquals("unavailable", off.code)
        val busy = ErrorParser.parse(503, envelope("unavailable", "at capacity"), null)
        assertNull(assertIs<TaldroError.Server>(busy).reason)
        assertEquals("unavailable", busy.code)
    }

    /**
     * `410 gone` is the reset and verify pages' answer for a link that expired or was already used. No screen
     * in THIS app can receive it -- the mails open the web (plan, "Which auth surfaces") -- and it is mapped
     * anyway: an unmapped code falls to `TaldroError.Server`, whose `code` renders the word "server" on every
     * `*.errorCode` node, which is the hole `NotFound.reason` and `NumberRetired` exist to close.
     * Mutation: remove the `"gone"` arm -> `assertIs<TaldroError.Gone>` fails with a `TaldroError.Server`.
     */
    @Test
    fun a_gone_keeps_the_reason_that_says_expired_or_used() {
        val expired = ErrorParser.parse(410, envelope("gone", "that link", """{"reason":"token_expired"}"""), null)
        assertIs<TaldroError.Gone>(expired)
        assertEquals("token_expired", expired.reason)
        assertEquals("gone", expired.code)
        val used = ErrorParser.parse(410, envelope("gone", "that link", """{"reason":"token_used"}"""), null)
        assertEquals("token_used", assertIs<TaldroError.Gone>(used).reason)
        // 410 invite_expired keeps its own variant: it is a different fact with a different sentence.
        assertIs<TaldroError.InviteExpired>(ErrorParser.parse(410, envelope("invite_expired", "used up"), null))
    }

    /**
     * `409 token_name_taken` is the only refusal `POST /me/tokens` has that a person can fix, and fixing it
     * means typing another name -- so it has to reach the name field rather than the screen's error line.
     * Mutation: remove the `"token_name_taken"` arm -> `assertIs<TaldroError.TokenNameTaken>` fails.
     */
    @Test
    fun a_token_name_taken_is_its_own_error() {
        val taken =
            ErrorParser.parse(409, envelope("token_name_taken", "in use", """{"reason":"token_name_taken"}"""), null)
        assertIs<TaldroError.TokenNameTaken>(taken)
        assertEquals("token_name_taken", taken.code)
    }

    /**
     * Between the contract PR and the implementation PRs every new route answers 501, and `server` is not a
     * name a person or a flow can act on. It is named for the same reason slice 1 named 502 `bad_gateway`:
     * `*.errorCode` nodes are what the Maestro flows assert, and an unnamed status is an unassertable one.
     * Mutation: drop the `501` arm from `Server.code` -> this fails with `server`.
     */
    @Test
    fun a_501_is_named_not_implemented() {
        val published = ErrorParser.parse(501, envelope("not_implemented", "not yet"), null)
        assertEquals("not_implemented", published.code)
    }

    /**
     * **MUST-RUN mutation MA1.** The plans contract brings the API's first generic `409 conflict`: a good key
     * that cannot be redeemed HERE -- claimed by another account, older than the one this account holds, or on
     * a server whose plan the operator sets. Without its own variant the 409 parses as `Server(409)`, whose
     * code is the word "server", and "this key belongs to another account" reads as "could not be checked".
     * Mutation: delete the `"conflict" ->` arm of `ErrorParser.parse` -> `assertIs<TaldroError.Conflict>` fails
     * on a `Server`. Nothing else produces a `Conflict`: no status is mapped to it (plan decided question 7),
     * and `Server` carries a reason only for `unavailable`.
     */
    @Test
    fun a_plan_key_409_is_a_conflict_that_keeps_its_reason() {
        val body =
            envelope("conflict", "the plan key cannot be redeemed on this account", """{"reason":"plan_key_claimed"}""")
        val claimed = assertIs<TaldroError.Conflict>(ErrorParser.parse(409, body, null))
        assertEquals("conflict", claimed.code)
        assertEquals("plan_key_claimed", claimed.reason)
        assertEquals("req-1", claimed.requestId)
        assertEquals(409, claimed.status)
        val bare = ErrorParser.parse(409, envelope("conflict", "no reason"), null)
        assertNull(assertIs<TaldroError.Conflict>(bare).reason)
    }

    /**
     * `plan_key_malformed` is a `400 bad_request` WITH a reason, and the reason is the only thing that tells it
     * from every other malformed request.
     * Mutation: drop `reason = details.string("reason")` from the `bad_request` arm -> the first assertion reads
     * null.
     */
    @Test
    fun a_bad_request_keeps_its_reason() {
        val bad =
            ErrorParser.parse(400, envelope("bad_request", "not a key", """{"reason":"plan_key_malformed"}"""), null)
        assertEquals("plan_key_malformed", assertIs<TaldroError.BadRequest>(bad).reason)
        assertNull(
            assertIs<TaldroError.BadRequest>(ErrorParser.parse(400, envelope("bad_request", "Malformed JSON"), null))
                .reason,
        )
    }

    /**
     * A plan refusal on an existing route is its OWN variant, carrying its reason and its numbers, and its code is
     * still the API's `forbidden` -- every `*.errorCode` node and every flow go on reading the wire code. Every
     * other 403 stays a `Forbidden`, the key refusals included: they are worded by `keyRefusalLine`, not here.
     * Mutation: return `Forbidden` for every `forbidden` (drop the `planRefusal(details)?.let`) -> the first
     * `assertIs<TaldroError.PlanRefused>` fails.
     */
    @Test
    fun a_plan_refusal_carries_its_reason_and_its_numbers_and_keeps_the_code_forbidden() {
        val items =
            ErrorParser.parse(
                403,
                envelope(
                    "forbidden",
                    "over",
                    """{"reason":"plan_items_exceeded","limit":2000,"used":2104,"adding":600}""",
                ),
                null,
            )
        val refused = assertIs<TaldroError.PlanRefused>(items)
        assertEquals("forbidden", refused.code)
        assertEquals("over", refused.apiMessage)
        assertEquals(PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104, adding = 600), refused.refusal)

        val seats =
            ErrorParser.parse(
                403,
                envelope("forbidden", "x", """{"reason":"plan_seats_used","seats":8,"used":8}"""),
                null,
            )
        assertEquals(
            PlanRefusal(PlanReason.SEATS_USED, used = 8, seats = 8),
            assertIs<TaldroError.PlanRefused>(seats).refusal,
        )

        val spent =
            ErrorParser.parse(
                403,
                envelope("forbidden", "x", """{"reason":"plan_allowance_used","resets_at":"2026-11-14T12:00:00Z"}"""),
                null,
            )
        assertEquals(Instant.parse("2026-11-14T12:00:00Z"), assertIs<TaldroError.PlanRefused>(spent).refusal.resetsAt)
        val never =
            ErrorParser.parse(
                403,
                envelope("forbidden", "x", """{"reason":"plan_allowance_used","resets_at":null}"""),
                null,
            )
        assertNull(assertIs<TaldroError.PlanRefused>(never).refusal.resetsAt)
        val garbled =
            ErrorParser.parse(
                403,
                envelope("forbidden", "x", """{"reason":"plan_expired","expired_at":"not a date"}"""),
                null,
            )
        assertNull(assertIs<TaldroError.PlanRefused>(garbled).refusal.expiredAt)
        val noAi = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_no_ai"}"""), null)
        assertEquals(PlanReason.NO_AI, assertIs<TaldroError.PlanRefused>(noAi).refusal.reason)

        val readOnly = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"token_read_only"}"""), null)
        assertEquals("token_read_only", assertIs<TaldroError.Forbidden>(readOnly).reason)
        val forged = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_key_signature"}"""), null)
        assertEquals("plan_key_signature", assertIs<TaldroError.Forbidden>(forged).reason)
        assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "View only"), null))
    }
}
