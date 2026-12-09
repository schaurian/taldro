package com.taldro.app.vm

import com.taldro.app.ai.AiCopy
import com.taldro.app.fake.TestGraph
import com.taldro.app.platform.AiPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The new-item-from-photo form: what the draft fills, what it only offers, what survives a failure, and what
 * reaches the server and when.
 *
 * Every case drives the view model through a `TestGraph` over the fake API, so the generated client and its
 * (de)serialisation are exercised too -- an `AiDraft` field the app reads by the wrong name fails here rather
 * than on a phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftViewModelTest {
    private val shot = ByteArray(32) { it.toByte() }
    private val dispatcher = StandardTestDispatcher()

    /**
     * `DraftViewModel` launches on `viewModelScope`, which is `Dispatchers.Main`. Without this every
     * `launch` in it is dropped and the form never leaves `Capturing` -- which is exactly what the first
     * run of this file reported, once per case.
     */
    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun myAi(remaining: Long?) =
        buildJsonObject {
            put("access", JsonPrimitive(if (remaining == null) "all" else "taste"))
            put("ai_consent_at", JsonPrimitive(com.taldro.app.fake.CONSENTED_AT))
            put("taste_remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        }

    /** A full draft: six properties would be five by the time it leaves the API, so this is what a client sees. */
    private fun draftBody() =
        buildJsonObject {
            put("name", JsonPrimitive("Cordless drill"))
            put("description", JsonPrimitive("Blue 18 V drill with a battery"))
            putJsonObject("properties") {
                put("brand", JsonPrimitive("Bosch"))
                put("colour", JsonPrimitive("blue"))
            }
            put(
                "tags",
                buildJsonArray {
                    add("tool")
                    add("power")
                },
            )
            put("serial", JsonPrimitive("SN-4711"))
            put("barcode", JsonPrimitive("4006381333931"))
            put("confidence", JsonPrimitive(0.82))
            put(
                "from_image",
                buildJsonArray {
                    add("name")
                    add("serial")
                },
            )
            put("model", JsonPrimitive("claude-sonnet-5"))
            put("generic", JsonPrimitive(false))
        }

    /**
     * Signs in, opens the form, and hands the view model an IDENTITY compress so `shot` stays byte-identical
     * all the way to the request body -- the real one needs a platform decoder no unit test has.
     */
    private suspend fun TestScope.ready(
        sh: TestGraph,
        drafts: Boolean = true,
        generic: Boolean = false,
        remaining: Long? = 3,
        /** Non-null opens the form as **Add details** does, seeded with this name. */
        manualName: String? = null,
    ): DraftViewModel {
        sh.server.setServer(drafts = drafts, generic = generic)
        sh.server.respond("GET", "/me/ai", 200, myAi(remaining))
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        return sh.graph.draftViewModel(
            parentId = null,
            manual = manualName != null,
            name = manualName.orEmpty(),
            compress = { bytes, _, _ -> bytes },
        )
    }

    private fun draftPath(sh: TestGraph) = "/inventories/${sh.active.id}/ai/draft"

    /**
     * The switch is on, so the photograph drafts by itself -- and everything the draft wrote carries the mark.
     * Note `description`: it is NOT in `from_image`, and it is marked all the same. `from_image` is the subset
     * the model read off the picture rather than inferred, and a person correcting a form needs to know every
     * word they did not type, however the model arrived at it.
     * Mutation: mark only the fields named in `from_image` -> `assertTrue(state.descriptionDrafted)` fails.
     */
    @Test
    fun a_photo_drafts_by_itself_and_every_filled_field_is_marked() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(DraftStage.Editing, state.stage)
            assertEquals("Cordless drill", state.name)
            assertTrue(state.nameDrafted)
            assertEquals("Blue 18 V drill with a battery", state.description)
            assertTrue(state.descriptionDrafted)
            assertFalse(state.drafting)
            assertNull(state.notice)
            sh.close()
        }

    /**
     * Properties land in the properties editor, sorted by key so the table does not reshuffle between two
     * drafts, and `serial` joins them as a row of its own -- that is where text about the thing lives.
     * Mutation: drop the `serial` row -> the key list assertion fails.
     */
    @Test
    fun properties_and_the_serial_fill_the_properties_editor_marked() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val rows = vm.state.value.properties
            assertContentEquals(listOf("brand", "colour", "serial"), rows.map { it.key })
            assertContentEquals(listOf("Bosch", "blue", "SN-4711"), rows.map { it.value })
            assertTrue(rows.all { it.drafted }, "every drafted row carries the mark")
            sh.close()
        }

    /**
     * Tags are OFFERED and never applied, and the barcode is offered with them. A tag is unique across the
     * whole inventory and shares its namespace with item numbers (API section 9): a guessed one another item
     * already holds is a 409 `tag_taken` that would refuse the whole create, and a tag is how a scan finds
     * this thing later. That is not a guess to make on somebody's behalf.
     * Mutation: assign the suggestions to `tags` as well -> `assertTrue(state.tags.isEmpty())` fails.
     */
    @Test
    fun tags_and_the_barcode_are_offered_and_not_applied() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val state = vm.state.value
            assertTrue(state.tags.isEmpty(), "nothing is a tag until it is tapped")
            assertContentEquals(listOf("tool", "power", "4006381333931"), state.suggestedTags)
            vm.acceptTag("tool")
            assertContentEquals(listOf("tool"), vm.state.value.tags)
            assertContentEquals(listOf("power", "4006381333931"), vm.state.value.suggestedTags)
            vm.dismissTag("power")
            assertContentEquals(listOf("4006381333931"), vm.state.value.suggestedTags)
            sh.close()
        }

    /**
     * **MUST-RUN mutation MD3.** Dismissing a drafted chip clears the field it filled -- the VALUE and the
     * MARK, together, and neither half alone.
     *
     * The rule the chip exists for. A dismiss that took the mark off and left the model's words in the box
     * would be the worst of the two: the person believes they rejected the draft, the field still holds it,
     * and **Add** saves a name nobody wrote. A dismiss that emptied the box and left the mark would leave a
     * "drafted" chip standing over nothing, and the chip is the only way back.
     *
     * Two mutations, each breaking one assertion while the other still passes -- which is how we know the two
     * halves are both load-bearing rather than one of them following from the other:
     *  - MD3a: `clearDraftedName` drops `name = ""` -> `assertEquals("", after.name)` fails, the mark is still
     *    cleared;
     *  - MD3b: `clearDraftedName` drops `nameDrafted = false` -> `assertFalse(after.nameDrafted)` fails, the
     *    value is still emptied.
     *
     * **Nothing else keeps these true.** `setName` clears the mark as a side effect of a changed value, so a
     * test that dismissed through `setName("")` would pass with either half of this missing; this is the one
     * assertion on the gesture itself, and `DraftChipTest` is the one that proves the chip reaches it.
     */
    @Test
    fun dismissing_a_drafted_chip_clears_the_field_it_filled() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val drafted = vm.state.value
            assertTrue(drafted.nameDrafted, "the draft marked the name")
            assertTrue(drafted.name.isNotBlank(), "the draft filled the name")

            vm.clearDraftedName()
            val after = vm.state.value
            assertEquals("", after.name)
            assertFalse(after.nameDrafted)
            // The other field is untouched: a dismiss is about one field, exactly as an edit is.
            assertEquals(drafted.description, after.description)
            assertTrue(after.descriptionDrafted, "the description was not dismissed")

            vm.clearDraftedDescription()
            assertEquals("", vm.state.value.description)
            assertFalse(vm.state.value.descriptionDrafted)
            sh.close()
        }

    /**
     * Editing clears the mark, on the field that was edited and on nothing else. The mark means "a machine
     * wrote this and you have not touched it"; leaving it on a field somebody has retyped would make the one
     * signal on the screen a lie.
     * Mutation: keep `nameDrafted` in `setName` -> `assertFalse(after.nameDrafted)` fails.
     */
    @Test
    fun editing_a_field_clears_that_field_s_mark_and_no_other() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            vm.setName("Drill")
            vm.setPropertyValue(0, "Makita")
            val after = vm.state.value
            assertFalse(after.nameDrafted)
            assertTrue(after.descriptionDrafted, "the description was not touched")
            assertFalse(after.properties[0].drafted)
            assertTrue(after.properties[1].drafted, "the second row was not touched")
            sh.close()
        }

    /**
     * Every failure: one line, the API's own code beside it, the photograph still there, the form still
     * usable, and the manual action still on offer. This is the "the form opens or stays usable, the photo is
     * always kept" rule, once per failure the API can answer with.
     * Mutation: null `photo` in the `Err` arm -> the `assertContentEquals(shot, ...)` assertion fails for
     * every case.
     */
    @Test
    fun every_failure_is_one_line_and_the_photo_is_kept() =
        runTest(dispatcher) {
            val cases =
                listOf(
                    Triple(502, "bad_gateway", AiCopy.FAILED),
                    Triple(503, "unavailable", AiCopy.FAILED),
                    Triple(429, "rate_limited", AiCopy.FAILED),
                )
            for ((status, code, line) in cases) {
                val sh = TestGraph(scheduler = testScheduler)
                val vm = ready(sh)
                advanceUntilIdle()
                sh.server.fail("POST", draftPath(sh), status, code)
                vm.captured(shot)
                advanceUntilIdle()
                val state = vm.state.value
                assertEquals(line, state.notice, "$status")
                assertEquals(code, state.noticeCode, "$status")
                assertContentEquals(shot, state.photo, "the photo survives a $status")
                assertEquals(DraftStage.Editing, state.stage, "$status")
                assertTrue(state.canDraftNow, "the manual action is still there after a $status")
                sh.close()
            }
        }

    /**
     * The two 403s that are answers rather than faults, and the one that is neither: a viewer's plain 403 is
     * still "No draft this time", because there is nothing for them to do about it on this screen.
     * Mutation: return `AiCopy.FAILED` for `ai_allowance_used` -> the first assertion fails.
     */
    @Test
    fun the_two_ai_403s_say_what_to_do_about_them() =
        runTest(dispatcher) {
            val reasons =
                listOf(
                    "ai_allowance_used" to AiCopy.EXHAUSTED,
                    "email_unverified" to AiCopy.UNVERIFIED,
                )
            for ((reason, line) in reasons) {
                val sh = TestGraph(scheduler = testScheduler)
                val vm = ready(sh)
                advanceUntilIdle()
                sh.server.fail(
                    "POST",
                    draftPath(sh),
                    403,
                    "forbidden",
                    details = buildJsonObject { put("reason", JsonPrimitive(reason)) },
                )
                vm.captured(shot)
                advanceUntilIdle()
                assertEquals(line, vm.state.value.notice, reason)
                assertEquals("forbidden", vm.state.value.noticeCode, reason)
                sh.close()
            }
        }

    /**
     * The counter is asked again after EVERY attempt, good or bad: a refused call is the clearest moment to
     * learn the allowance is spent, and a provider failure that consumed tokens still costs an action.
     * Mutation: refresh only in the `Ok` arm -> `assertEquals("1 AI action left", ...)` reads 3.
     */
    @Test
    fun the_counter_is_refreshed_after_every_attempt() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh, remaining = 3)
            advanceUntilIdle()
            assertEquals("3 AI actions left", vm.state.value.counter.text)
            sh.server.fail("POST", draftPath(sh), 502, "bad_gateway")
            sh.server.respond("GET", "/me/ai", 200, myAi(1))
            vm.captured(shot)
            advanceUntilIdle()
            assertEquals("1 AI action left", vm.state.value.counter.text)
            sh.close()
        }

    /**
     * With the switch off nothing is asked at all, and the manual action is what the person reaches for. This
     * is the second half of the switch: on means automatic, off means the button is the only way.
     * Mutation: ignore `autoDraft` in `captured` -> `assertTrue(calls.none { ... })` fails.
     */
    @Test
    fun with_the_switch_off_the_photo_asks_nothing_until_the_action_is_tapped() =
        runTest(dispatcher) {
            val sh =
                TestGraph(scheduler = testScheduler, aiPreference = AiPreference.InMemory(stored = false))
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            assertTrue(sh.server.calls().none { it.endsWith("/ai/draft") }, "the switch is off")
            assertTrue(vm.state.value.canDraftNow)
            assertEquals("", vm.state.value.name)
            vm.draftNow()
            advanceUntilIdle()
            assertEquals("Cordless drill", vm.state.value.name)
            sh.close()
        }

    /**
     * Nothing is saved unsaid. A draft that landed has written NOTHING: no create, no patch, no tag, no
     * property. Saving is the confirmation, and until it is tapped this screen has only ever read.
     * Mutation: create the item in `apply` -> the `none { it == "POST /inventories/.../items" }` assertion fails.
     */
    @Test
    fun a_draft_writes_nothing_and_save_writes_once() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val inv = sh.active.id
            assertTrue(
                sh.server.calls().none { it == "POST /inventories/$inv/items" },
                "a draft is not a write: ${sh.server.calls()}",
            )
            vm.acceptTag("tool")
            vm.save()
            advanceUntilIdle()
            val writes = sh.server.requests.filter { it.method == "POST" && it.path == "/inventories/$inv/items" }
            assertEquals(1, writes.size, "one create, carrying everything")
            val body = writes.single().body!!
            assertEquals("Cordless drill", body.jsonObject["name"]!!.jsonPrimitive.content)
            assertTrue(body.jsonObject.containsKey("image"), "the photograph travels with the create")
            assertEquals(
                listOf("tool"),
                body.jsonObject["tags"]!!
                    .jsonArray
                    .map { it.jsonPrimitive.content },
                "only the tag that was tapped",
            )
            assertEquals(
                setOf("brand", "colour", "serial"),
                body.jsonObject["properties"]!!.jsonObject.keys,
            )
            sh.close()
        }

    /**
     * A server with no AI drafts nothing and offers nothing, even here: this screen is unreachable in that
     * case, and if it were reached by a stale back stack it would still be an ordinary new-item form.
     * Mutation: drop `capability.drafts` from `canDraft` -> `assertFalse(state.canDraft)` fails.
     */
    @Test
    fun without_the_capability_the_screen_is_a_plain_new_item_form() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh, drafts = false)
            advanceUntilIdle()
            vm.captured(shot)
            advanceUntilIdle()
            val state = vm.state.value
            assertFalse(state.canDraft)
            assertFalse(state.canDraftNow)
            assertTrue(sh.server.calls().none { it.endsWith("/ai/draft") })
            assertContentEquals(shot, state.photo, "the photograph is still the item's photograph")
            sh.close()
        }

    /**
     * **Add details** (review r1): the apps' Add item had no description field, where the web's New item is a
     * whole form. The form now opens on its FIELDS with the quick panel's name, and a name is enough to add an
     * item -- with the description typed, and with no photograph.
     * Mutation: put `photo != null` back into `canSave` -> `assertTrue(state.canSave)` fails, and no create.
     */
    @Test
    fun add_details_opens_the_form_without_a_photo_and_saves_the_description() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh, manualName = "Ladder")
            advanceUntilIdle()
            val opened = vm.state.value
            assertEquals(DraftStage.Editing, opened.stage, "the fields first, not the camera")
            assertEquals("Ladder", opened.name, "what the quick panel held is not lost")
            assertNull(opened.photo)
            vm.setDescription("Three-step, aluminium")
            assertTrue(vm.state.value.canSave, "a name is all an item needs")
            vm.save()
            advanceUntilIdle()
            val inv = sh.active.id
            val body =
                sh.server.requests
                    .single { it.method == "POST" && it.path == "/inventories/$inv/items" }
                    .body!!
                    .jsonObject
            assertEquals("Ladder", body["name"]!!.jsonPrimitive.content)
            assertEquals("Three-step, aluminium", body["description"]!!.jsonPrimitive.content)
            assertTrue(body["image"] == null || body["image"] is JsonNull, "no photograph, no image: $body")
            sh.close()
        }

    /**
     * **Add a photo** on that form keeps what was typed, and the capture runs the same automatic AI draft as the
     * camera-first path -- but the draft fills only what is empty or drafted, as the web's `applyDraft` does, so
     * the person's name stays.
     * Mutations: make `takePhoto` call `retake()` -> the typed description is gone; drop the `replaceable` check
     * on the name in `apply` -> "Cordless drill" replaces "Ladder". Each fails its assertion.
     */
    @Test
    fun add_a_photo_keeps_what_was_typed_and_back_returns_to_the_form() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh, manualName = "Ladder")
            advanceUntilIdle()
            vm.setDescription("Three-step")
            vm.takePhoto()
            assertEquals(DraftStage.Capturing, vm.state.value.stage)
            assertTrue(vm.state.value.photoFromForm)
            vm.backToForm()
            assertEquals(DraftStage.Editing, vm.state.value.stage, "Back from that camera is the form again")
            assertEquals("Three-step", vm.state.value.description)
            vm.takePhoto()
            sh.server.respond("POST", draftPath(sh), 200, draftBody())
            vm.captured(shot)
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(DraftStage.Editing, state.stage)
            assertContentEquals(shot, state.photo)
            assertEquals("Ladder", state.name, "the typed name is still the name")
            assertFalse(state.nameDrafted, "and nobody marks it as the model's")
            assertEquals("Three-step", state.description, "the typed description too")
            assertEquals(listOf("brand", "colour", "serial"), state.properties.map { it.key }, "the draft ran")
            assertFalse(state.photoFromForm)
            sh.close()
        }
}
