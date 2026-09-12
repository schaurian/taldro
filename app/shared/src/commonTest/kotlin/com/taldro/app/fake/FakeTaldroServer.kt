package com.taldro.app.fake

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration

/**
 * The fake API: a Ktor MockEngine handler the generated client and `TaldroClient` run over unchanged (spec 12.1).
 * Task 2 answers from canned bodies registered per route; task 6 replaces that with the in-memory model.
 *
 * Paths drop the `/api/v1` prefix and keep their leading slash — `/me`, `/auth/login`,
 * `/inventories/{id}/items` — both in [Recorded.path] and in what the registrations below match on, so that
 * `path.substringAfter("/inventories/$id")` is a suffix rather than the whole string. Registrations are
 * normalised to that form, so `respond("GET", "me", …)` and `respond("GET", "/me", …)` are the same route:
 * a spelling that could never match would be a fault that silently never fires.
 */
class FakeTaldroServer(
    val clock: FakeClock = FakeClock(),
) {
    data class Recorded(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: JsonElement?,
        val bearer: String?,
        val requestId: String,
    )

    /** Thrown by `failNetwork`. `ErrorParser` maps anything that is not a timeout to `TaldroError.Network`. */
    class FakeNetworkFailure(
        message: String,
    ) : Exception(message)

    private class Envelope(
        val status: Int,
        val code: String,
        val message: String,
        val details: JsonElement?,
    )

    private enum class Kind { ERROR, NETWORK, TIMEOUT }

    private class Fault(
        val method: String,
        val prefix: String,
        val kind: Kind,
        val envelope: Envelope?,
    ) {
        var remaining: Int = 1

        fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && path.startsWith(prefix)
    }

    private class Delayed(
        val method: String,
        val prefix: String,
        val by: Duration,
    ) {
        fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && path.startsWith(prefix)
    }

    /**
     * A gate held by the handler: [arrived] completes when the matching request reaches it, [release] lets it
     * go. Waiting for [arrived] before completing [release] is what makes a gate usable in a concurrency test.
     * [exact] matches that one path and nothing below it, so a gate on the listing `/inventories/{id}/items`
     * does not also catch the read-modify-write `GET …/items/{id}` and hold a request nothing will release.
     */
    class Gate(
        val method: String,
        val prefix: String,
        val exact: Boolean = false,
    ) {
        val arrived: CompletableDeferred<Unit> = CompletableDeferred()
        val release: CompletableDeferred<Unit> = CompletableDeferred()

        internal fun matches(
            method: String,
            path: String,
        ): Boolean = method == this.method && if (exact) path == prefix else path.startsWith(prefix)
    }

    private val canned = mutableMapOf<String, Pair<Int, JsonElement?>>()
    private val faults = mutableListOf<Fault>()
    private val delays = mutableListOf<Delayed>()
    private val gates = mutableListOf<Gate>()
    private val revoked = mutableSetOf<String>()
    private val recorded = mutableListOf<Recorded>()
    private var sequence = 0

    /** Every request in order, for call-order assertions. */
    val requests: List<Recorded> get() = recorded.toList()

    /**
     * The handler runs on `Dispatchers.Unconfined` (ruling S2), inside whatever the test scheduler is running, so
     * `advanceUntilIdle()` returns only once every answer is in; Ktor's default IO dispatcher lets the scheduler go
     * idle while a request is still in flight. A [gate] still suspends the handler until the test releases it.
     */
    val engine: HttpClientEngine =
        MockEngine.create {
            dispatcher = Dispatchers.Unconfined
            addHandler { request -> reply(this, request) }
        }

    fun clearRequests() {
        recorded.clear()
    }

    /** Canned answer for one exact route (no query), replacing the model for it. */
    fun respond(
        method: String,
        path: String,
        status: Int,
        body: JsonElement?,
    ) {
        canned[key(method, path)] = status to body
    }

    /** The next `times` matching requests answer with the error envelope and a request id. */
    @Suppress("LongParameterList")
    fun fail(
        method: String,
        pathPrefix: String,
        status: Int,
        code: String,
        message: String = code,
        details: JsonElement? = null,
        times: Int = 1,
    ) {
        faults +=
            Fault(method.uppercase(), canon(pathPrefix), Kind.ERROR, Envelope(status, code, message, details))
                .also { it.remaining = times }
    }

    fun failNetwork(
        method: String,
        pathPrefix: String,
        times: Int = 1,
    ) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.NETWORK, null).also { it.remaining = times }
    }

    fun failTimeout(
        method: String,
        pathPrefix: String,
        times: Int = 1,
    ) {
        faults += Fault(method.uppercase(), canon(pathPrefix), Kind.TIMEOUT, null).also { it.remaining = times }
    }

    /** Suspends the handler; used with the test scheduler for ordering tests. */
    fun delay(
        method: String,
        pathPrefix: String,
        by: Duration,
    ) {
        delays += Delayed(method.uppercase(), canon(pathPrefix), by)
    }

    /**
     * The next matching request completes [Gate.arrived] and suspends until [Gate.release] completes; the gate
     * is consumed by that one request. Pass `exact = true` when the prefix would also catch a longer path the
     * same call makes — the listing versus `…/items/{id}` is the case task 6's `ItemRepositoryTest` hits.
     */
    fun gate(
        method: String,
        pathPrefix: String,
        exact: Boolean = false,
    ): Gate {
        val gate = Gate(method.uppercase(), canon(pathPrefix), exact)
        gates += gate
        return gate
    }

    /** Subsequent calls carrying this token answer 401 `unauthorized`. */
    fun revokeToken(token: String) {
        revoked += token
    }

    private fun key(
        method: String,
        path: String,
    ) = "${method.uppercase()} ${canon(path)}"

    /** The canonical spelling of a path: no `/api/v1`, exactly one leading slash. */
    private fun canon(path: String) = "/" + path.removePrefix(API_PREFIX).trimStart('/')

    private fun bodyOf(request: HttpRequestData): JsonElement? {
        val text = (request.body as? TextContent)?.text ?: return null
        return runCatching { Json.parseToJsonElement(text) }.getOrNull()
    }

    private suspend fun reply(
        scope: MockRequestHandleScope,
        request: HttpRequestData,
    ): HttpResponseData {
        val method = request.method.value.uppercase()
        val path = canon(request.url.encodedPath)
        val query =
            request.url.parameters
                .entries()
                .associate { it.key to it.value.first() }
        val bearer = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        sequence += 1
        val id = "fake-req-$sequence"
        recorded += Recorded(method, path, query, bodyOf(request), bearer, id)

        gates.firstOrNull { it.matches(method, path) }?.let { gate ->
            gates -= gate
            gate.arrived.complete(Unit)
            gate.release.await()
        }
        delays.firstOrNull { it.matches(method, path) }?.let { kotlinx.coroutines.delay(it.by) }
        faults.firstOrNull { it.matches(method, path) }?.let { fault ->
            fault.remaining -= 1
            if (fault.remaining <= 0) faults -= fault
            when (fault.kind) {
                Kind.NETWORK -> throw FakeNetworkFailure("fake network failure for $method $path")
                Kind.TIMEOUT -> throw SocketTimeoutException("fake timeout for $method $path", null)
                Kind.ERROR -> {
                    val envelope = checkNotNull(fault.envelope)
                    return scope.error(envelope, id)
                }
            }
        }
        if (bearer != null && bearer in revoked) {
            return scope.error(Envelope(401, "unauthorized", "Your session ended", null), id)
        }
        val answer =
            canned[key(method, path)]
                ?: return scope.error(
                    Envelope(404, "not_found", "no canned response for $method $path", resource("route")),
                    id,
                )
        return scope.body(answer.first, answer.second, id)
    }

    private fun resource(kind: String): JsonElement = buildJsonObject { put("resource", kind) }

    private fun MockRequestHandleScope.error(
        envelope: Envelope,
        requestId: String,
    ): HttpResponseData {
        val document =
            buildJsonObject {
                putJsonObject("error") {
                    put("code", envelope.code)
                    put("message", envelope.message)
                    put("details", envelope.details ?: JsonNull)
                    put("request_id", requestId)
                }
            }
        return body(envelope.status, document, requestId)
    }

    private fun MockRequestHandleScope.body(
        status: Int,
        body: JsonElement?,
        requestId: String,
    ): HttpResponseData =
        respond(
            content = body?.toString() ?: "",
            status = HttpStatusCode.fromValue(status),
            headers =
                headersOf(
                    HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                    "x-request-id" to listOf(requestId),
                ),
        )

    private companion object {
        const val API_PREFIX = "/api/v1"
    }
}
