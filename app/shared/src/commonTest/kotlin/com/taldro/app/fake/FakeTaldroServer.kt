package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.UserDto
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.decodeURLPart
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * The fake API (spec 12.1): a Ktor [MockEngine] over an in-memory model of users, inventories,
 * members, invites, items, tags and trash. The generated client runs unchanged over [engine], so
 * these tests also exercise the generated (de)serialisation. Every request is recorded, in order.
 *
 * Paths drop the `/api/v1` prefix and keep their leading slash — `/me`, `/auth/login`,
 * `/inventories/{id}/items` — both in [Recorded.path] and in what the registrations below match on, so that
 * `path.substringAfter("/inventories/$id")` is a suffix rather than the whole string. Registrations are
 * normalised to that form, so `respond("GET", "me", …)` and `respond("GET", "/me", …)` are the same route:
 * a spelling that could never match would be a fault that silently never fires. A canned answer replaces
 * the model for its route; every other route is answered by the model, which is as strict as the API: a
 * bearer none of its users holds is a 401 `unauthorized`, so a test that signs in with a token the model
 * never issued cans every authenticated route it reaches. A double kinder than the API would pass code
 * that fails in production.
 *
 * Timestamps come from [clock]; every successful write stamps `updated_at` and then advances the
 * clock by one millisecond, so two writes never share a timestamp and the `updated_at` rule of
 * spec 5.5 is exercised by ordinary test flows.
 */
