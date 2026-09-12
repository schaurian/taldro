package com.taldro.app.fake

import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import io.ktor.client.request.get
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val OK = buildJsonObject { put("ok", true) }

/** The test double's own contract, which every later task's tests are written against. */
class FakeTaldroServerTest {
    private fun client(server: FakeTaldroServer) =
        TaldroClient(MutableStateFlow("https://api.example.test"), { "tal_test" }, server.engine, debug = false)

    private suspend fun TaldroClient.fetch(path: String) = raw({ get(path) }, JsonObject.serializer())

    @Test
    fun a_recorded_path_drops_the_api_prefix_and_keeps_its_leading_slash() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            client(server).fetch("inventories/inv-1/items")
            val path = server.requests.single().path
            assertEquals("/inventories/inv-1/items", path)
            // The idiom every later task's assertions use. Without the leading slash `substringAfter` finds no
            // match and hands back the whole string, so the assertion passes while testing nothing.
            assertEquals("/items", path.substringAfter("/inventories/inv-1"))
        }

    @Test
    fun a_registration_matches_with_or_without_the_leading_slash() =
        runTest {
            val server = FakeTaldroServer()
            val subject = client(server)
            server.respond("GET", "me", 200, OK)
            assertIs<ApiResult.Ok<*>>(subject.fetch("me"))
            server.fail("GET", "/me", 500, "internal")
            assertIs<ApiResult.Err>(subject.fetch("me"))
            server.fail("GET", "me", 500, "internal")
            assertIs<ApiResult.Err>(subject.fetch("me"))
            assertIs<ApiResult.Ok<*>>(subject.fetch("me"))
        }

    @Test
    fun a_gate_reports_arrival_before_it_is_released() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            val subject = client(server)
            val gate = server.gate("GET", "/inventories/inv-1/items")

            val call = async { subject.fetch("inventories/inv-1/items") }
            gate.arrived.await()

            assertEquals("/inventories/inv-1/items", server.requests.single().path)
            assertFalse(call.isCompleted, "the handler holds the request until release completes")
            gate.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(call.await())
        }

    @Test
    fun an_exact_gate_holds_the_listing_and_lets_the_item_below_it_through() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories/inv-1/items", 200, OK)
            server.respond("GET", "/inventories/inv-1/items/item-1", 200, OK)
            val subject = client(server)

            val loose = server.gate("GET", "/inventories/inv-1/items")
            val read = async { subject.fetch("inventories/inv-1/items/item-1") }
            loose.arrived.await()
            assertEquals("/inventories/inv-1/items/item-1", server.requests.single().path)
            loose.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(read.await())

            server.clearRequests()
            val exact = server.gate("GET", "/inventories/inv-1/items", exact = true)
            assertIs<ApiResult.Ok<*>>(subject.fetch("inventories/inv-1/items/item-1"))
            assertFalse(exact.arrived.isCompleted, "an exact gate ignores the read-modify-write below the listing")

            val listing = async { subject.fetch("inventories/inv-1/items") }
            exact.arrived.await()
            exact.release.complete(Unit)
            assertIs<ApiResult.Ok<*>>(listing.await())
        }

    /**
     * Ruling S2: the engine answers on `Dispatchers.Unconfined`, inside the scheduler's own work, so
     * `advanceUntilIdle()` is a barrier for the fake. On Ktor's default IO dispatcher the scheduler goes idle while
     * the request is still on its way to the handler. One request per round: calls launched together keep feeding
     * the scheduler with each other's answers and can hide the race. Tasks 7, 8, 11 and 12 rely on this.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun advance_until_idle_returns_only_after_the_answer_has_arrived() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, OK)
            val subject = client(server)

            repeat(50) { round ->
                var answer: ApiResult<JsonObject>? = null
                launch { answer = subject.fetch("me") }
                advanceUntilIdle()
                assertIs<ApiResult.Ok<*>>(answer, "round $round: the answer arrived before the scheduler went idle")
            }
        }

    /** The other half of S2: an unconfined handler still suspends at a gate, so a test can hold a request. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun a_gate_holds_its_request_across_advance_until_idle() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, OK)
            val subject = client(server)
            val gate = server.gate("GET", "/me")
            var answer: ApiResult<JsonObject>? = null

            launch { answer = subject.fetch("me") }
            advanceUntilIdle()
            assertTrue(gate.arrived.isCompleted, "the request reached the handler")
            assertNull(answer, "the gate holds the answer until it is released")

            gate.release.complete(Unit)
            advanceUntilIdle()
            assertIs<ApiResult.Ok<*>>(answer)
        }
}
