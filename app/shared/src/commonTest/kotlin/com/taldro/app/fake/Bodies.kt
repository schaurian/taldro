package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.UserDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The one Json the fakes decode with: the same leniency as TaldroClient.json. */
val bodyJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

const val BODY_TS = "2026-09-11T00:00:00Z"

fun inventoryJson(
    id: String,
    name: String,
    role: String = "owner",
    itemCount: Int = 0,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("role", role)
        put("item_count", itemCount)
        put("created_at", BODY_TS)
        put("updated_at", BODY_TS)
    }

fun inventory(
    id: String,
    name: String,
    role: String = "owner",
    itemCount: Int = 0,
): InventorySummary =
    bodyJson.decodeFromString(InventorySummary.serializer(), inventoryJson(id, name, role, itemCount).toString())

/**
 * `ImportSummary`, the 201 of `POST /inventories/import`: the inventory a client opens, the counts it says
 * one true sentence about, and the archive-id to item-id map each photograph is sent by afterwards. The
 * numbers are `int64` on the wire, so they are Longs here.
 */
@Suppress("LongParameterList") // One parameter per field of the answer; a holder is the same list, renamed.
fun importSummaryJson(
    id: String,
    name: String,
    items: Long,
    photos: Long,
    trashed: Long,
    ids: Map<String, String> = emptyMap(),
): JsonObject =
    buildJsonObject {
        // The inventory's own `item_count` is what the import made live, which is `items` by definition.
        put("inventory", inventoryJson(id, name, itemCount = items.toInt()))
        put("items", items)
        put("photos", photos)
        put("trashed", trashed)
        // Required in the generated model from the id-map contract on: a body without it does not decode.
        put("ids", buildJsonObject { ids.forEach { (from, to) -> put(from, to) } })
    }

fun inventoriesJson(vararg inventories: InventorySummary): JsonArray =
    JsonArray(inventories.map { inventoryJson(it.id, it.name, it.role.value, it.itemCount.toInt()) })

fun userJson(
    id: String,
    email: String,
    displayName: String = email.substringBefore('@'),
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("email", email)
        put("display_name", displayName)
        put("created_at", BODY_TS)
    }

fun user(
    id: String,
    email: String,
): UserDto = bodyJson.decodeFromString(UserDto.serializer(), userJson(id, email).toString())

fun previewJson(
    inventoryName: String,
    role: String = "editor",
): JsonObject =
    buildJsonObject {
        put("inventory_name", inventoryName)
        put("role", role)
    }

fun preview(
    inventoryName: String,
    role: String = "editor",
): InvitePreview = bodyJson.decodeFromString(InvitePreview.serializer(), previewJson(inventoryName, role).toString())

fun resourceDetails(resource: String): JsonObject = buildJsonObject { put("resource", JsonPrimitive(resource)) }
