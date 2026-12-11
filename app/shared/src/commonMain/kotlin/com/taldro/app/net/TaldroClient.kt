package com.taldro.app.net

import com.taldro.app.api.generated.apis.AccountApi
import com.taldro.app.api.generated.apis.AiApi
import com.taldro.app.api.generated.apis.AuthApi
import com.taldro.app.api.generated.apis.InventoriesApi
import com.taldro.app.api.generated.apis.InvitesApi
import com.taldro.app.api.generated.apis.ItemsApi
import com.taldro.app.api.generated.apis.LookupApi
import com.taldro.app.api.generated.apis.MembersApi
import com.taldro.app.api.generated.apis.PlanApi
import com.taldro.app.api.generated.apis.PrintersApi
import com.taldro.app.api.generated.apis.ReceiptsApi
import com.taldro.app.api.generated.apis.ServerApi
import com.taldro.app.api.generated.apis.TrashApi
import com.taldro.app.api.generated.infrastructure.HttpResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.DEFAULT
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * The one HTTP client (spec 6.1) — one engine, one configuration, one connection pool. It carries two Ktor clients
 * over that single engine because a `defaultRequest` header cannot be removed per request: `http` attaches the
 * bearer token, `anonymousHttp` never does, and `auth = false` picks the second. `baseUrl` holds an origin; this
 * class appends `/api/v1/`, so every path the specs write ("inventories/{inv}/items") is used relative and
 * unchanged. `http` is shared with Coil from task 6.
 */