@Suppress("LargeClass")
class FakeTaldroServer(
    val clock: FakeClock = FakeClock(),
) {
    @Suppress("ArrayInDataClass")
    data class Recorded(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: JsonElement?,
        val bearer: String?,
        val requestId: String,
        /**
         * The body as BYTES, for the one request whose body is not a document: the import archive.
         * Null when there was no body at all. Recorded beside [body] rather than instead of it, so
         * every existing assertion on the JSON keeps reading the JSON.
         */
        val bodyBytes: ByteArray? = null,
        /** What the request said its body was. `application/zip` is the one this exists for. */
        val contentType: String? = null,
        /**
         * The per-request timeout the client actually attached, in milliseconds -- the CLIENT-WIDE
         * value when the call did not override it, because `HttpTimeout` merges its own defaults
         * into the capability on every request. It is the only place a test can see that one call
         * changed its deadline and that no other call did.
         */
        val requestTimeoutMillis: Long? = null,
        /** The longest gap between two reads the call allows; null when nothing set one. */
        val socketTimeoutMillis: Long? = null,
    )

    /** Thrown by `failNetwork`. `ErrorParser` maps anything that is not a timeout to `TaldroError.Network`. */
    class FakeNetworkFailure(
        message: String,
    ) : Exception(message)

    data class FakeUser(
        val id: String,
        val email: String,
        val password: String,
        val displayName: String,
        val token: String,
        /** `email_verified_at != null`. Verified by default: see [userBody]'s own note on that default. */
        val verified: Boolean = true,
    )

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

    @Suppress("LongParameterList")
    private class Row(
        val id: String,
        val inventoryId: String,
        var parentId: String?,
        var name: String,
        var description: String,
        var quantity: Int,
        var tags: MutableList<String>,
        var properties: MutableMap<String, String>,
        var image: Boolean,
        /** API section 9: at most one per item, in the tags' namespace, and never one of [tags]. */
        var number: String?,
        var deletedAt: Instant?,
        var deletionId: String?,
        val createdAt: Instant,
        var updatedAt: Instant,
    )

    @Suppress("LongParameterList")
    private class Inv(
        val id: String,
        var name: String,
        val createdAt: Instant,
        var updatedAt: Instant,
        /** API section 9's three settings, at their documented defaults. */
        var numbering: String = "auto",
        var nextNumber: Int = 0,
        var reuseNumbers: Boolean = false,
    )

    private class Membership(
        val inventoryId: String,
        val userId: String,
        var role: String,
    )

    @Suppress("LongParameterList")
    private class InviteRow(
        val id: String,
        val inventoryId: String,
        val code: String,
        val role: String,
        val expiresAt: Instant?,
        val maxUses: Int?,
        var uses: Int,
        val createdAt: Instant,
    )

    private val usersModel = mutableListOf<FakeUser>()
    private val inventoriesModel = mutableListOf<Inv>()
    private val membershipsModel = mutableListOf<Membership>()
    private val invitesModel = mutableListOf<InviteRow>()
    private val itemsModel = mutableListOf<Row>()
    private val revokedTokens = mutableSetOf<String>()
    private val canned = mutableMapOf<String, Pair<Int, JsonElement?>>()

    /**
     * One-shot canned answers, in arrival order per route. Popped when the request ARRIVES -- before the gate,
     * the delay and the faults -- so that a test can hold one request open, let a later one overtake it, and
     * still have each answer the body it was given. Deciding at answer time instead would hand both requests
     * whatever was registered last, which is how the staleness case in `HomeMeaningTest` passed against a view
     * model with no generation guard at all.
     */
    private val cannedOnce = mutableMapOf<String, MutableList<Pair<Int, JsonElement?>>>()

    /** Canned answers that are BYTES rather than a document: see [respondBytes]. */
    private val cannedBytes = mutableMapOf<String, Triple<Int, ByteArray, String>>()
    private val faults = mutableListOf<Fault>()
    private val delays = mutableListOf<Delayed>()
    private val gates = mutableListOf<Gate>()
    private val recorded = mutableListOf<Recorded>()

    /** `(inventoryId, string)` pairs a purge retired: held by the inventory, held by no item (API section 9). */
    private val retiredNumbers = mutableSetOf<Pair<String, String>>()

    private var serverRegistration = "open"
    private var serverEmail = true
    private var serverDrafts = false
    private var serverGeneric = false
    private var serverReceipts = false

    /**
     * What `GET /server` answers. The default is the local compose stack: open registration with the mail sink
     * on. A test that wants a private instance, or one with no mail, says so in one line.
     */
    fun setServer(
        registration: String = serverRegistration,
        email: Boolean = serverEmail,
        drafts: Boolean = serverDrafts,
        generic: Boolean = serverGeneric,
        receipts: Boolean = serverReceipts,
    ) {
        serverRegistration = registration
        serverEmail = email
        serverDrafts = drafts
        serverGeneric = generic
        serverReceipts = receipts
    }

    private fun serverJson(): JsonObject =
        buildJsonObject {
            put("version", "0.11.0")
            put("registration", serverRegistration)
            put("email", serverEmail)
            // `ai` is a required field of ServerInfo, so a fake that left it out would be a
            // document no real server sends. All five false is the shape of a server with no
            // provider configured, which is what this fake is by default; a test that wants one
            // with drafts says so through [setServer].
            putJsonObject("ai") {
                put("drafts", serverDrafts)
                put("ask", false)
                // Published and answering 501 until the search PR lands, so the fake says what a
                // real server of this version says: the flag follows the route, not the intent.
                put("smart_search", false)
                // `ai.find` (#342), on the same rule: false until the find lane reads it, and
                // present because the generated `AiInfo` marks it `@Required`.
                put("find", false)
                put("generic", serverGeneric)
                // `ai.actions` (#460): off, as on a server whose ask proposes nothing; present
                // because the generated `AiInfo` marks it `@Required`.
                put("actions", false)
                // #377: whether receipts are read here, and which inputs -- the receipt API's own `INPUTS`.
                put("receipts", serverReceipts)
                putJsonObject("receipt_inputs") {
                    put("photo", "off")
                    put("pdf", true)
                    put("text", true)
                    put("max_lines", 40)
                }
            }
            serverLegal?.let { put("legal", it) }
        }

    /**
     * `GET /server`'s `legal`, the operator's own links. Null leaves the key out, which is a server older than
     * the field; a test about a self-hosted server sets the object it sends.
     */
    var serverLegal: JsonObject? = null

    /** Counts requests and nothing else: the ids are `fake-req-1`, `fake-req-2`, … whatever a test seeded. */
    private var sequence = 0

    /** Counts model entities, apart from [sequence], so seeding never shifts a request id. */
    private var ids = 0

    /** Counts generated tags, so `tags/generate` mints `tt-aaaaaaaaaaaaaaab`, `…ac`, … in order. */
    private var minted = 0

    /**
     * What the real API reads from `TALDRO_PUBLIC_UI_URL`. Non-null by default so a test exercising the label
     * path sees the link a printed QR actually carries; set it to null for a server that has none.
     */
    var publicUiUrl: String? = "https://ui.example"

    /**
     * The model's own reader and writer: every `decode` below and every recorded request body goes through it.
     * It is deliberately not `TaldroClient.json` — the fake must stay usable without a client — and it is
     * lenient in the same two ways, so a generated model with a field the fake does not emit still decodes.
     */
    private val modelJson =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    val requests: List<Recorded> get() = recorded.toList()

    /**
     * The last request to one exact route. Fails loudly rather than answering null: a test that asserts on
     * a request that was never made wants to read "nothing asked POST /inventories/import", not an NPE.
     */
    fun lastRequest(
        method: String,
        path: String,
    ): Recorded =
        recorded.lastOrNull { it.method == method.uppercase() && it.path == canon(path) }
            ?: error(
                "no ${method.uppercase()} ${canon(path)} was made; the fake saw " +
                    recorded.joinToString { "${it.method} ${it.path}" },
            )

    /** How many requests reached one exact route. Zero is the assertion "nothing was sent". */
    fun count(
        method: String,
        path: String,
    ): Int = recorded.count { it.method == method.uppercase() && it.path == canon(path) }

    /**
     * The handler runs on [Dispatchers.Unconfined], in the coroutine that sent the request, and the answer
     * resumes the caller on the caller's own dispatcher: in a test, once `advanceUntilIdle()` returns, every
     * request the scheduler's work sent has been answered. A [gate] still holds its request until the test
     * completes [Gate.release].
     */
    val engine: HttpClientEngine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Unconfined
                addHandler { request -> handle(request) }
            },
        )

    fun clearRequests() {
        recorded.clear()
    }

    /** Recorded requests as `"GET /me"`, in order. */
    fun calls(): List<String> = recorded.map { "${it.method} ${it.path}" }

    // ---------------------------------------------------------------- model

    fun addUser(
        email: String,
        password: String = "correct horse",
        displayName: String = email.substringBefore('@'),
        verified: Boolean = true,
    ): FakeUser {
        val user =
            FakeUser(
                nextId("usr"),
                email.trim().lowercase(),
                password,
                displayName,
                "tal_${nextId("tok")}",
                verified,
            )
        usersModel += user
        return user
    }

    fun addInventory(
        name: String,
        owner: FakeUser,
    ): InventorySummary {
        val inv = Inv(nextId("inv"), name, clock.now(), clock.now())
        inventoriesModel += inv
        membershipsModel += Membership(inv.id, owner.id, "owner")
        return decode(InventorySummary.serializer(), inventoryJson(inv, owner.id))
    }

    fun addMember(
        inventoryId: String,
        user: FakeUser,
        role: String,
    ) {
        val existing = membershipsModel.firstOrNull { it.inventoryId == inventoryId && it.userId == user.id }
        if (existing != null) existing.role = role else membershipsModel += Membership(inventoryId, user.id, role)
    }

    fun addInvite(
        inventoryId: String,
        role: String = "editor",
        expiresAt: Instant? = null,
        maxUses: Int? = null,
    ): JsonObject {
        val invite =
            InviteRow(
                id = nextId("inv8"),
                inventoryId = inventoryId,
                code = nextId("CODE").uppercase(),
                role = role,
                expiresAt = expiresAt,
                maxUses = maxUses,
                uses = 0,
                createdAt = clock.now(),
            )
        invitesModel += invite
        return inviteJson(invite)
    }

    @Suppress("LongParameterList")
    fun addItem(
        inventoryId: String,
        name: String,
        parentId: String? = null,
        tags: List<String> = emptyList(),
        quantity: Int = 1,
        properties: Map<String, String> = emptyMap(),
        withImage: Boolean = false,
        number: String? = null,
    ): ItemDto {
        val row =
            Row(
                id = nextId("itm"),
                inventoryId = inventoryId,
                parentId = parentId,
                name = name,
                description = "",
                quantity = quantity,
                tags = tags.toMutableList(),
                properties = properties.toMutableMap(),
                image = withImage,
                number = number,
                deletedAt = null,
                deletionId = null,
                createdAt = clock.now(),
                updatedAt = clock.now(),
            )
        itemsModel += row
        clock.advance(1.milliseconds)
        return decode(ItemDto.serializer(), itemJson(row))
    }

    /**
     * Retires a string in an inventory, as a purge does (API section 9): the number row stays, with nothing
     * holding it. Tests call this directly because nothing in these fixtures purges.
     */
    fun retireNumber(
        inventoryId: String,
        number: String,
    ) {
        retiredNumbers += inventoryId to number
    }

    /** The inventory's counter, so a test can prove a save did not wind it back. */
    fun inventoryNextNumber(inventoryId: String): Int = inventoriesModel.first { it.id == inventoryId }.nextNumber

    /** The inventory's three numbering settings, for a fixture that wants a non-default one. */
    fun setNumbering(
        inventoryId: String,
        numbering: String = "auto",
        nextNumber: Int = 0,
        reuseNumbers: Boolean = false,
    ) {
        val inv = inventoriesModel.first { it.id == inventoryId }
        inv.numbering = numbering
        inv.nextNumber = nextNumber
        inv.reuseNumbers = reuseNumbers
    }

    /** Stamps `deleted_at` and one fresh `deletion_id` on the item and every live descendant. */
    fun trashItem(
        inventoryId: String,
        itemId: String,
    ) {
        val deletionId = nextId("del")
        val now = clock.now()
        subtree(inventoryId, itemId).filter { it.deletedAt == null }.forEach { row ->
            row.deletedAt = now
            row.deletionId = deletionId
            row.updatedAt = now
        }
        clock.advance(1.milliseconds)
    }

    /** Current state of one item, trashed included; null when it was purged or never existed. */
    fun item(
        inventoryId: String,
        itemId: String,
    ): ItemDto? = row(inventoryId, itemId)?.let { decode(ItemDto.serializer(), itemJson(it)) }

    fun items(inventoryId: String): List<ItemDto> =
        itemsModel
            .filter { it.inventoryId == inventoryId }
            .sortedBy { it.id }
            .map { decode(ItemDto.serializer(), itemJson(it)) }

    fun userDto(user: FakeUser): UserDto = decode(UserDto.serializer(), userJson(user))

    fun revokeToken(token: String) {
        revokedTokens += token
    }

    // ------------------------------------------------------- canned answers

    /** Canned answer for one exact route (no query), replacing the model for it. */
    fun respond(
        method: String,
        path: String,
        status: Int,
        body: JsonElement?,
    ) {
        canned[key(method, path)] = status to body
    }

    /**
     * A canned answer for the NEXT request to this route, consumed in arrival order. See [cannedOnce]; use it
     * when two requests to one path must answer differently, which [respond] alone cannot express.
     */
    fun respondOnce(
        method: String,
        path: String,
        status: Int,
        body: JsonElement?,
    ) {
        cannedOnce.getOrPut(key(method, path)) { mutableListOf() } += status to body
    }

    /**
     * A canned answer that is a body of bytes, for the one route whose success is not a document:
     * `GET /inventories/{inv}/export` streams an archive. Registered separately from [respond] so
     * that neither answer has to pretend to be the other, and checked first for the same reason.
     */
    fun respondBytes(
        method: String,
        path: String,
        bytes: ByteArray,
        contentType: String = "application/zip",
        status: Int = 200,
    ) {
        cannedBytes[key(method, path)] = Triple(status, bytes, contentType)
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

    /**
     * Suspends the handler by [by] before it answers, for ordering tests. The engine runs on
     * [Dispatchers.Unconfined], which is not a `Delay`, so this waits in real time and not on the test
     * scheduler: keep it to a few milliseconds, and reach for [gate] when a test wants to hold a request
     * open until it says so.
     */
    fun delay(
        method: String,
        pathPrefix: String,
        by: Duration,
    ) {
        delays += Delayed(method.uppercase(), canon(pathPrefix), by)
    }

    /**
     * The next matching request completes [Gate.arrived] and suspends until [Gate.release] completes; the gate
     * is consumed by that one request. Pass `exact = true` when a prefix would also catch a longer path the
     * same call makes — the listing versus `…/items/{id}` is the case `ItemRepositoryTest` hits.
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

    // ------------------------------------------------------------ plumbing

    private fun key(
        method: String,
        path: String,
    ) = "${method.uppercase()} ${canon(path)}"

    /** The canonical spelling of a path: no `/api/v1`, exactly one leading slash. */
    private fun canon(path: String) = "/" + path.removePrefix(API_PREFIX).trimStart('/')

    private fun bodyOf(request: HttpRequestData): JsonElement? {
        val text = (request.body as? TextContent)?.text ?: return null
        return runCatching { modelJson.parseToJsonElement(text) }.getOrNull()
    }

    /**
     * Everything about one request, read once, on arrival. Its own function because [handle] was already
     * at detekt's length limit and because "what the fake saw" is one idea: the JSON, the bytes, the
     * content type, the bearer and the deadline the client attached.
     */
    private suspend fun record(
        request: HttpRequestData,
        method: String,
        path: String,
        requestId: String,
    ): Recorded =
        Recorded(
            method = method,
            path = path,
            query =
                request.url.parameters
                    .entries()
                    .associate { it.key to it.value.first() },
            body = bodyOf(request),
            bearer = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer "),
            requestId = requestId,
            bodyBytes = bytesOf(request),
            contentType = request.body.contentType?.toString() ?: request.headers[HttpHeaders.ContentType],
            requestTimeoutMillis = request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis,
            socketTimeoutMillis = request.getCapabilityOrNull(HttpTimeoutCapability)?.socketTimeoutMillis,
        )

    /**
     * The bytes of the body, whatever shape it took. [bodyOf] reads only `TextContent`, so a binary POST --
     * the import archive, streamed through a write channel -- recorded as `null` and could not be asserted
     * at all: a client that uploaded the wrong bytes, or padded them, would have passed.
     *
     * `OutgoingContent.toByteArray()` is `ktor-client-mock`'s own helper and handles all three content
     * shapes, the write channel included. An empty body is `null` rather than an empty array, so "no body"
     * and "a zero-byte body" stay different facts.
     */
    private suspend fun bytesOf(request: HttpRequestData): ByteArray? =
        runCatching { request.body.toByteArray() }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun nextId(prefix: String): String {
        ids += 1
        return "$prefix-" + ids.toString().padStart(6, '0')
    }

    private fun <T> decode(
        serializer: kotlinx.serialization.KSerializer<T>,
        element: JsonElement,
    ): T = modelJson.decodeFromString(serializer, element.toString())

    private fun row(
        inventoryId: String,
        itemId: String,
    ): Row? = itemsModel.firstOrNull { it.inventoryId == inventoryId && it.id == itemId }

    /**
     * What the API's `GET`, `PATCH` and `DELETE …/items/{id}` see: live items only, so a trashed one is a 404
     * naming the item. Restore, purge, the image route and both lookups read [row] and see trashed items too.
     */
    private fun liveRow(
        inventoryId: String,
        itemId: String,
    ): Row? = row(inventoryId, itemId)?.takeIf { it.deletedAt == null }

    /** The API's image version: nanoseconds, so two writes inside one second never share a `?v=` or an ETag. */
    private fun version(row: Row): Long =
        row.updatedAt.epochSeconds * NANOS_PER_SECOND + row.updatedAt.nanosecondsOfSecond

    private fun subtree(
        inventoryId: String,
        itemId: String,
    ): List<Row> {
        val out = mutableListOf<Row>()
        val start = row(inventoryId, itemId) ?: return out
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            out += next
            queue += itemsModel.filter { it.inventoryId == inventoryId && it.parentId == next.id }
        }
        return out
    }

    private fun childCount(row: Row): Int =
        itemsModel.count { it.inventoryId == row.inventoryId && it.parentId == row.id && it.deletedAt == null }

    private fun roleOf(
        inventoryId: String,
        userId: String,
    ): String? = membershipsModel.firstOrNull { it.inventoryId == inventoryId && it.userId == userId }?.role

    private fun inventoryJson(
        inv: Inv,
        userId: String,
    ): JsonObject =
        buildJsonObject {
            put("id", inv.id)
            put("name", inv.name)
            put("role", roleOf(inv.id, userId) ?: "viewer")
            put("item_count", itemsModel.count { it.inventoryId == inv.id && it.deletedAt == null })
            put("numbering", inv.numbering)
            put("next_number", inv.nextNumber)
            put("reuse_numbers", inv.reuseNumbers)
            put("created_at", inv.createdAt.toString())
            put("updated_at", inv.updatedAt.toString())
        }

    private fun userJson(user: FakeUser): JsonObject =
        buildJsonObject {
            put("id", user.id)
            put("email", user.email)
            put("display_name", user.displayName)
            put("created_at", clock.now().toString())
            // The document declares this nullable, and null is the fact the banner exists for: a client that
            // read an absent field as "unconfirmed" would nag every account on a server one release behind.
            put("email_verified_at", if (user.verified) JsonPrimitive(ACCOUNT_TS) else JsonNull)
        }

    private fun inviteJson(invite: InviteRow): JsonObject =
        buildJsonObject {
            put("id", invite.id)
            put("code", invite.code)
            put("role", invite.role)
            put("expires_at", invite.expiresAt?.toString())
            put("max_uses", invite.maxUses)
            put("uses", invite.uses)
            put("created_at", invite.createdAt.toString())
        }

    private fun imageJson(row: Row): JsonObject {
        val base = "/api/v1/inventories/${row.inventoryId}/items/${row.id}/image?v=${version(row)}"
        return buildJsonObject {
            put("url", base)
            put("thumb_url", "$base&size=thumb")
            put("mime", "image/jpeg")
            put("size", IMAGE_BYTES.size)
            put("width", 800)
            put("height", 600)
            put("updated_at", row.updatedAt.toString())
        }
    }

    private fun itemJson(row: Row): JsonObject =
        buildJsonObject {
            put("id", row.id)
            put("inventory_id", row.inventoryId)
            put("parent_id", row.parentId)
            put("name", row.name)
            put("description", row.description)
            put("quantity", row.quantity)
            put("tags", JsonArray(row.tags.map { JsonPrimitive(it) }))
            putJsonObject("properties") { row.properties.forEach { (k, v) -> put(k, v) } }
            put("image", if (row.image) imageJson(row) else JsonNull)
            put("number", row.number)
            put("child_count", childCount(row))
            put("deleted_at", row.deletedAt?.toString())
            put("created_at", row.createdAt.toString())
            put("updated_at", row.updatedAt.toString())
        }

    private fun detailJson(row: Row): JsonObject {
        val ancestors = mutableListOf<Row>()
        var parent = row.parentId?.let { this.row(row.inventoryId, it) }
        var hops = 0
        while (parent != null && hops < PATH_DEPTH) {
            ancestors += parent
            parent = parent.parentId?.let { this.row(row.inventoryId, it) }
            hops += 1
        }
        val path =
            buildJsonArray {
                ancestors.reversed().forEach { entry ->
                    add(
                        buildJsonObject {
                            put("id", entry.id)
                            put("name", entry.name)
                        },
                    )
                }
            }
        return JsonObject(itemJson(row) + ("path" to path))
    }

    // -------------------------------------------------------------- routing

    @Suppress("LongParameterList")
    private class Req(
        val method: String,
        val segments: List<String>,
        val query: Map<String, String>,
        val body: JsonElement?,
        val caller: FakeUser?,
        val requestId: String,
        val ifNoneMatch: String?,
    )

    /**
     * Task 2's order, unchanged: record, gate, delay, fault, revoked token, canned answer. Only what reaches the
     * end is new — the model answers it instead of a 404 for a route nothing registered.
     */
    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val method = request.method.value.uppercase()
        val path = canon(request.url.encodedPath)
        sequence += 1
        val requestId = "fake-req-$sequence"
        val entry = record(request, method, path, requestId)
        recorded += entry
        val query = entry.query
        val body = entry.body
        val bearer = entry.bearer
        // Popped HERE, on arrival, not below with the sticky answers: see [cannedOnce].
        val once = cannedOnce[key(method, path)]?.removeFirstOrNull()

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
                    return error(envelope.status, envelope.code, envelope.message, requestId, envelope.details)
                }
            }
        }
        if (bearer != null && bearer in revokedTokens) {
            return error(401, "unauthorized", "Your session ended", requestId)
        }
        cannedBytes[key(method, path)]?.let { (status, bytes, contentType) ->
            return respond(
                content = ByteReadChannel(bytes),
                status = HttpStatusCode.fromValue(status),
                headers =
                    Headers.build {
                        append(HttpHeaders.ContentType, contentType)
                        append("x-request-id", requestId)
                    },
            )
        }
        once?.let { (status, answer) -> return json(HttpStatusCode.fromValue(status), answer, requestId) }
        canned[key(method, path)]?.let { (status, answer) ->
            return json(HttpStatusCode.fromValue(status), answer, requestId)
        }
        // The model routes on decoded segments, so a tag sent through `encodeURLPathPart()` is one segment.
        val segments =
            path
                .trim('/')
                .split('/')
                .filter { it.isNotEmpty() }
                .map { it.decodeURLPart() }
        val caller = usersModel.firstOrNull { it.token == bearer }
        return route(Req(method, segments, query, body, caller, requestId, request.headers[HttpHeaders.IfNoneMatch]))
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun MockRequestHandleScope.route(req: Req): HttpResponseData {
        val s = req.segments
        val anonymous =
            (s.size == 2 && s[0] == "auth" && (s[1] == "register" || s[1] == "login" || s[1] == "forgot")) ||
                s == listOf("server") ||
                (req.method == "GET" && s.size == 2 && s[0] == "invites")
        // The API's answer to a token it never issued, canned-login tokens such as `tal_new` included.
        if (!anonymous && req.caller == null) {
            return error(401, "unauthorized", "Missing or unknown bearer token", req.requestId)
        }
        return when {
            s == listOf("server") && req.method == "GET" ->
                json(HttpStatusCode.OK, serverJson(), req.requestId)
            // The uniform answer IS the rule (design, "Password reset"): 202 whether or not the address has an
            // account, is verified, or was even parsable. A fake that answered 404 for an unknown address
            // would let a client ship the leak this endpoint exists to prevent. A test that wants the 429 or
            // the 503 registers a `fail(...)` for them.
            s == listOf("auth", "forgot") && req.method == "POST" ->
                json(HttpStatusCode.Accepted, null, req.requestId)
            s == listOf("auth", "register") && req.method == "POST" -> register(req)
            s == listOf("auth", "login") && req.method == "POST" -> login(req)
            s == listOf("auth", "logout") && req.method == "POST" -> {
                revokedTokens += req.caller!!.token
                json(HttpStatusCode.NoContent, null, req.requestId)
            }
            s == listOf("me") && req.method == "GET" -> json(HttpStatusCode.OK, userJson(req.caller!!), req.requestId)
            s.size == 2 && s[0] == "lookup" && req.method == "GET" -> lookupEverywhere(req, s[1])
            s == listOf("inventories") && req.method == "GET" -> {
                val mine = inventoriesModel.filter { roleOf(it.id, req.caller!!.id) != null }.sortedBy { it.name }
                json(HttpStatusCode.OK, JsonArray(mine.map { inventoryJson(it, req.caller!!.id) }), req.requestId)
            }
            s == listOf("inventories") && req.method == "POST" -> {
                val name =
                    (req.body as? JsonObject)
                        ?.get("name")
                        ?.jsonPrimitive
                        ?.contentOrNull
                        .orEmpty()
                if (name.isBlank()) {
                    validation(listOf("name" to "must not be empty"), req.requestId)
                } else {
                    val created = addInventory(name, req.caller!!)
                    val inv = inventoriesModel.first { it.id == created.id }
                    json(HttpStatusCode.Created, inventoryJson(inv, req.caller.id), req.requestId)
                }
            }
            s.size == 2 && s[0] == "invites" && req.method == "GET" -> previewInvite(req, s[1])
            s.size == 3 && s[0] == "invites" && s[2] == "accept" && req.method == "POST" -> acceptInvite(req, s[1])
            s.size >= 2 && s[0] == "inventories" -> inInventory(req, s[1], s.drop(2))
            else -> notFound("route", req.requestId)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun MockRequestHandleScope.inInventory(
        req: Req,
        inv: String,
        rest: List<String>,
    ): HttpResponseData {
        val role =
            roleOf(inv, req.caller!!.id)
                ?: return notFound("inventory", req.requestId)
        val writing = req.method != "GET"
        if (writing && role == "viewer" && rest.firstOrNull() != "members") {
            return error(403, "forbidden", "You can only view this inventory", req.requestId)
        }
        return when {
            rest.isEmpty() && req.method == "PATCH" -> updateInventory(req, inv, role)
            rest == listOf("members") && req.method == "GET" -> members(req, inv)
            rest.size == 2 && rest[0] == "members" && req.method == "DELETE" -> removeMember(req, inv, rest[1])
            rest == listOf("items") && req.method == "GET" -> listItems(req, inv)
            rest == listOf("items") && req.method == "POST" -> createItem(req, inv)
            rest.size == 2 && rest[0] == "items" && req.method == "GET" ->
                liveRow(inv, rest[1])?.let { json(HttpStatusCode.OK, detailJson(it), req.requestId) }
                    ?: notFound("item", req.requestId)
            rest.size == 2 && rest[0] == "items" && req.method == "PATCH" -> updateItem(req, inv, rest[1])
            rest.size == 2 && rest[0] == "items" && req.method == "DELETE" -> deleteItem(req, inv, rest[1])
            rest.size == 3 && rest[0] == "items" && rest[2] == "restore" && req.method == "POST" ->
                restoreItem(req, inv, rest[1])
            rest.size == 4 && rest[0] == "items" && rest[2] == "tags" && rest[3] == "generate" &&
                req.method == "POST" -> generateTag(req, inv, rest[1])
            rest.size == 3 && rest[0] == "items" && rest[2] == "image" && req.method == "GET" ->
                image(req, inv, rest[1])
            rest == listOf("trash") && req.method == "GET" -> listTrash(req, inv)
            rest == listOf("trash") && req.method == "DELETE" -> {
                itemsModel.removeAll { it.inventoryId == inv && it.deletedAt != null }
                json(HttpStatusCode.NoContent, null, req.requestId)
            }
            rest.size == 2 && rest[0] == "trash" && req.method == "DELETE" -> purge(req, inv, rest[1])
            rest.size == 2 && rest[0] == "lookup" && req.method == "GET" -> lookupHere(req, inv, rest[1])
            else -> notFound("route", req.requestId)
        }
    }

    private fun MockRequestHandleScope.register(req: Req): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val email =
            obj["email"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                ?.lowercase()
                .orEmpty()
        val password = obj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val code =
            obj["invite_code"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        if (usersModel.any { it.email == email }) {
            return error(409, "email_taken", "That email is already registered", req.requestId)
        }
        // The API's order: the first account bootstraps its own Home and ignores any code; after that an absent
        // or blank code is a 422 on `invite_code` and an unknown one a 404 naming the invite.
        val invite =
            if (usersModel.isEmpty()) {
                null
            } else {
                val wanted = code ?: return validation(listOf("invite_code" to "is required"), req.requestId)
                invitesModel.firstOrNull { it.code.equals(wanted, ignoreCase = true) }
                    ?: return notFound("invite", req.requestId)
            }
        val user = addUser(email, password, displayName)
        val inventoryId =
            if (invite != null) {
                invite.uses += 1
                addMember(invite.inventoryId, user, invite.role)
                invite.inventoryId
            } else {
                addInventory("Home", user).id
            }
        val inv = inventoriesModel.first { it.id == inventoryId }
        return json(
            HttpStatusCode.Created,
            buildJsonObject {
                put("token", user.token)
                put("user", userJson(user))
                put("inventory", inventoryJson(inv, user.id))
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.login(req: Req): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val email =
            obj["email"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                ?.lowercase()
                .orEmpty()
        val password = obj["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val user =
            usersModel.firstOrNull { it.email == email && it.password == password }
                ?: return error(401, "invalid_credentials", "Email or password is wrong", req.requestId)
        revokedTokens -= user.token
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("token", user.token)
                put("user", userJson(user))
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.previewInvite(
        req: Req,
        code: String,
    ): HttpResponseData {
        val invite =
            invitesModel.firstOrNull { it.code.equals(code, ignoreCase = true) }
                ?: return notFound("invite", req.requestId)
        val expired =
            invite.expiresAt?.let { it <= clock.now() } == true ||
                (invite.maxUses != null && invite.uses >= invite.maxUses)
        if (expired) return error(410, "invite_expired", "That invite is used up", req.requestId)
        val inv = inventoriesModel.first { it.id == invite.inventoryId }
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("inventory_name", inv.name)
                put("role", invite.role)
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.acceptInvite(
        req: Req,
        code: String,
    ): HttpResponseData {
        val invite =
            invitesModel.firstOrNull { it.code.equals(code, ignoreCase = true) }
                ?: return notFound("invite", req.requestId)
        if (roleOf(invite.inventoryId, req.caller!!.id) == null) {
            invite.uses += 1
            addMember(invite.inventoryId, req.caller, invite.role)
        }
        val inv = inventoriesModel.first { it.id == invite.inventoryId }
        return json(HttpStatusCode.OK, inventoryJson(inv, req.caller.id), req.requestId)
    }

    private fun MockRequestHandleScope.members(
        req: Req,
        inv: String,
    ): HttpResponseData {
        val rows =
            membershipsModel.filter { it.inventoryId == inv }.mapNotNull { membership ->
                usersModel.firstOrNull { it.id == membership.userId }?.let { user ->
                    buildJsonObject {
                        put("user_id", user.id)
                        put("email", user.email)
                        put("display_name", user.displayName)
                        put("role", membership.role)
                        put("joined_at", clock.now().toString())
                    }
                }
            }
        return json(HttpStatusCode.OK, JsonArray(rows), req.requestId)
    }

    private fun MockRequestHandleScope.removeMember(
        req: Req,
        inv: String,
        userId: String,
    ): HttpResponseData {
        val membership =
            membershipsModel.firstOrNull { it.inventoryId == inv && it.userId == userId }
                ?: return notFound("member", req.requestId)
        val owners = membershipsModel.count { it.inventoryId == inv && it.role == "owner" }
        if (membership.role == "owner" && owners == 1 && membershipsModel.count { it.inventoryId == inv } > 1) {
            return error(
                409,
                "last_owner",
                "Make someone else an owner first",
                req.requestId,
                buildJsonObject { put("inventory_ids", buildJsonArray { add(JsonPrimitive(inv)) }) },
            )
        }
        membershipsModel.remove(membership)
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.listItems(
        req: Req,
        inv: String,
    ): HttpResponseData {
        val limit = req.query["limit"]?.toIntOrNull() ?: DEFAULT_LIMIT
        if (limit !in 1..1000) return validation(listOf("limit" to "must be between 1 and 1000"), req.requestId)
        val parent = req.query["parent"]
        val needle =
            req.query["q"]
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotEmpty() }
        val cursor = req.query["cursor"]
        val matching =
            itemsModel
                .asSequence()
                .filter { it.inventoryId == inv && it.deletedAt == null }
                .filter {
                    when (parent) {
                        null -> true
                        "root" -> it.parentId == null
                        else -> it.parentId == parent
                    }
                }.filter { row ->
                    needle == null ||
                        row.name.lowercase().contains(needle) ||
                        row.description.lowercase().contains(needle)
                }.sortedBy { it.id }
                .filter { cursor == null || it.id > cursor }
                .toList()
        val page = matching.take(limit)
        val next = if (matching.size > limit) page.lastOrNull()?.id else null
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put("items", JsonArray(page.map { itemJson(it) }))
                put("next_cursor", next)
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.createItem(
        req: Req,
        inv: String,
    ): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val name =
            obj["name"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.trim()
                .orEmpty()
        if (name.isEmpty()) return validation(listOf("name" to "must be 1 to 200 characters"), req.requestId)
        val parentId = obj["parent_id"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        val liveParent = itemsModel.any { it.inventoryId == inv && it.id == parentId && it.deletedAt == null }
        if (parentId != null && !liveParent) {
            return validation(listOf("parent_id" to "must reference a live item"), req.requestId)
        }
        val tags = obj["tags"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val asked =
            obj["number"]
                ?.takeIf { it !is JsonNull }
                ?.jsonPrimitive
                ?.content
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        refuseStrings(req, inv, tags, asked)?.let { return it }
        yieldTags(inv, tags + listOfNotNull(asked), toId = null)
        // API section 9: `number` absent walks the counter when the inventory numbers automatically, and does
        // nothing when it does not. A given one is simply taken and the counter is left alone. When the walk
        // finds nothing free up to 999-999 the create fails AS A WHOLE with 409 `numbers_exhausted` — only on
        // an inventory that numbers automatically, since one that does not was never asking for a number. A
        // non-null `asked` is its own number, so a null here already means the counter was the one that walked.
        val number = asked ?: nextFreeNumber(inv)
        if (number == null && numbersAutomatic(inv)) {
            return error(
                409,
                "numbers_exhausted",
                "this inventory has used every number up to 999-999",
                req.requestId,
            )
        }
        val created =
            addItem(
                inventoryId = inv,
                name = name,
                parentId = parentId,
                tags = tags,
                quantity = obj["quantity"]?.jsonPrimitive?.int ?: 1,
                properties = obj["properties"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
                withImage = obj["image"]?.takeIf { it !is JsonNull } != null,
                number = number,
            )
        val row = itemsModel.first { it.id == created.id }
        row.description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return json(HttpStatusCode.Created, itemJson(row), req.requestId)
    }

    /**
     * Everything the API refuses about the STRINGS a create carries, before anything is written: a live holder
     * of any of them is a 409 `tag_taken`, a retired number among them a 409 `number_retired`, and one string
     * sent as both the number and a tag a 422 naming `number` (API section 9). Null when the create may go on.
     *
     * Its own function because `createItem` was one branch off detekt's complexity ceiling, and because these
     * three are one question — "may these strings be claimed here" — asked of one list.
     */
    private fun MockRequestHandleScope.refuseStrings(
        req: Req,
        inv: String,
        tags: List<String>,
        asked: String?,
    ): HttpResponseData? {
        val claimed = tags + listOfNotNull(asked)
        liveHolderOf(inv, claimed, exceptId = null)?.let { (tag, holder) ->
            return tagTaken(tag, holder.id, req.requestId)
        }
        retiredAmong(inv, claimed)?.let { return numberRetired(it, req.requestId) }
        if (asked != null && asked in tags) {
            return validation(listOf("number" to "must not also be a tag"), req.requestId)
        }
        return null
    }

    /**
     * The LIVE holder of one of [tags] other than [exceptId], and which tag it holds. Only a live holder stops
     * a write: API #106 makes `(inventory_id, tag)` a row that a TRASHED holder yields, so `tag_taken` names
     * a live item or nothing. `order by (deleted_at is not null), tag` in the real query means a live holder
     * sorts first; here the trashed ones are simply not candidates.
     */
    private fun liveHolderOf(
        inventoryId: String,
        tags: List<String>,
        exceptId: String?,
    ): Pair<String, Row>? {
        tags.sorted().forEach { tag ->
            val holder =
                itemsModel.firstOrNull {
                    it.inventoryId == inventoryId && it.id != exceptId && it.deletedAt == null &&
                        (tag in it.tags || tag == it.number)
                }
            if (holder != null) return tag to holder
        }
        return null
    }

    private fun numbersAutomatic(inventoryId: String): Boolean =
        inventoriesModel.firstOrNull { it.id == inventoryId }?.numbering == "auto"

    /** The first of [strings] this inventory has RETIRED, unless it reuses numbers (API section 9). */
    private fun retiredAmong(
        inventoryId: String,
        strings: List<String>,
    ): String? {
        val inv = inventoriesModel.firstOrNull { it.id == inventoryId } ?: return null
        if (inv.reuseNumbers) return null
        return strings.firstOrNull { (inventoryId to it) in retiredNumbers }
    }

    /**
     * The counter walk of API section 9: from `next_number`, rendered `{:03}-{:03}`, skipping every string the
     * inventory already holds in any form, and `next_number` moves one past what it handed out. Null when the
     * inventory does not number automatically.
     */
    private fun nextFreeNumber(inventoryId: String): String? {
        val inv = inventoriesModel.firstOrNull { it.id == inventoryId } ?: return null
        if (inv.numbering != "auto") return null
        var n = inv.nextNumber
        while (n < COUNTER_EXHAUSTED) {
            val candidate = "${(n / 1000).toString().padStart(3, '0')}-${(n % 1000).toString().padStart(3, '0')}"
            val held =
                (inventoryId to candidate) in retiredNumbers ||
                    itemsModel.any {
                        it.inventoryId == inventoryId && (candidate in it.tags || candidate == it.number)
                    }
            if (!held) {
                inv.nextNumber = n + 1
                return candidate
            }
            n += 1
        }
        return null
    }

    /**
     * The `number` half of a `PATCH` (API section 9): a value replaces it, an explicit `null` removes it, and
     * an absent field leaves it. Returns the refusal to answer with, or null when the row was updated.
     */
    private fun MockRequestHandleScope.applyNumber(
        req: Req,
        inv: String,
        id: String,
        row: Row,
        obj: JsonObject,
    ): HttpResponseData? {
        if (!obj.containsKey("number")) return null
        val wanted =
            obj["number"]
                ?.takeIf { it !is JsonNull }
                ?.jsonPrimitive
                ?.content
                ?.trim()
        if (wanted.isNullOrEmpty()) {
            // `null` REMOVES it; the string is free again, because the item that held it still exists.
            row.number = null
            return null
        }
        liveHolderOf(inv, listOf(wanted), exceptId = id)?.let { (tag, holder) ->
            return tagTaken(tag, holder.id, req.requestId)
        }
        retiredAmong(inv, listOf(wanted))?.let { return numberRetired(it, req.requestId) }
        if (wanted in row.tags) return validation(listOf("number" to "must not also be a tag"), req.requestId)
        yieldTags(inv, listOf(wanted), toId = id)
        row.number = wanted
        return null
    }

    private fun MockRequestHandleScope.numberRetired(
        tag: String,
        requestId: String,
    ): HttpResponseData =
        error(
            409,
            "number_retired",
            "$tag belonged to an item that was deleted",
            requestId,
            buildJsonObject { put("tag", tag) },
        )

    /**
     * `PATCH /inventories/{inv}` — owner only, `name` required, the three numbering settings optional and
     * `null` for any of them a 422 naming the field (API section 9).
     */
    private fun MockRequestHandleScope.updateInventory(
        req: Req,
        inv: String,
        role: String,
    ): HttpResponseData {
        if (role != "owner") return error(403, "forbidden", "Only an owner may change this", req.requestId)
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val nulled = NUMBERING_FIELDS.filter { obj[it] is JsonNull }
        if (nulled.isNotEmpty()) return validation(nulled.map { it to "must not be null" }, req.requestId)
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()
        if (name.isNullOrEmpty()) return validation(listOf("name" to "must not be empty"), req.requestId)
        val row = inventoriesModel.firstOrNull { it.id == inv } ?: return notFound("inventory", req.requestId)
        row.name = name
        obj["numbering"]?.jsonPrimitive?.contentOrNull?.let { row.numbering = it }
        obj["next_number"]?.jsonPrimitive?.int?.let { row.nextNumber = it }
        obj["reuse_numbers"]?.jsonPrimitive?.booleanOrNull?.let { row.reuseNumbers = it }
        row.updatedAt = clock.now()
        clock.advance(1.milliseconds)
        return json(HttpStatusCode.OK, inventoryJson(row, req.caller!!.id), req.requestId)
    }

    /**
     * `POST …/items/{id}/tags/generate` (API "Fresh tags for printing"). Idempotent per item, exactly as the
     * real one is: an item that already holds a `tt-…` tag gets that one back. The mint is a counter rather
     * than randomness so a test can name the tag it expects.
     */
    private fun MockRequestHandleScope.generateTag(
        req: Req,
        inv: String,
        itemId: String,
    ): HttpResponseData {
        val row = liveRow(inv, itemId) ?: return notFound("item", req.requestId)
        if (row.tags.size >= MAX_TAGS) {
            return validation(listOf("tags" to "must have at most $MAX_TAGS tags"), req.requestId)
        }
        val tag =
            row.tags.firstOrNull { GENERATED_TAG.matches(it) } ?: mintTag().also {
                yieldTags(inv, listOf(it), toId = itemId)
                row.tags.add(it)
                row.updatedAt = clock.now()
            }
        return json(
            HttpStatusCode.Created,
            buildJsonObject {
                put("tag", tag)
                // Not `?.let { put(…) } ?: put(…)`: `put` answers the PREVIOUS value, which is null on a fresh
                // object, so the elvis fired and wrote JsonNull over the link every time.
                val base = publicUiUrl
                if (base == null) put("url", JsonNull) else put("url", "$base/t/$tag")
            },
            req.requestId,
        )
    }

    private fun mintTag(): String {
        minted += 1
        var n = minted
        val body = CharArray(GENERATED_BODY)
        for (i in GENERATED_BODY - 1 downTo 0) {
            body[i] = BASE32[n % BASE32.length]
            n /= BASE32.length
        }
        return "tt-" + body.concatToString()
    }

    /**
     * The move of API #106: every TRASHED holder of one of [tags] loses it, so the item at [toId] — or the one
     * about to be created — is the single holder. The trashed item stays in the trash, restorable, tagless,
     * which is the owner's rule: "if I create a new the old should not be found anymore."
     */
    private fun yieldTags(
        inventoryId: String,
        tags: List<String>,
        toId: String?,
    ) {
        if (tags.isEmpty()) return
        itemsModel
            .filter { it.inventoryId == inventoryId && it.id != toId && it.deletedAt != null }
            .forEach { holder ->
                holder.tags.removeAll { it in tags }
                if (holder.number in tags) holder.number = null
            }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun MockRequestHandleScope.updateItem(
        req: Req,
        inv: String,
        id: String,
    ): HttpResponseData {
        val obj = req.body as? JsonObject ?: return error(400, "bad_request", "Malformed JSON", req.requestId)
        val nulls = PROTECTED_FIELDS.filter { obj[it] is JsonNull }
        if (nulls.isNotEmpty()) return validation(nulls.map { it to "must not be null" }, req.requestId)
        val row = liveRow(inv, id) ?: return notFound("item", req.requestId)
        if (obj.containsKey("parent_id")) {
            val parentId = obj["parent_id"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            if (parentId != null) {
                val parent = row(inv, parentId)
                if (parent == null || parent.deletedAt != null) {
                    return validation(listOf("parent_id" to "must reference a live item"), req.requestId)
                }
                if (subtree(inv, id).any { it.id == parentId }) {
                    return error(409, "cycle", "That item contains this box", req.requestId)
                }
            }
            row.parentId = parentId
        }
        obj["tags"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { tags ->
            // "a tag list carrying the item's own number is a 422 on `tags`" (API section 9).
            val own = row.number
            if (own != null && own in tags && !obj.containsKey("number")) {
                return validation(listOf("tags" to "must not carry this item's own number"), req.requestId)
            }
            liveHolderOf(inv, tags, exceptId = id)?.let { (tag, holder) ->
                return tagTaken(tag, holder.id, req.requestId)
            }
            yieldTags(inv, tags, toId = id)
            row.tags = tags.toMutableList()
        }
        obj["properties"]?.jsonObject?.let { props ->
            row.properties = props.mapValues { it.value.jsonPrimitive.content }.toMutableMap()
        }
        applyNumber(req, inv, id, row, obj)?.let { return it }
        obj["name"]?.jsonPrimitive?.contentOrNull?.let { row.name = it }
        obj["description"]?.jsonPrimitive?.contentOrNull?.let { row.description = it }
        obj["quantity"]?.jsonPrimitive?.int?.let { row.quantity = it }
        // #378: relative, as the API applies it (`quantity + delta` in one statement).
        obj["quantity_delta"]?.jsonPrimitive?.int?.let { row.quantity += it }
        if (obj.containsKey("image")) row.image = obj["image"] !is JsonNull
        row.updatedAt = clock.now()
        clock.advance(1.milliseconds)
        return json(HttpStatusCode.OK, itemJson(row), req.requestId)
    }

    private fun MockRequestHandleScope.deleteItem(
        req: Req,
        inv: String,
        id: String,
    ): HttpResponseData {
        liveRow(inv, id) ?: return notFound("item", req.requestId)
        trashItem(inv, id)
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.restoreItem(
        req: Req,
        inv: String,
        id: String,
    ): HttpResponseData {
        val row = row(inv, id) ?: return notFound("item", req.requestId)
        if (row.deletedAt == null) return error(409, "not_trashed", "Item is not in the trash", req.requestId)
        val deletionId = row.deletionId
        val now = clock.now()
        subtree(inv, id).filter { it.deletionId == deletionId }.forEach { r ->
            r.deletedAt = null
            r.deletionId = null
            r.updatedAt = now
        }
        var parent = row.parentId?.let { row(inv, it) }
        while (parent != null && parent.deletedAt != null) {
            parent = parent.parentId?.let { row(inv, it) }
        }
        row.parentId = parent?.id
        clock.advance(1.milliseconds)
        return json(HttpStatusCode.OK, itemJson(row), req.requestId)
    }

    private fun MockRequestHandleScope.listTrash(
        req: Req,
        inv: String,
    ): HttpResponseData {
        val trashed = itemsModel.filter { it.inventoryId == inv && it.deletedAt != null }
        val roots =
            trashed
                .filter { candidate ->
                    val parent = candidate.parentId?.let { row(inv, it) }
                    parent == null || parent.deletedAt == null || parent.deletionId != candidate.deletionId
                }.sortedBy { it.id }
        val entries =
            roots.map { root ->
                val contains = subtree(inv, root.id).count { it.id != root.id && it.deletionId == root.deletionId }
                buildJsonObject {
                    put("item", itemJson(root))
                    put("contains", contains)
                }
            }
        return json(HttpStatusCode.OK, JsonArray(entries), req.requestId)
    }

    private fun MockRequestHandleScope.purge(
        req: Req,
        inv: String,
        id: String,
    ): HttpResponseData {
        val row = row(inv, id) ?: return notFound("item", req.requestId)
        if (row.deletedAt == null) return error(409, "not_trashed", "Item is not in the trash", req.requestId)
        val doomed = subtree(inv, id).map { it.id }.toSet()
        itemsModel.removeAll { it.inventoryId == inv && it.id in doomed }
        return json(HttpStatusCode.NoContent, null, req.requestId)
    }

    private fun MockRequestHandleScope.lookupHere(
        req: Req,
        inv: String,
        tag: String,
    ): HttpResponseData {
        val wanted = tag.trim()
        val row = itemsModel.firstOrNull { it.inventoryId == inv && (wanted in it.tags || wanted == it.number) }
        if (row != null) return json(HttpStatusCode.OK, itemJson(row), req.requestId)
        // API section 9: a retired number is a 404 that says WHY, so the client can tell "never seen" from
        // "an item held it as its number and was deleted".
        if ((inv to wanted) in retiredNumbers) {
            return error(
                404,
                "not_found",
                "Nothing here carries that",
                req.requestId,
                buildJsonObject {
                    put("resource", "tag")
                    put("reason", "retired")
                },
            )
        }
        return notFound("tag", req.requestId)
    }

    private fun MockRequestHandleScope.lookupEverywhere(
        req: Req,
        tag: String,
    ): HttpResponseData {
        val mine = inventoriesModel.filter { roleOf(it.id, req.caller!!.id) != null }.map { it.id }.toSet()
        val wanted = tag.trim()
        val matches =
            itemsModel
                .filter { it.inventoryId in mine && (wanted in it.tags || wanted == it.number) }
                .sortedBy { it.inventoryId }
        return json(
            HttpStatusCode.OK,
            buildJsonObject {
                put(
                    "matches",
                    JsonArray(
                        matches.map { row ->
                            val owner = inventoriesModel.first { it.id == row.inventoryId }
                            buildJsonObject {
                                put("inventory", inventoryJson(owner, req.caller!!.id))
                                put("item", itemJson(row))
                            }
                        },
                    ),
                )
            },
            req.requestId,
        )
    }

    private fun MockRequestHandleScope.image(
        req: Req,
        inv: String,
        id: String,
    ): HttpResponseData {
        val row = row(inv, id)?.takeIf { it.image } ?: return notFound("image", req.requestId)
        val etag = "\"${version(row)}\""
        val headers =
            Headers.build {
                append(HttpHeaders.ETag, etag)
                append(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
                append("x-request-id", req.requestId)
            }
        if (req.ifNoneMatch == etag) {
            return respond(content = ByteArray(0), status = HttpStatusCode.NotModified, headers = headers)
        }
        return respond(
            content = IMAGE_BYTES,
            status = HttpStatusCode.OK,
            headers =
                Headers.build {
                    appendAll(headers)
                    append(HttpHeaders.ContentType, "image/jpeg")
                },
        )
    }

    private fun MockRequestHandleScope.json(
        status: HttpStatusCode,
        body: JsonElement?,
        requestId: String,
    ): HttpResponseData =
        respond(
            content = body?.toString() ?: "",
            status = status,
            headers =
                Headers.build {
                    if (body != null) append(HttpHeaders.ContentType, "application/json")
                    append("x-request-id", requestId)
                },
        )

    private fun MockRequestHandleScope.error(
        status: Int,
        code: String,
        message: String,
        requestId: String,
        details: JsonElement? = null,
    ): HttpResponseData =
        json(
            HttpStatusCode.fromValue(status),
            buildJsonObject {
                putJsonObject("error") {
                    put("code", code)
                    put("message", message)
                    put("details", details ?: JsonNull)
                    put("request_id", requestId)
                }
            },
            requestId,
        )

    private fun MockRequestHandleScope.notFound(
        resource: String,
        requestId: String,
    ): HttpResponseData =
        error(404, "not_found", "No such $resource", requestId, buildJsonObject { put("resource", resource) })

    private fun MockRequestHandleScope.tagTaken(
        tag: String,
        holderId: String,
        requestId: String,
    ): HttpResponseData =
        error(
            409,
            "tag_taken",
            "That tag is already on another item",
            requestId,
            buildJsonObject {
                put("tag", tag)
                put("item_id", holderId)
            },
        )

    private fun MockRequestHandleScope.validation(
        fields: List<Pair<String, String>>,
        requestId: String,
    ): HttpResponseData =
        error(
            422,
            "validation_failed",
            "Some fields are invalid",
            requestId,
            buildJsonArray {
                fields.forEach { (field, message) ->
                    add(
                        buildJsonObject {
                            put("field", field)
                            put("message", message)
                        },
                    )
                }
            },
        )

    private companion object {
        const val API_PREFIX = "/api/v1"
        const val PATH_DEPTH = 64
        const val DEFAULT_LIMIT = 100
        const val NANOS_PER_SECOND = 1_000_000_000L
        val IMAGE_BYTES = ByteArray(64) { it.toByte() }
        val PROTECTED_FIELDS = listOf("name", "description", "quantity", "tags", "properties")

        /** `null` for any of these on `PATCH /inventories/{inv}` is a 422 naming the field (API section 9). */
        val NUMBERING_FIELDS = listOf("name", "numbering", "next_number", "reuse_numbers")

        /** One past the last number the counter can hand out. */
        const val COUNTER_EXHAUSTED = 1_000_000

        /** The API's cap on an item's tags (`items::tags::MAX_TAGS`). */
        const val MAX_TAGS = 100

        /** What `tags/generate` mints, and what it recognises as already minted. */
        const val BASE32 = "abcdefghijklmnopqrstuvwxyz234567"
        const val GENERATED_BODY = 16
        val GENERATED_TAG = Regex("^tt-[a-z2-7]{16}$")
    }
}
