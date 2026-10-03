package com.taldro.app.net

import com.taldro.app.api.generated.models.UpdateItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** The fields of the item write model whose JSON null is a write, not an omission (API section 9). */
enum class NullableField(
    val json: String,
) {
    PARENT_ID("parent_id"),
    IMAGE("image"),

    /**
     * API section 9: "`number: null` removes the number… only `parent_id`, `image` and `number` accept `null`
     * as a value". The client's `Json` has `explicitNulls = false`, so `UpdateItem(number = null)` encodes to
     * an EMPTY object — "leave it alone" — and clearing a number has to come through here.
     */
    NUMBER("number"),

    /** #377: `purchase: null` deletes the item's purchase; an object replaces it whole; absent leaves it. */
    PURCHASE("purchase"),
}

/**
 * `write` encoded with unset fields omitted (the client's `Json` has `explicitNulls = false`), plus `nulls` written
 * as JSON null. `null` for `name`, `description`, `quantity`, `tags` or `properties` is a 422 and is never sent.
 */
fun patchBody(
    json: Json,
    write: UpdateItem,
    nulls: Set<NullableField> = emptySet(),
): JsonObject = JsonObject(json.encodeToJsonElement(write).jsonObject + nulls.associate { it.json to JsonNull })
