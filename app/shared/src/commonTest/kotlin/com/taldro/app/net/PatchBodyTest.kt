package com.taldro.app.net

import com.taldro.app.api.generated.models.UpdateItem
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class PatchBodyTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    @Test
    fun only_the_fields_that_were_set_are_encoded() {
        assertEquals("""{"quantity":3}""", patchBody(json, UpdateItem(quantity = 3)).toString())
        assertEquals("""{"name":"Shelf 2"}""", patchBody(json, UpdateItem(name = "Shelf 2")).toString())
    }

    @Test
    fun parent_id_null_is_a_move_to_the_root() {
        assertEquals("""{"parent_id":null}""", patchBody(json, UpdateItem(), setOf(NullableField.PARENT_ID)).toString())
    }

    @Test
    fun image_null_removes_the_image() {
        assertEquals("""{"image":null}""", patchBody(json, UpdateItem(), setOf(NullableField.IMAGE)).toString())
    }

    @Test
    fun a_set_field_and_a_meaningful_null_travel_together() {
        val body = patchBody(json, UpdateItem(name = "Bin 4"), setOf(NullableField.PARENT_ID))
        assertEquals(listOf("name", "parent_id"), body.keys.toList())
        assertEquals("""{"name":"Bin 4","parent_id":null}""", body.toString())
    }

    @Test
    fun no_null_is_ever_sent_for_the_five_fields_the_api_rejects() {
        val body = patchBody(json, UpdateItem(name = "x", description = "y", quantity = 1))
        assertEquals(setOf("name", "description", "quantity"), body.keys)
        val rejected = listOf("name", "description", "quantity", "tags", "properties")
        for (field in rejected) {
            assertEquals(false, patchBody(json, UpdateItem()).containsKey(field), field)
        }
    }
}
