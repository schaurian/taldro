package com.taldro.app.vm

import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.FindState
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.findAnswerBody
import com.taldro.app.fake.findCandidateBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * **AI photo** (#342): one call per press, one answer, and a create that spends nothing.
 *
 * Every case drives the view model through a `TestGraph` over the fake API, so the generated client and its
 * (de)serialisation are exercised too -- a `FindAnswer` field the app reads by the wrong name fails here
 * rather than on a phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FindViewModelTest {
    private val shot = ByteArray(48) { it.toByte() }
    private val dispatcher = StandardTestDispatcher()

    /**
     * `FindViewModel` launches on `viewModelScope`, which is `Dispatchers.Main`. Without this every `launch`
     * in it is dropped and no photograph ever reaches the state.
     */
    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /**
     * Signs in, seeds an inventory, and hands the view model an IDENTITY compress so [shot] stays
     * byte-identical all the way to the request body -- the real one needs a platform decoder no unit test has.
     */
    private suspend fun TestScope.ready(
        g: TestGraph,
        remaining: Int? = 3,
        generic: Boolean = false,
    ): FindViewModel {
        g.server.respond("GET", "/server", 200, serverBody(drafts = true, find = true, generic = generic))
        g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = remaining))
        val owner = g.server.addUser("owner@taldro.test")
        val shelf = g.server.seedInventory(owner, "Home")
        g.graph.baseUrl.set("https://api.example")
        g.signedIn(owner, shelf.inventory.id)
        advanceUntilIdle()
        return g.graph.findViewModel(compress = { bytes, _, _ -> bytes })
    }

    private fun findPath(g: TestGraph) = "/inventories/${g.active.id}/ai/find"

    private fun draftPath(g: TestGraph) = "/inventories/${g.active.id}/ai/draft"

    /**
     * One press, one call, and the photograph is NOT what sends it: the capture is free and the action beside
     * it is what spends. The answer then reaches the state whole.
     * Mutation: call `findNow()` at the end of `captured` -> the first assertion reads 1 instead of 0.
     */
    @Test
    fun taking_the_photograph_costs_nothing_and_the_press_is_what_sends_it() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond(
                "POST",
                findPath(g),
                200,
                findAnswerBody(
                    draftName = "Bohrmaschine",
                    candidates = listOf(findCandidateBody("itm_1", "Bohrmaschine", 0.71)),
                    sure = true,
                ),
            )

            vm.captured(shot)
            advanceUntilIdle()
            assertEquals(0, g.server.count("POST", findPath(g)))
            assertNotNull(vm.state.value.photo)

            vm.findNow()
            advanceUntilIdle()

            assertEquals(1, g.server.count("POST", findPath(g)))
            assertEquals("Looks like: Bohrmaschine", (vm.state.value.state as FindState.Sure).heading)
            g.close()
        }

    /**
     * **MF11, MUST-RUN (money).** The draft came back WITH the answer, so the hand-off is an OBJECT and not a
     * second request. A second provider call here would double the cost of every find that ends in a create,
     * which is the flow this feature exists for.
     *
     * Mutation: give `FindRepository` a `draft` passthrough and have `createFromPhoto` launch it before
     * invoking `onCreate` -> `assertEquals(0, count(POST …/ai/draft))` fails.
     *
     * **Why nothing else keeps that assertion true.** The hand-off itself would still happen, so every other
     * assertion in this file still passes; the fake answers the draft route successfully, so no error path
     * fails either; and no other test in the module counts requests to `ai/draft` while a `FindViewModel` is
     * alive. The COUNT is the only thing that distinguishes "handed the draft over" from "paid for it twice".
     */
    @Test
    fun creating_from_the_photo_makes_no_second_ai_call() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", findPath(g), 200, findAnswerBody(draftName = "Espressomaschine"))

            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()
            assertEquals(1, g.server.count("POST", findPath(g)))

            var handed = 0
            vm.onCreate = { handed += 1 }
            vm.createFromPhoto()
            advanceUntilIdle()

            assertEquals(1, handed)
            assertEquals(1, g.server.count("POST", findPath(g)))
            assertEquals(0, g.server.count("POST", draftPath(g)))
            g.close()
        }

    /**
     * And what the hand-off CARRIES: the draft the answer came with, and the photograph the find was made
     * from, in the one in-memory slot the draft screen reads (`FindHandoff`). The draft screen then opens
     * prefilled and drafts nothing on arrival -- one photograph, one AI action, a filled form.
     * Mutation: `handoff.hand(inv, draft, ByteArray(0))` -> the photograph assertion fails; drop the
     * `handoff.hand` call altogether and the draft assertion fails first.
     */
    @Test
    fun the_draft_screen_opens_prefilled_and_drafts_nothing_on_arrival() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", findPath(g), 200, findAnswerBody(draftName = "Espressomaschine"))
            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()
            vm.createFromPhoto()
            advanceUntilIdle()

            val draft = g.graph.draftViewModel(parentId = null, fromFind = true)
            advanceUntilIdle()
            val state = draft.state.value

            assertEquals(DraftStage.Editing, state.stage)
            assertEquals("Espressomaschine", state.name)
            assertTrue(state.nameDrafted, "the field carries the mark, so the chip and its undo are drawn")
            assertContentEqualsBytes(shot, state.photo)
            assertEquals(0, g.server.count("POST", draftPath(g)))
            // Read ONCE: a second draft screen opened afterwards is a fresh camera, not a repeat of the find.
            assertNull(
                g.graph
                    .draftViewModel(parentId = null, fromFind = true)
                    .state.value.photo,
            )
            g.close()
        }

    /**
     * **The create leaves nothing behind for the next find.** This view model belongs to the scan screen and
     * outlives the surface, so an answer it kept after **Create it from this photo** was on screen again the
     * next time the surface opened -- after an inventory switch too, the previous inventory's candidates.
     * And it must empty itself WITHOUT dropping the hand-off, which the draft screen has not read yet.
     *
     * Mutation (M1): drop `clear()` from `createFromPhoto` -> the answer assertion fails.
     * Mutation (M2): call `closed()` there instead -> the draft-screen assertion fails, on an empty form.
     */
    @Test
    fun creating_from_the_photo_empties_the_surface_but_not_the_hand_off() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", findPath(g), 200, findAnswerBody(draftName = "Espressomaschine"))
            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()
            assertNotNull(vm.state.value.answer)

            var handed = 0
            vm.onCreate = { handed += 1 }
            vm.createFromPhoto()
            advanceUntilIdle()

            assertEquals(1, handed)
            assertNull(vm.state.value.answer, "the next find opens on a camera, not on this answer")
            assertNull(vm.state.value.photo, "and holds no photograph")
            assertEquals("3 free AI actions left", vm.state.value.counter.text)

            val draft = g.graph.draftViewModel(parentId = null, fromFind = true)
            advanceUntilIdle()
            assertEquals("Espressomaschine", draft.state.value.name, "the draft screen still got the hand-off")
            assertContentEqualsBytes(shot, draft.state.value.photo)
            g.close()
        }

    /** One call per press, and never a retry: a retry is somebody's AI action, spent without a press. */
    @Test
    fun a_find_is_never_retried_on_its_own() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.fail("POST", findPath(g), 502, "server", "upstream is unhappy", times = 5)

            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()

            assertEquals(1, g.server.count("POST", findPath(g)))
            assertEquals(AiCopy.FIND_FAILED, vm.state.value.notice)
            // The WIRE code, so a flow asserts on a code and never on copy: a 502 is the provider being
            // down, which `TaldroError.Server.code` deliberately words apart from a taldro fault.
            assertEquals("bad_gateway", vm.state.value.noticeCode)
            assertNull(vm.state.value.refusal)
            g.close()
        }

    /**
     * The `501` window between the contract (PR F1) and the route (PR F2) is answered honestly: it falls
     * through the same line every other failure does, and nobody is shown "not implemented".
     * Mutation: give `noticeForFind` a `501` arm of its own -> this fails.
     */
    @Test
    fun the_route_that_is_still_only_a_contract_says_no_match_this_time() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.fail("POST", findPath(g), 501, "server", "not_implemented")

            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()

            assertEquals(AiCopy.FIND_FAILED, vm.state.value.notice)
            assertNull(vm.state.value.refusal)
            g.close()
        }

    /**
     * **The plan's own words, where the action is.** A plan refusal is an explanation and not a fault, so it
     * is carried as the refusal itself -- which is what the screen draws as the plan banner, with **See your
     * plan** and the request id -- and NOT as the one-line notice, or the surface would say it twice in two
     * voices.
     * Mutation (PLAN): drop the `refusal` field and word it through `notice` -> the `refusal` assertions fail.
     */
    @Test
    fun a_plan_refusal_is_worded_by_the_plan_where_the_action_is() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.fail(
                "POST",
                findPath(g),
                403,
                "forbidden",
                details = planRefusalDetails("plan_no_ai"),
            )

            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()

            val refusal = assertNotNull(vm.state.value.refusal, "the plan's refusal reaches the plan banner")
            assertEquals(PlanCopy.AI_NOT_INCLUDED, refusal.message)
            assertNull(vm.state.value.notice, "and not the one-line notice as well")
            assertEquals("forbidden", vm.state.value.noticeCode)
            g.close()
        }

    /**
     * A find is charged to the plan covering THIS inventory (#186), which may be somebody else's, and the
     * counter is re-read after EVERY attempt -- a failed find may still have been charged for.
     * Mutation: `ai.allowance()` instead of `ai.allowanceHere()` -> the query has no `inventory` and the
     * first assertion fails.
     */
    @Test
    fun the_counter_beside_the_action_is_what_pays_here() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g, remaining = 12)
            advanceUntilIdle()

            assertEquals(g.active.id, g.server.lastRequest("GET", "/me/ai").query["inventory"])
            assertEquals("12 free AI actions left", vm.state.value.counter.text)

            g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 0))
            g.server.fail("POST", findPath(g), 502, "server", "upstream is unhappy")
            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()

            assertEquals("0 free AI actions left", vm.state.value.counter.text)
            assertTrue(vm.state.value.counter.exhausted, "the next action could only be refused")
            assertTrue(!vm.state.value.canFindNow, "so the action is not offered")
            g.close()
        }

    /**
     * **The create is offered to a writer, and the surface is built before there IS one.**
     *
     * This view model belongs to `ScanRoute`, the app's start destination, which composes before an
     * inventory has been chosen -- so `canWrite` has to FOLLOW the active inventory rather than be read once
     * against the null it sees at construction. A real run against staging is what found this: an OWNER got
     * a find with an answer and no **Create it from this photo** at all.
     * Mutation: `canWrite = active.current.value.canEdit` read once in `init` -> the last assertion fails.
     */
    @Test
    fun the_create_follows_the_inventory_even_when_the_surface_was_built_before_one_was_chosen() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/server", 200, serverBody(drafts = true, find = true))
            g.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 3))
            val owner = g.server.addUser("owner@taldro.test")
            val shelf = g.server.seedInventory(owner, "Home")
            g.graph.baseUrl.set("https://api.example")

            val vm = g.graph.findViewModel(compress = { bytes, _, _ -> bytes })
            advanceUntilIdle()
            assertFalse(vm.state.value.canWrite, "nothing is writable before an inventory is chosen")

            g.signedIn(owner, shelf.inventory.id)
            advanceUntilIdle()

            assertTrue(vm.state.value.canWrite, "the owner may create from a find in their own inventory")
            assertEquals("3 free AI actions left", vm.state.value.counter.text)
            g.close()
        }

    /** A new photograph is a new question: the answer goes and the camera comes back. */
    @Test
    fun trying_another_photo_clears_the_answer_and_the_photograph() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", findPath(g), 200, findAnswerBody(draftName = "Bohrmaschine"))
            vm.captured(shot)
            advanceUntilIdle()
            vm.findNow()
            advanceUntilIdle()
            assertNotNull(vm.state.value.answer)

            vm.tryAnother()

            assertNull(vm.state.value.answer)
            assertNull(vm.state.value.photo)
            assertEquals("3 free AI actions left", vm.state.value.counter.text)
            g.close()
        }

    private fun assertContentEqualsBytes(
        expected: ByteArray,
        actual: ByteArray?,
    ) {
        assertNotNull(actual, "the photograph travelled with the draft")
        assertEquals(expected.toList(), actual.toList())
    }
}
