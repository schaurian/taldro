package com.taldro.app.repo

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The item number end to end through the repository (API section 9): read back off `ItemDetail`, written as a
 * value, cleared as an explicit null, and indexed as a lookup key.
 */
class ItemNumberRepositoryTest {
    private class Fixture(
        val graph: TestGraph,
        val seeded: Seeded,
    ) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        val items get() = graph.items
        val index get() = graph.index

        fun lastBody() =
            server.requests
                .last()
                .body!!
                .jsonObject
    }

    private suspend fun fixture(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, seeded)
    }

    /**
     * `ItemDetail.toItem()` is a field-by-field copy, and it silently DROPPED `number`: every screen that got
     * its item from `GET …/items/{id}` — the whole Item screen — saw `null` on an item the server had
     * numbered. Mutation: delete `number = number` from `toItem()` and this fails with null.
     */
    @Test
    fun get_carries_the_number_off_the_detail_body() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val numbered = f.server.addItem(f.inv, "numbered", number = "000-042")

            val detail = (f.items.get(numbered.id) as ApiResult.Ok).value

            assertEquals("000-042", detail.number, "the wire body carries it")
            assertEquals("000-042", detail.toItem().number, "and so must the ItemDto every cache and index holds")
        }

    /**
     * A number resolves an item exactly as a tag does (API section 9), so the offline index has to hold it.
     * Mutation: put `entry.tags` back in place of `entry.lookupKeys` in `TagIndex.applyInto` and the scanned
     * number misses — the app falls through to 5.4's network path for an item it is already holding.
     */
    @Test
    fun the_index_resolves_an_item_by_its_number_and_drops_the_key_when_the_number_moves() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val numbered = f.server.addItem(f.inv, "numbered", tags = listOf("nfc-1"), number = "000-042")
            f.index.rebuild()

            assertEquals(numbered.id, f.index.lookup("000-042")?.itemId, "a number is a lookup key")
            assertEquals(numbered.id, f.index.lookup("nfc-1")?.itemId, "and so is a tag, still")
            assertEquals("000-042", f.index.byId(numbered.id)?.number)

            f.items.setNumber(numbered.id, "000-777")

            assertEquals(numbered.id, f.index.lookup("000-777")?.itemId)
            assertNull(f.index.lookup("000-042"), "a number the item lost stops pointing at it")
            assertEquals(numbered.id, f.index.lookup("nfc-1")?.itemId, "its tags are untouched")
        }

    @Test
    fun the_index_forgets_both_kinds_of_key_when_the_item_goes() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val numbered = f.server.addItem(f.inv, "numbered", tags = listOf("nfc-2"), number = "000-043")
            f.index.rebuild()

            f.items.trash(numbered.id)

            assertNull(f.index.lookup("000-043"), "a trashed item's number must not keep resolving")
            assertNull(f.index.lookup("nfc-2"))
        }

    /**
     * The tri-state of `PATCH`: a value sets, an explicit `null` clears, and absence leaves alone. The clear is
     * the one that cannot be spelled by the generated model — `explicitNulls = false` erases it — so the body
     * is asserted on the wire. Mutation: make `setNumber` send `UpdateItem(number = null)` instead of
     * `NullableField.NUMBER` and the PATCH becomes `{}`, which leaves the number on the item.
     */
    @Test
    fun setNumber_sends_a_value_or_an_explicit_null_and_nothing_else() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val id = f.server.addItem(f.inv, "plain").id

            f.items.setNumber(id, "SN-1178")
            assertEquals(JsonPrimitive("SN-1178"), f.lastBody()["number"])
            assertEquals(setOf("number"), f.lastBody().keys, "a partial body carries only what changed")
            assertEquals("SN-1178", f.server.item(f.inv, id)!!.number)

            f.items.setNumber(id, null)
            assertEquals(JsonNull, f.lastBody()["number"], "clearing needs an explicit null, not an omission")
            assertEquals(setOf("number"), f.lastBody().keys)
            assertNull(f.server.item(f.inv, id)!!.number)
        }

    /**
     * Item 1's rule for every create path: `number` is ABSENT unless a person typed one, so an `auto`
     * inventory hands out the next counter value. Mutation: send `number = ""` (or an explicit null) from
     * `HomeViewModel.create` and the key appears in the body.
     */
    @Test
    fun a_create_with_no_typed_number_leaves_the_field_absent_and_the_counter_numbers_it() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            val created = (f.items.create(CreateItem(name = "unnumbered")) as ApiResult.Ok).value

            assertTrue("number" !in f.lastBody().keys, "absent, so the inventory's counter decides")
            assertEquals("000-000", created.number, "which is what `numbering: auto` then does")

            val second = (f.items.create(CreateItem(name = "also unnumbered")) as ApiResult.Ok).value
            assertEquals("000-001", second.number, "and the counter only ever moves forward")
        }

    @Test
    fun a_typed_number_is_sent_and_the_counter_is_left_alone() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            val created = (f.items.create(CreateItem(name = "labelled", number = "SN-42")) as ApiResult.Ok).value

            assertEquals(JsonPrimitive("SN-42"), f.lastBody()["number"])
            assertEquals("SN-42", created.number)
            val next = (f.items.create(CreateItem(name = "next")) as ApiResult.Ok).value
            assertEquals("000-000", next.number, "a custom number does not move `next_number`")
        }

    /** Tags and numbers are one namespace, so the two refuse each other with the same 409 (API section 9). */
    @Test
    fun a_number_another_live_item_holds_is_a_tag_taken_naming_that_item() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val holder = f.server.addItem(f.inv, "holder", tags = listOf("SN-1"))
            val other = f.server.addItem(f.inv, "other").id

            val refused = f.items.setNumber(other, "SN-1")

            val error = assertIs<TaldroError.TagTaken>((refused as ApiResult.Err).error)
            assertEquals(holder.id, error.itemId)
            assertEquals("SN-1", error.tag)
        }

    @Test
    fun a_retired_number_is_its_own_409_with_no_holder_to_name() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.retireNumber(f.inv, "000-042")
            val id = f.server.addItem(f.inv, "plain").id

            val refused = f.items.setNumber(id, "000-042")

            val error = assertIs<TaldroError.NumberRetired>((refused as ApiResult.Err).error)
            assertEquals("000-042", error.tag)
        }

    @Test
    fun a_tag_that_equals_the_item_s_own_number_is_a_422_on_tags() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val numbered = f.server.addItem(f.inv, "numbered", number = "000-042")

            val refused = f.items.addTag(numbered.id, "000-042")

            val error = assertIs<TaldroError.Validation>((refused as ApiResult.Err).error)
            assertEquals(listOf("tags"), error.fields.map { it.field })
        }
}
