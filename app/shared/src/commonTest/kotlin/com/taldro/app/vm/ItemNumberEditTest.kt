package com.taldro.app.vm

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.ui.text.NUMBERS_EXHAUSTED_MESSAGE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Item screen's **Number** field: the fourth field of the single-field edit machine (API section 9).
 *
 * Its two conflicts share a code with the Tag field's — tags and numbers are one namespace — so the whole
 * question here is whether the right CONTROL is told, which is what `applyError` decides from `editing`.
 */
class ItemNumberEditTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id

        fun item(id: String): ItemViewModel =
            ItemViewModel(
                itemId = id,
                items = g.items,
                trashRepo = g.graph.trash,
                cache = g.cache,
                lists = g.lists,
                active = g.active,
                pipeline = g.pipeline,
                tape = g.tape,
                haptics = g.haptics,
                scanContext = g.graph.scanContext,
            )

        fun lastPatch() =
            g.server.requests
                .last { it.method == "PATCH" }
                .body!!
                .jsonObject
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@taldro.test")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        advanceUntilIdle()
        return Shelf(g, seeded)
    }

    /**
     * Mutation: drop the `ItemField.Number` arm from `startEdit`'s `when` (it would not compile) or seed the
     * draft from `""` instead of `item.number` — the editor opens empty over a numbered item, and Save then
     * CLEARS the number the user meant to correct.
     */
    @Test
    fun the_editor_opens_on_the_item_s_current_number_and_a_save_sends_only_that_field() =
        runTest {
            val sh = shelf()
            val numbered = sh.g.server.addItem(sh.inv, "numbered", number = "000-042")
            val vm = sh.item(numbered.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Number)
            assertEquals("000-042", vm.state.value.draft, "the editor opens on what is there")
            assertTrue(vm.state.value.dirty, "an open editor is unsaved input, so a scan queues behind it")

            vm.setDraft("SN-1178")
            vm.save()
            advanceUntilIdle()

            assertEquals(setOf("number"), sh.lastPatch().keys)
            assertEquals(JsonPrimitive("SN-1178"), sh.lastPatch()["number"])
            assertEquals(
                "SN-1178",
                vm.state.value.item
                    ?.number,
            )
            assertNull(vm.state.value.editing, "a success closes the editor")
        }

    /**
     * Emptying the field REMOVES the number, and that removal is an explicit JSON null. Mutation: make
     * `ItemField.Number`'s save arm call `items.patch(id, UpdateItem(number = null))` — `explicitNulls = false`
     * erases it, the PATCH body is `{}` and the number stays on the item.
     */
    @Test
    fun clearing_the_field_removes_the_number_with_an_explicit_null() =
        runTest {
            val sh = shelf()
            val numbered = sh.g.server.addItem(sh.inv, "numbered", number = "000-042")
            val vm = sh.item(numbered.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Number)
            vm.setDraft("   ")
            vm.save()
            advanceUntilIdle()

            assertEquals(JsonNull, sh.lastPatch()["number"])
            assertNull(
                vm.state.value.item
                    ?.number,
            )
            assertNull(
                sh.g.server
                    .item(sh.inv, numbered.id)!!
                    .number,
            )
        }

    /**
     * A 409 `tag_taken` is the SAME code for a refused tag and a refused number, so only the open editor says
     * which control was answered. Mutation: hard-code `TAGS_FIELD` in `applyError`'s `TagTaken` arm again —
     * the message lands on `item.fieldError.tags`, which on this screen is the node under the **Tag** box, and
     * the person is told their tag is wrong while looking at the number they just typed.
     */
    @Test
    fun a_taken_number_is_answered_on_the_number_field_and_a_taken_tag_still_on_the_tag_field() =
        runTest {
            val sh = shelf()
            sh.g.server.addItem(sh.inv, "holder", tags = listOf("SN-1"))
            val mine = sh.g.server.addItem(sh.inv, "mine")
            val vm = sh.item(mine.id)
            advanceUntilIdle()

            vm.startEdit(ItemField.Number)
            vm.setDraft("SN-1")
            vm.save()
            advanceUntilIdle()

            assertEquals(
                setOf(ItemViewModel.NUMBER_FIELD),
                vm.state.value.fieldErrors.keys,
                "the refusal belongs to the control that was open",
            )
            assertTrue(
                vm.state.value.fieldErrors
                    .getValue(ItemViewModel.NUMBER_FIELD)
                    .startsWith("SN-1"),
            )
            assertNull(vm.state.value.error, "and not to the screen's banner")
            assertEquals(ItemField.Number, vm.state.value.editing, "a refusal leaves the editor open (6.7)")

            vm.cancel()
            vm.setTagDraft("SN-1")
            vm.save()
            advanceUntilIdle()

            assertEquals(
                setOf(ItemViewModel.TAGS_FIELD),
                vm.state.value.fieldErrors.keys,
                "the same 409, the other control",
            )
            assertEquals(
                ItemViewModel.TAG_ON_ANOTHER_ITEM,
                vm.state.value.fieldErrors
                    .getValue("tags"),
            )
        }

    /**
     * Mutation: delete the `NumberRetired` arm from `applyError` — the 409 falls to the `else` branch and
     * lands on the screen's error banner as a raw server message, with no mention of the setting that is in
     * fact what decides it.
     */
    @Test
    fun a_retired_number_says_so_on_the_field_and_points_at_the_inventory_setting() =
        runTest {
            val sh = shelf()
            sh.g.server.retireNumber(sh.inv, "000-042")
            val mine = sh.g.server.addItem(sh.inv, "mine")
            val vm = sh.item(mine.id)
            advanceUntilIdle()

            vm.startEdit(ItemField.Number)
            vm.setDraft("000-042")
            vm.save()
            advanceUntilIdle()

            val message =
                vm.state.value.fieldErrors
                    .getValue(ItemViewModel.NUMBER_FIELD)
            assertTrue(message.startsWith("000-042 belonged to an item that was deleted"), message)
            assertTrue(message.contains("inventory's settings"), message)
            assertNull(vm.state.value.error)
        }

    /**
     * The other 409 the number's namespace can raise: the inventory's counter has walked the whole range.
     *
     * It answers the NUMBER field because that field is the way out of it — a custom number is accepted
     * whatever the counter has left — and it names the other way out too, which lives on another screen.
     * Canned rather than driven off the model: this PATCH does not itself allocate a counter number, so what
     * is being pinned is the ROUTING of the code, not a state the fake can reach. A server that raises it here
     * (it is in the endpoint's documented set) must not land the reader on "something went wrong".
     *
     * Mutation: delete the `NumbersExhausted` arm from `applyError` — the 409 falls to the `else` branch, the
     * banner quotes the server's raw sentence, and neither way out is named.
     */
    @Test
    fun an_exhausted_counter_answers_the_number_field_and_names_both_ways_out() =
        runTest {
            val sh = shelf()
            val mine = sh.g.server.addItem(sh.inv, "mine")
            val vm = sh.item(mine.id)
            advanceUntilIdle()
            sh.g.server.respond(
                "PATCH",
                "/inventories/${sh.inv}/items/${mine.id}",
                409,
                buildJsonObject {
                    putJsonObject("error") {
                        put("code", "numbers_exhausted")
                        put("message", "this inventory has used every number up to 999-999")
                    }
                },
            )

            vm.startEdit(ItemField.Number)
            vm.setDraft("000-042")
            vm.save()
            advanceUntilIdle()

            val message =
                vm.state.value.fieldErrors
                    .getValue(ItemViewModel.NUMBER_FIELD)
            assertEquals(NUMBERS_EXHAUSTED_MESSAGE, message)
            assertTrue(message.contains("999-999"), message)
            assertTrue(message.contains("inventory's settings"), "the other way out lives on another screen")
            assertNull(vm.state.value.error, "it is a field answer, not a banner")
        }

    /**
     * The API's own bound, answered without a request. Mutation: drop the length guard in `saveField` — the
     * over-long paste costs a round trip that comes back 422 saying the same thing.
     */
    @Test
    fun a_number_over_sixty_four_characters_is_refused_before_anything_is_sent() =
        runTest {
            val sh = shelf()
            val mine = sh.g.server.addItem(sh.inv, "mine")
            val vm = sh.item(mine.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Number)
            vm.setDraft("x".repeat(65))
            vm.save()
            advanceUntilIdle()

            assertEquals(
                ItemViewModel.NUMBER_TOO_LONG,
                vm.state.value.fieldErrors[ItemViewModel.NUMBER_FIELD],
            )
            assertTrue(
                sh.g.server.requests
                    .none { it.method == "PATCH" },
                "nothing was sent",
            )
            assertEquals("x".repeat(65), vm.state.value.draft, "and the draft survives, to be corrected")
        }

    /**
     * The BOUNDARY, which the over-long case above does not pin: 64 is the longest number the API takes, so it
     * must reach the wire. Mutation: `> NUMBER_MAX_LENGTH` to `>=` in `saveField` — a number of exactly the
     * documented maximum is refused by the app for a rule the server does not have, and the case the feature
     * exists for ("the label someone already printed") is the one most likely to be that long.
     */
    @Test
    fun a_number_of_exactly_sixty_four_characters_is_sent() =
        runTest {
            val sh = shelf()
            val mine = sh.g.server.addItem(sh.inv, "mine")
            val vm = sh.item(mine.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            val longest = "x".repeat(64)
            vm.startEdit(ItemField.Number)
            vm.setDraft(longest)
            vm.save()
            advanceUntilIdle()

            assertEquals(JsonPrimitive(longest), sh.lastPatch()["number"])
            assertEquals(emptyMap(), vm.state.value.fieldErrors, "the API's own maximum is not an error")
            assertEquals(
                longest,
                sh.g.server
                    .item(sh.inv, mine.id)!!
                    .number,
            )
        }

    /**
     * A 422 the server raises on `tags` because the tag equals the item's own number. Mutation: remove
     * `TAGS_FIELD` from `withValidation`'s partition and the refusal goes to the banner as
     * "tags: must not carry…", nowhere near the box it is about.
     */
    @Test
    fun a_tag_equal_to_the_item_s_own_number_is_surfaced_on_the_tag_field() =
        runTest {
            val sh = shelf()
            val numbered = sh.g.server.addItem(sh.inv, "numbered", number = "000-042")
            val vm = sh.item(numbered.id)
            advanceUntilIdle()

            vm.setTagDraft("000-042")
            vm.save()
            advanceUntilIdle()

            assertEquals(setOf(ItemViewModel.TAGS_FIELD), vm.state.value.fieldErrors.keys)
            assertNull(vm.state.value.error, "a mapped field is not also a banner")
        }
}