class TaldroClient(
    private val baseUrl: StateFlow<String>,
    private val token: () -> String?,
    engine: HttpClientEngine,
    debug: Boolean,
    /**
     * Where the debug build's `Logging` writes. A parameter so `PlanKeyLogTest` can read every line and prove the
     * plan key is in none of them (#186); every production caller keeps the default.
     */
    private val logger: Logger = Logger.DEFAULT,
    /**
     * How long [download] waits for the next byte before calling the server stalled. A parameter so
     * `DownloadTimeoutTest` can prove the rule with a real socket in a second rather than a minute; every
     * production caller keeps the default.
     */
    private val downloadStallMillis: Long = DOWNLOAD_STALL_MS,
) {
    /** Whether a bearer is held: for the one call that is public but answers a signed-in caller differently. */
    fun hasToken(): Boolean = token() != null

    /** The one Json instance; `patchBody` and every decode below use it. */
    val json: Json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    /** The authenticated client, shared with Coil from task 6. Every request carries the bearer token, if any. */
    val http: HttpClient = client(engine, debug, token)

    /**
     * The same configuration over the same engine with the token hard-wired to `null`, so an `auth = false` call
     * carries no `Authorization` header at all. A defaulted header cannot be unset per request — `defaultRequest`
     * runs for every request on its client — and sending a stale token to `POST /auth/login` would answer 401
     * `unauthorized`, fire `onUnauthorized()` and sign the user out in the middle of signing in.
     */
    private val anonymousHttp: HttpClient = client(engine, debug) { null }

    // The origin, not apiRoot(): every generated operation's path literal already starts with /api/v1 (step 3).
    val apis: GeneratedApis = GeneratedApis(http) { origin() }

    private val anonymousApis: GeneratedApis = GeneratedApis(anonymousHttp) { origin() }

    private fun client(
        engine: HttpClientEngine,
        debug: Boolean,
        token: () -> String?,
    ): HttpClient =
        HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { json(this@TaldroClient.json) }
            install(HttpTimeout) {
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                // The longest wait for the server's next byte, set as long as the deadline itself. Left unset,
                // Android's OkHttp engine keeps its own 10 s read timeout, so any answer slower than that failed
                // there whatever the deadline said: `POST /auth/register` waits up to 10 s for the verify mail,
                // answered 201 at 10.07 s, and the app had already shown "The server took too long" for an
                // account that now existed (final verification, 2026-12-11).
                socketTimeoutMillis = REQUEST_TIMEOUT_MS
            }
            install(AiDeadline)
            // GET only, one retry, no back-off: every write goes through the serial pipeline and must not double.
            install(HttpRequestRetry) {
                maxRetries = 1
                // The plugin's own defaults retry 5xx as well. A server error is an answer — it carries the
                // envelope and the request id the user is shown — so only a transport failure is retried.
                retryIf { _, _ -> false }
                retryOnExceptionIf { request, _ -> request.method == HttpMethod.Get }
                delayMillis { 0 }
            }
            defaultRequest {
                url(apiRoot() + "/")
                accept(ContentType.Application.Json)
                token()?.let { bearerAuth(it) }
            }
            // `INFO` and never a body level: a body level would log the plan key of every redemption (#186;
            // `PlanKeyLogTest`).
            if (debug) {
                install(Logging) {
                    level = LogLevel.INFO
                    logger = this@TaldroClient.logger
                    sanitizeHeader { header -> header.equals(HttpHeaders.Authorization, ignoreCase = true) }
                }
            }
        }

    /** Assigned by `AppGraph` once `Session` exists; breaks the Session ↔ client cycle (spec 11.4). */
    var onUnauthorized: () -> Unit = {}

    /**
     * One generated operation, mapped to `ApiResult`. `auth = false` runs it on the anonymous client, so no
     * `Authorization` header goes out at all: login, register and the invite preview.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T : Any> call(
        auth: Boolean = true,
        block: suspend GeneratedApis.() -> HttpResponse<T>,
    ): ApiResult<T> {
        if (auth && token() == null) return signedOut()
        return try {
            val response = (if (auth) apis else anonymousApis).block()
            val requestId = response.response.headers[REQUEST_ID]
            if (response.success) {
                ApiResult.Ok(response.body(), requestId)
            } else {
                failed(response.response.status.value, response.response.bodyAsText(), requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /**
     * One hand-built request, for the `JsonObject` patch bodies of spec 6.1, for the two lookup endpoints (see
     * `GeneratedApis.lookup`) and for whatever else the generator cannot say. `auth = false` as in `call {}`.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> raw(
        block: suspend HttpClient.() -> io.ktor.client.statement.HttpResponse,
        decode: KSerializer<T>,
        auth: Boolean = true,
    ): ApiResult<T> {
        if (auth && token() == null) return signedOut()
        return try {
            val response = (if (auth) http else anonymousHttp).block()
            val requestId = response.headers[REQUEST_ID]
            val body = response.bodyAsText()
            if (response.status.isSuccess()) {
                // A 204 has no body; `Unit.serializer()` reads the empty object.
                ApiResult.Ok(json.decodeFromString(decode, body.ifBlank { "{}" }), requestId)
            } else {
                failed(response.status.value, body, requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /**
     * One streamed GET, handed to the caller chunk by chunk. The body is never turned into a
     * `ByteArray`: an export is unbounded by design, and `bodyAsText()` on one would be the whole
     * archive in the phone's heap.
     *
     * No overall deadline. Ktor's `requestTimeoutMillis` bounds the WHOLE exchange, body included, so
     * any number there -- the client's 30 s, or the ten minutes this used to set -- is a size limit in
     * disguise: a healthy export of a few hundred megabytes over a phone connection runs past it and
     * fails every time. What catches a dead server instead is `socketTimeoutMillis`, the longest gap
     * between two reads: [DOWNLOAD_STALL_MS], which is the API's own stall limit on its side of the
     * pipe. A download that keeps moving runs for as long as it needs to.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun download(
        path: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
    ): ApiResult<Unit> {
        if (token() == null) return signedOut()
        return try {
            http
                .prepareGet(path) {
                    accept(ContentType.Application.OctetStream)
                    timeout {
                        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                        socketTimeoutMillis = downloadStallMillis
                    }
                }.execute { response ->
                    val requestId = response.headers[REQUEST_ID]
                    if (!response.status.isSuccess()) {
                        return@execute failed(
                            response.status.value,
                            response.bodyAsText(),
                            requestId,
                        )
                    }
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(DOWNLOAD_CHUNK)
                    while (true) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read <= 0) break
                        onChunk(buffer, read)
                    }
                    ApiResult.Ok(Unit, requestId)
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /**
     * One streamed POST whose body is a file.
     *
     * The twin of [download], and hand-written for the same reason: the generated client's binary body is an
     * in-memory `ByteArray` that `OctetByteArray` encodes as a HEX STRING, which for a hundred-megabyte
     * archive is wrong twice over. Ktor's write-channel content lets the bytes go up in [UPLOAD_CHUNK] pieces,
     * so the phone holds one chunk and not one archive, and `read` is the caller's `FileHandle` unchanged --
     * nothing here copies, pads or re-frames what the picker handed over.
     *
     * The timeout is THIS CALL'S OWN and no other route's. The client-wide 30 s is right for a document and
     * hopeless for an upload, and [UPLOAD_TIMEOUT_MS] is deliberately OUTSIDE the API's 600 s and the UI
     * proxy's 620 s, so whichever of the three fires, the answer a person sees is the API's own sentence
     * rather than a bare gateway timeout.
     *
     * [size] is a `Content-Length` when the provider knew one and nothing at all when it did not (`-1`), in
     * which case the body goes up chunked. It never bounds the read: the upload ends when `read` says -1.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun <T> upload(
        path: String,
        mediaType: String,
        size: Long,
        read: suspend (ByteArray) -> Int,
        decode: KSerializer<T>,
    ): ApiResult<T> {
        if (token() == null) return signedOut()
        val type = ContentType.parse(mediaType)
        return try {
            val response =
                http.post(path) {
                    contentType(type)
                    timeout {
                        requestTimeoutMillis = UPLOAD_TIMEOUT_MS
                        // The server answers only once the whole archive is imported: no byte comes back for
                        // minutes, so the gap allowed between two is the call's deadline (see `install(HttpTimeout)`).
                        socketTimeoutMillis = UPLOAD_TIMEOUT_MS
                    }
                    setBody(
                        object : OutgoingContent.WriteChannelContent() {
                            override val contentType: ContentType = type
                            override val contentLength: Long? = size.takeIf { it >= 0 }

                            override suspend fun writeTo(channel: ByteWriteChannel) {
                                val buffer = ByteArray(UPLOAD_CHUNK)
                                while (true) {
                                    val n = read(buffer)
                                    if (n < 0) break
                                    if (n > 0) channel.writeFully(buffer, 0, n)
                                }
                                channel.flush()
                            }
                        },
                    )
                }
            val requestId = response.headers[REQUEST_ID]
            val body = response.bodyAsText()
            if (response.status.isSuccess()) {
                ApiResult.Ok(json.decodeFromString(decode, body.ifBlank { "{}" }), requestId)
            } else {
                failed(response.status.value, body, requestId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            ApiResult.Err(ErrorParser.fromThrowable(failure))
        }
    }

    /** `https://host`, read on every request so a change at sign-in takes effect immediately. */
    private fun origin(): String = baseUrl.value.trimEnd('/')

    /**
     * `https://host/api/v1`, the base of `raw {}`'s relative paths. The generated apis do **not** get this: their
     * operation paths come from `api/openapi.json`, whose keys already carry the prefix, so they take `origin()`.
     */
    private fun apiRoot(): String = origin() + API_PREFIX

    private fun failed(
        status: Int,
        body: String?,
        requestId: String?,
    ): ApiResult.Err {
        val error = ErrorParser.parse(status, body, requestId)
        if (error is TaldroError.Unauthorized) onUnauthorized()
        return ApiResult.Err(error)
    }

    /** A call racing a sign-out never leaves the device and never re-enters the hook (spec 6.1). */
    private fun signedOut(): ApiResult.Err = ApiResult.Err(TaldroError.Unauthorized(null, "Signed out", null))

    companion object {
        /**
         * `POST …/ai/draft`, `…/ai/ask`, `…/ai/find` and `…/ai/receipt` (#377, a 70 s route) get [AI_TIMEOUT_MS]
         * instead of [REQUEST_TIMEOUT_MS]. The server's deadline for those follows its `TALDRO_AI_TIMEOUT` (#379),
         * up to 300 s + 15 s for a slow model on a self-hoster's own card, and an app that gave up at 30 s would
         * show a timeout for a draft the server was still writing -- after the AI action had been spent.
         */
        private val AiDeadline =
            createClientPlugin("AiDeadline") {
                onRequest { request, _ ->
                    if (request.method == HttpMethod.Post && AI_PATH.containsMatchIn(request.url.encodedPath)) {
                        request.timeout {
                            requestTimeoutMillis = AI_TIMEOUT_MS
                            // A model writes the whole answer before the first byte goes out.
                            socketTimeoutMillis = AI_TIMEOUT_MS
                        }
                    }
                }
            }

        private val AI_PATH = Regex("/api/v1/inventories/[^/]+/ai/(draft|ask|find|receipt)$")

        /**
         * Outside the server's longest AI deadline (`TALDRO_AI_TIMEOUT` at its 300 s ceiling + the API's 15 s for
         * find), so the server's own answer -- a 502 with its reason -- is always the one the person sees. Public
         * because the test that pins it reads it.
         */
        const val AI_TIMEOUT_MS = 330_000L

        const val API_PREFIX = "/api/v1"
        private const val REQUEST_ID = "x-request-id"
        private const val REQUEST_TIMEOUT_MS = 30_000L
        private const val CONNECT_TIMEOUT_MS = 10_000L

        /** A minute without a byte is a stalled download, however large the file: see `download`. */
        const val DOWNLOAD_STALL_MS = 60_000L
        private const val DOWNLOAD_CHUNK = 64 * 1024

        /**
         * Eleven minutes, for `POST /inventories/import` and for nothing else. The deadlines nest outward --
         * the API's own import deadline is 600 s and the UI proxy's is 620 s -- so this is the outermost of
         * the three by design and the innermost is the one that fires. Public because the test that ties it
         * to the published contract reads it.
         */
        const val UPLOAD_TIMEOUT_MS = 660_000L

        /** One chunk in flight, the same 64 KiB `download` reads with. */
        const val UPLOAD_CHUNK = 64 * 1024
    }
}

