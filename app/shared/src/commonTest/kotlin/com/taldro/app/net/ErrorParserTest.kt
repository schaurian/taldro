package com.taldro.app.net

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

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
}
