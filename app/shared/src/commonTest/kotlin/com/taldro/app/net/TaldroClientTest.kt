package com.taldro.app.net

import com.taldro.app.api.generated.models.LoginRequest
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.images.absoluteImageUrl
import com.taldro.app.images.thumbRef
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val USER =
    buildJsonObject {
        put("id", "u1")
        put("email", "a@taldro.test")
        put("display_name", "A")
        put("created_at", "2026-09-11T00:00:00Z")
    }

class TaldroClientTest {
    private fun client(
        server: FakeTaldroServer,
        token: String? = "tal_test",
        base: String = "https://api.example.test",
    ) = TaldroClient(MutableStateFlow(base), { token }, server.engine, debug = false)

    private suspend fun TaldroClient.me() = raw({ get("me") }, JsonObject.serializer())

    @Test
    fun the_base_url_is_read_on_every_request_and_carries_the_api_v1_prefix() =
        runTest {
            val seen = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    seen += request.url.toString()
                    respond(
                        content = "{}",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            val base = MutableStateFlow("https://one.example.test")
            val subject = TaldroClient(base, { "tal_test" }, engine, debug = false)
            subject.me()
            base.value = "https://two.example.test"
            subject.me()
            assertEquals(
                listOf("https://one.example.test/api/v1/me", "https://two.example.test/api/v1/me"),
                seen,
            )
        }

    /**
     * The gap allowed between two bytes is as long as the deadline, on every request. Android's OkHttp engine
     * otherwise keeps a 10 s read timeout of its own, and a register that waited 10 s for the verify mail failed
     * in the app while the server created the account (final verification 2026-12-11). Mutation: drop
     * `socketTimeoutMillis` from `install(HttpTimeout)` -> the plain rows read null. Mutation: drop it from
     * `AiDeadline` -> the AI rows read 30 000.
     */
    @Test
    fun every_request_waits_for_the_next_byte_as_long_as_its_deadline() =
        runTest {
            val seen = mutableMapOf<String, Long?>()
            val engine =
                MockEngine { request ->
                    seen["${request.method.value} ${request.url.encodedPath}"] =
                        request.getCapabilityOrNull(HttpTimeoutCapability)?.socketTimeoutMillis
                    respond(
                        content = "{}",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            val subject =
                TaldroClient(MutableStateFlow("https://api.example.test"), { "tal_test" }, engine, debug = false)
            val inv = "inventories/0194e7c2-0000-7000-8000-000000000000"
            subject.raw({ post("auth/register") }, JsonObject.serializer())
            subject.raw({ get("me") }, JsonObject.serializer())
            subject.raw({ post("$inv/ai/draft") }, JsonObject.serializer())
            assertEquals(30_000L, seen["POST /api/v1/auth/register"])
            assertEquals(30_000L, seen["GET /api/v1/me"])
            assertEquals(TaldroClient.AI_TIMEOUT_MS, seen["POST /api/v1/$inv/ai/draft"])
        }

    /**
     * The three AI routes wait as long as a slow self-hosted model may take (#379); every other request keeps the
     * plain 30 s. Mutation: drop `install(AiDeadline)` -> the draft's timeout reads 30 000 and the first assertion
     * fails. Mutation: match GET as well -> the GET row fails.
     */
    @Test
    fun only_a_post_to_an_ai_route_gets_the_long_deadline() =
        runTest {
            val seen = mutableMapOf<String, Long?>()
            val engine =
                MockEngine { request ->
                    seen["${request.method.value} ${request.url.encodedPath}"] =
                        request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis
                    respond(
                        content = "{}",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            val subject =
                TaldroClient(MutableStateFlow("https://api.example.test"), { "tal_test" }, engine, debug = false)
            val inv = "inventories/0194e7c2-0000-7000-8000-000000000000"
            for (route in listOf("draft", "ask", "find")) {
                subject.raw({ post("$inv/ai/$route") }, JsonObject.serializer())
            }
            subject.raw({ get("$inv/ai/ask") }, JsonObject.serializer())
            subject.raw({ post("$inv/ai/threads") }, JsonObject.serializer())
            subject.raw({ post("$inv/items") }, JsonObject.serializer())
            val p = "/api/v1/$inv"
            for (route in listOf("draft", "ask", "find")) {
                assertEquals(TaldroClient.AI_TIMEOUT_MS, seen["POST $p/ai/$route"], route)
            }
            assertEquals(30_000L, seen["GET $p/ai/ask"])
            assertEquals(30_000L, seen["POST $p/ai/threads"])
            assertEquals(30_000L, seen["POST $p/items"])
        }

    @Test
    fun an_authenticated_call_carries_the_bearer_token() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, USER)
            val ok = assertIs<ApiResult.Ok<*>>(client(server).me())
            assertEquals(USER, ok.value)
            assertEquals("tal_test", server.requests.single().bearer)
            assertEquals("/me", server.requests.single().path)
        }

    @Test
    fun a_call_without_a_token_never_reaches_the_network() =
        runTest {
            val server = FakeTaldroServer()
            var hook = 0
            val subject = client(server, token = null)
            subject.onUnauthorized = { hook += 1 }
            val result = subject.me()
            assertIs<TaldroError.Unauthorized>(assertIs<ApiResult.Err>(result).error)
            assertTrue(server.requests.isEmpty())
            assertEquals(0, hook)
        }

    @Test
    fun an_unauthenticated_call_goes_out_without_a_token() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("POST", "/auth/login", 200, buildJsonObject { put("token", "tal_new") })
            // The stored token is deliberately non-null: an expired one still in the token store must not ride
            // along on sign-in, or the API answers 401, `onUnauthorized` fires and signs the user out mid-sign-in.
            val result =
                client(server, token = "tal_stale")
                    .raw({ post("auth/login") }, JsonObject.serializer(), auth = false)
            assertIs<ApiResult.Ok<*>>(result)
            assertEquals(1, server.requests.size)
            assertEquals(null, server.requests.single().bearer)
        }

    @Test
    fun an_unauthenticated_generated_operation_goes_out_without_a_token() =
        runTest {
            val server = FakeTaldroServer()
            server.respond(
                "POST",
                "/auth/login",
                200,
                buildJsonObject {
                    put("token", "tal_new")
                    put("user", USER)
                },
            )
            val result =
                client(server, token = "tal_stale").call(auth = false) {
                    auth.login(LoginRequest(email = "a@taldro.test", password = "pw", tokenName = "phone"))
                }
            assertIs<ApiResult.Ok<*>>(result)
            assertEquals(1, server.requests.size)
            assertEquals(null, server.requests.single().bearer)
        }

    @Test
    fun the_request_id_header_is_captured_on_success_and_on_failure() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, USER)
            assertEquals("fake-req-1", assertIs<ApiResult.Ok<*>>(client(server).me()).requestId)
            server.fail("GET", "/inventories", 500, "internal", "Sorry")
            val failed = client(server).raw({ get("inventories") }, JsonObject.serializer())
            assertEquals("fake-req-2", assertIs<ApiResult.Err>(failed).error.requestId)
        }

