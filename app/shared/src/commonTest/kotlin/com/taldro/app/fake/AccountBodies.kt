package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The Json the canned bodies are built and encoded with: the same leniency as TaldroClient.json. */
val accountJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

const val ACCOUNT_TS = "2026-09-11T00:00:00Z"

fun userBody(
    id: String,
    email: String,
    displayName: String = email.substringBefore('@'),
    /**
     * Defaults to a CONFIRMED address, because that is what every account on a mail-less server and every
     * account that predates the verification migration is, and because no fixture written before the auth
     * lane meant to describe an unconfirmed one. A test about the banner passes `null` explicitly.
     */
    emailVerifiedAt: String? = ACCOUNT_TS,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("email", email)
        put("display_name", displayName)
        put("created_at", ACCOUNT_TS)
        put("email_verified_at", if (emailVerifiedAt == null) JsonNull else JsonPrimitive(emailVerifiedAt))
    }

@Suppress("LongParameterList")
fun tokenBody(
    id: String,
    name: String,
    current: Boolean,
    lastUsedAt: String? = null,
    kind: String = "session",
    expiresAt: String? = null,
    readOnly: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("created_at", ACCOUNT_TS)
        put("last_used_at", if (lastUsedAt == null) JsonNull else JsonPrimitive(lastUsedAt))
        put("current", current)
        // The API sends all three on every token; they are required keys of the document, so a body
        // without them is one no real server sends. Parameters rather than constants, and defaulted to
        // what a full-access login session is: the token lane needs an `api` row with an expiry and the
        // read-only flag set, and every caller that predates it reads exactly as it did.
        put("kind", kind)
        put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
        put("read_only", readOnly)
    }

/** `POST /me/tokens`'s 201. The only body in the whole API that carries a bearer in plain text. */
fun createdTokenBody(
    id: String,
    name: String,
    token: String,
    expiresAt: String? = null,
    readOnly: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("token", token)
        put("kind", "api")
        put("created_at", ACCOUNT_TS)
        put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
        put("read_only", readOnly)
    }

fun memberBody(
    userId: String,
    email: String,
    role: String,
    displayName: String = email.substringBefore('@'),
): JsonObject =
    buildJsonObject {
        put("user_id", userId)
        put("email", email)
        put("display_name", displayName)
        put("role", role)
        put("joined_at", ACCOUNT_TS)
    }

@Suppress("LongParameterList")
fun inviteBody(
    id: String,
    code: String,
    role: String = "editor",
    expiresAt: String? = null,
    maxUses: Int? = null,
    uses: Int = 0,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("code", code)
        put("role", role)
        put("expires_at", if (expiresAt == null) JsonNull else JsonPrimitive(expiresAt))
        put("max_uses", if (maxUses == null) JsonNull else JsonPrimitive(maxUses))
        put("uses", uses)
        put("created_at", ACCOUNT_TS)
    }

/** An array body for a list route. */
fun bodies(vararg objects: JsonObject): JsonArray = JsonArray(objects.toList())

/**
 * One `InventorySummary` as the API answers it. The in-memory model has no `PATCH /inventories/{inv}`
 * (plan defects, item 2), so the rename case drives that route with a canned body.
 */
fun summary(inventory: InventorySummary): JsonObject =
    accountJson.encodeToJsonElement(InventorySummary.serializer(), inventory) as JsonObject

/** `GET /inventories` rebuilt from summaries the model already handed out. */
fun summaries(vararg inventories: InventorySummary): JsonArray =
    JsonArray(inventories.map { accountJson.encodeToJsonElement(InventorySummary.serializer(), it) })

/** `details` of a 409 `last_owner` (API section 11). */
fun inventoryIdsDetails(vararg inventoryIds: String): JsonObject =
    buildJsonObject { put("inventory_ids", JsonArray(inventoryIds.map { JsonPrimitive(it) })) }

/** `details` of a 422 `validation_failed` (API section 10). */
fun fieldDetails(vararg fields: Pair<String, String>): JsonArray =
    JsonArray(
        fields.map { (field, message) ->
            buildJsonObject {
                put("field", field)
                put("message", message)
            }
        },
    )