/**
 * One property per OpenAPI tag, each built on access so a base-URL change reaches the next call. `baseUrl` is the
 * **origin** (`https://host`): the generated operations' paths come straight from `api/openapi.json`, whose keys
 * already carry `/api/v1`, so a prefixed base would request `…/api/v1/api/v1/…`. The class names are the
 * generator's, recorded in this task; where they differ from these eight, the generator is right. The `/me` routes
 * are tagged `account`, so the class is `AccountApi` with `me()` and the property is `account`, not `me: MeApi`.
 */
class GeneratedApis(
    private val http: HttpClient,
    private val baseUrl: () -> String,
) {
    val auth: AuthApi get() = AuthApi(baseUrl(), http)
    val account: AccountApi get() = AccountApi(baseUrl(), http)
    val inventories: InventoriesApi get() = InventoriesApi(baseUrl(), http)
    val members: MembersApi get() = MembersApi(baseUrl(), http)
    val invites: InvitesApi get() = InvitesApi(baseUrl(), http)
    val items: ItemsApi get() = ItemsApi(baseUrl(), http)
    val printers: PrintersApi get() = PrintersApi(baseUrl(), http)
    val trash: TrashApi get() = TrashApi(baseUrl(), http)

    /** `GET /api/v1/server`, anonymous: `ServerCapabilities` is its only caller (`auth = false`). */
    val server: ServerApi get() = ServerApi(baseUrl(), http)

    /** `POST …/ai/draft` and `GET /me/ai`; `AiRepository` is its only caller. */
    val ai: AiApi get() = AiApi(baseUrl(), http)

    /** `POST/GET/DELETE …/receipts[/{id}]` (#377); `ReceiptRepository` is its only caller. */
    val receipts: ReceiptsApi get() = ReceiptsApi(baseUrl(), http)

    /** `GET/POST/DELETE /me/plan[/redeem]` (#186); `PlanRepository` is its only caller. */
    val plan: PlanApi get() = PlanApi(baseUrl(), http)

    /**
     * **Do not use for a scanned payload.** `LookupApi` substitutes the tag into `"/api/v1/lookup/{tag}"` with a
     * plain `replace`, and the generated `ApiClient.appendPath` then splits that whole path on `/` before it
     * percent-encodes each piece. A tag holding `/` becomes two path segments, and one holding `?` or `#` loses
     * everything after it to the query or the fragment — silently, with a 404 as the only symptom. Hex NFC tags
     * are unaffected; QR payloads (spec 11.6 item 3) are exactly the case that breaks.
     *
     * Reach `GET /lookup/{tag}` and `GET /inventories/{inv}/lookup/{tag}` through `TaldroClient.raw {}` with
     * `io.ktor.http.encodeURLPathPart()` on the tag instead — the scan resolver (task 6) and the QR flows
     * (task 12) own that path. `TaldroClientTest` pins the broken behaviour, so a generator bump that fixes the
     * encoding turns that test red: drop the workaround and this deprecation together.
     */
    @Deprecated(
        message =
            "The generated lookup operations corrupt any tag containing '/', '?' or '#'. " +
                "Use TaldroClient.raw {} with encodeURLPathPart() on the tag.",
        level = DeprecationLevel.WARNING,
    )
    val lookup: LookupApi get() = LookupApi(baseUrl(), http)
}