    @Test
    fun a_401_unauthorized_invokes_the_sign_out_hook_once() =
        runTest {
            val server = FakeTaldroServer()
            server.revokeToken("tal_test")
            var hook = 0
            val subject = client(server)
            subject.onUnauthorized = { hook += 1 }
            assertIs<TaldroError.Unauthorized>(assertIs<ApiResult.Err>(subject.me()).error)
            assertEquals(1, hook)
        }

    @Test
    fun a_401_invalid_credentials_does_not_invoke_the_hook() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("POST", "/auth/login", 401, "invalid_credentials", "Email or password is wrong")
            var hook = 0
            val subject = client(server, token = null)
            subject.onUnauthorized = { hook += 1 }
            val result = subject.raw({ post("auth/login") }, JsonObject.serializer(), auth = false)
            assertIs<TaldroError.InvalidCredentials>(assertIs<ApiResult.Err>(result).error)
            assertEquals(0, hook)
        }

    @Test
    fun a_get_is_retried_once_on_a_transport_failure() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, USER)
            server.failNetwork("GET", "/me", times = 1)
            assertIs<ApiResult.Ok<*>>(client(server).me())
            assertEquals(2, server.requests.size)
        }

    @Test
    fun a_post_is_never_retried() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("POST", "/auth/logout", 204, null)
            server.failNetwork("POST", "/auth/logout", times = 1)
            val result = client(server).raw({ post("auth/logout") }, Unit.serializer())
            assertIs<TaldroError.Network>(assertIs<ApiResult.Err>(result).error)
            assertEquals(1, server.requests.size)
        }

    @Test
    fun a_timeout_maps_to_timeout() =
        runTest {
            val server = FakeTaldroServer()
            server.failTimeout("POST", "/auth/logout")
            val result = client(server).raw({ post("auth/logout") }, Unit.serializer())
            val error = assertIs<ApiResult.Err>(result).error
            assertIs<TaldroError.Timeout>(error)
            assertEquals("timeout", error.code)
        }

    @Test
    fun an_empty_2xx_body_decodes_as_unit() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("DELETE", "/me/tokens/t1", 204, null)
            val result = client(server).raw({ delete("me/tokens/t1") }, Unit.serializer())
            assertIs<ApiResult.Ok<*>>(result)
        }

    @Test
    fun an_error_envelope_becomes_its_typed_error() =
        runTest {
            val server = FakeTaldroServer()
            server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/inv-1/items",
                status = 409,
                code = "tag_taken",
                message = "Already on Drill",
                details =
                    buildJsonObject {
                        put("tag", "04a1b2c3")
                        put("item_id", "item-9")
                    },
            )
            val result = client(server).raw({ patch("inventories/inv-1/items/item-1") }, JsonObject.serializer())
            val error = assertIs<TaldroError.TagTaken>(assertIs<ApiResult.Err>(result).error)
            assertEquals("item-9", error.itemId)
            assertEquals("tag_taken", error.code)
        }

    @Test
    fun a_generated_operation_runs_through_call() =
        runTest {
            // The permanent form of Spike A (step 4). When Spike A rejected the generated apis, step 10 replaces
            // this test with the `Requests.kt` equivalent and `call {}` does not exist.
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, USER)
            val result = client(server).call { account.me() }
            val ok = assertIs<ApiResult.Ok<*>>(result)
            assertEquals("fake-req-1", ok.requestId)
            assertEquals(1, server.requests.size)
            // `canon` strips one `/api/v1`: "/api/v1/me" here would mean the apis were built with apiRoot() (step 8).
            assertEquals("/me", server.requests.single().path)
            assertEquals("tal_test", server.requests.single().bearer)
        }

    /**
     * Pins the hazard `GeneratedApis.lookup` is deprecated for: the generated `ApiClient` substitutes the path
     * parameter raw and only then splits on `/` and encodes each piece, so a QR payload carrying a separator
     * addresses the wrong route. Hex NFC tags are unaffected. When a generator bump finally encodes the
     * parameter, this test goes red — that is the signal to drop the `encodeURLPathPart()` workaround in the
     * scan resolver (task 6) and the QR flows (task 12), and to undeprecate the property.
     */
    @Test
    @Suppress("DEPRECATION")
    fun the_generated_lookup_operation_corrupts_a_tag_that_carries_a_separator() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("GET", "/lookup", 404, "not_found", times = 3)
            val subject = client(server)
            subject.call { lookup.lookupEverywhere("04a1b2c3d4e5f6") }
            subject.call { lookup.lookupEverywhere("bin a") }
            subject.call { lookup.lookupEverywhere("TALDRO/spike") }
            assertEquals(
                listOf("/lookup/04a1b2c3d4e5f6", "/lookup/bin%20a", "/lookup/TALDRO/spike"),
                server.requests.map { it.path },
            )
        }

    @Test
    fun image_requests_share_the_client_so_the_bearer_travels_and_a_304_is_honoured() =
        runTest {
            val server = FakeTaldroServer()
            val owner = server.addUser("owner@taldro.test")
            val inventory = server.addInventory("Home", owner)
            val item = server.addItem(inventory.id, "photographed", withImage = true)
            val origin = "https://staging.api.taldro.com"
            val client =
                TaldroClient(BaseUrl(origin).value, token = { owner.token }, engine = server.engine, debug = true)
            val ref = item.thumbRef()!!

            assertEquals("$origin${ref.path}", absoluteImageUrl(origin, ref), "the origin only; the path has /api/v1")
            assertTrue(ref.path.contains("size=thumb"))

            val first = client.http.get(absoluteImageUrl(origin, ref))
            assertEquals(HttpStatusCode.OK, first.status)
            assertEquals(owner.token, server.requests.last().bearer, "Coil's fetcher is this client, so the bearer")
            assertEquals("private, max-age=31536000, immutable", first.headers[HttpHeaders.CacheControl])

            val etag = first.headers[HttpHeaders.ETag]!!
            val second = client.http.get(absoluteImageUrl(origin, ref)) { header(HttpHeaders.IfNoneMatch, etag) }
            assertEquals(HttpStatusCode.NotModified, second.status, "CacheControlCacheStrategy revalidates the ETag")
        }

    @Test
    fun the_base_url_holder_accepts_an_origin_and_rejects_everything_else() {
        val subject = BaseUrl()
        assertEquals(BaseUrl.DEFAULT, subject.value.value)
        assertTrue(subject.set("https://staging.api.taldro.com/").isSuccess)
        assertEquals("https://staging.api.taldro.com", subject.value.value)
        assertTrue(subject.set("http://10.0.2.2:8090").isSuccess)
        assertEquals("http://10.0.2.2:8090", subject.value.value)
        for (bad in listOf("", "   ", "api.taldro.com", "https://api.taldro.com/api/v1", "ftp://api.taldro.com")) {
            assertTrue(subject.set(bad).isFailure, bad)
        }
        assertEquals("http://10.0.2.2:8090", subject.value.value)
    }

    @Test
    fun an_invalid_initial_value_falls_back_to_the_default() {
        assertEquals(BaseUrl.DEFAULT, BaseUrl("not a url").value.value)
        assertEquals("https://api.example.test", BaseUrl("https://api.example.test/").value.value)
    }
}
