package com.taldro.app.vm

import com.taldro.app.ai.AiConsentFor
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.aiDraftBody
import com.taldro.app.fake.myAiBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The permission to send content to the AI provider (App Store 5.1.2(i)), through the real graph over the fake
 * API: `AiConsent` asks before any AI request, `Not now` sends nothing, `Allow` records it on the server first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AiConsentTest {
    private val shot = ByteArray(16) { it.toByte() }
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Signed in, AI on, the account NOT yet asked; the draft, grant and revoke routes answer. */
    private suspend fun TestScope.ready(sh: TestGraph): DraftViewModel {
        sh.server.setServer(drafts = true)
        sh.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 3, aiConsentAt = null))
        sh.server.respond("PUT", "/me/ai-consent", 204, null)
        sh.server.respond("DELETE", "/me/ai-consent", 204, null)
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, aiDraftBody("Cordless drill"))
        return sh.graph.draftViewModel(parentId = null, compress = { bytes, _, _ -> bytes })
    }

    private fun draftPath(sh: TestGraph) = "/inventories/${sh.active.id}/ai/draft"

    /**
     * **MUST-RUN (privacy).** The automatic draft is on by default, so a photograph used to leave the phone
     * with no click. Now the dialog comes up first, says it is the photo, and on **Not now** NOTHING is sent --
     * no draft, no grant -- and no notice is shown. The next photograph is not asked about again.
     * Mutation: in `AiRepository.draft`, drop the `consent.ensure(...)` line -> `asking` is null and the draft
     * count is 1.
     */
    @Test
    fun the_automatic_draft_asks_first_and_not_now_sends_nothing() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            vm.captured(shot)
            advanceUntilIdle()
            assertEquals(AiConsentFor.DRAFT, sh.graph.aiConsent.asking.value)
            assertEquals(0, sh.server.count("POST", draftPath(sh)))

            sh.graph.aiConsent.notNow()
            advanceUntilIdle()
            assertNull(sh.graph.aiConsent.asking.value)
            assertEquals(0, sh.server.count("POST", draftPath(sh)))
            assertEquals(0, sh.server.count("PUT", "/me/ai-consent"))
            assertFalse(vm.state.value.drafting)
            assertNull(vm.state.value.notice)

            // A second photograph on the same session: the declined automatic draft is not asked again.
            vm.captured(shot)
            advanceUntilIdle()
            assertNull(sh.graph.aiConsent.asking.value)
            assertEquals(0, sh.server.count("POST", draftPath(sh)))
            sh.close()
        }

    /**
     * **Allow** is written to the server before the photograph goes, and then the draft fills the form. The
     * manual button still asks after an automatic **Not now**.
     * Mutation: in `AiConsent.allow`, call `finish(true)` without `set(true)` -> the PUT count is 0.
     */
    @Test
    fun allow_records_the_permission_and_then_drafts() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            vm.captured(shot)
            advanceUntilIdle()
            sh.graph.aiConsent.notNow()
            advanceUntilIdle()

            vm.draftNow()
            advanceUntilIdle()
            assertEquals(AiConsentFor.DRAFT, sh.graph.aiConsent.asking.value)
            // What the server answers once the PUT has landed; the draft's allowance read comes after it.
            sh.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 3))
            sh.graph.aiConsent.allow()
            advanceUntilIdle()

            assertEquals(1, sh.server.count("PUT", "/me/ai-consent"))
            assertEquals(1, sh.server.count("POST", draftPath(sh)))
            assertEquals("Cordless drill", vm.state.value.name)
            assertEquals(true, sh.graph.aiConsent.granted.value)
            sh.close()
        }

    /**
     * An account that said yes is never asked; taking it back in Settings (`DELETE`) makes the next AI action
     * ask again, and **Not now** then sends nothing.
     * Mutation: in `AiConsent.set`, drop `_granted.value = on` -> after the revoke `ensure` answers true at
     * once and `asking` stays null.
     */
    @Test
    fun a_revoke_in_settings_asks_again_on_the_next_use() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            ready(sh)
            sh.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 3))
            advanceUntilIdle()
            val consent = sh.graph.aiConsent
            assertTrue(consent.ensure(AiConsentFor.ASK), "granted: no question")
            assertNull(consent.asking.value)

            sh.graph.aiRepo.setConsent(false)
            advanceUntilIdle()
            assertEquals(1, sh.server.count("DELETE", "/me/ai-consent"))
            assertEquals(false, consent.granted.value)

            val answer = async { consent.ensure(AiConsentFor.ASK) }
            advanceUntilIdle()
            assertEquals(AiConsentFor.ASK, consent.asking.value)
            consent.notNow()
            advanceUntilIdle()
            assertFalse(answer.await())
            sh.close()
        }

    /**
     * A permission taken back on another device: the server's `403 ai_consent_required` flips the cached
     * answer, so the next action asks instead of failing again.
     * Mutation: make `AiConsent.observe(error)` a no-op -> `granted` stays true.
     */
    @Test
    fun a_403_from_the_server_makes_the_next_action_ask() =
        runTest(dispatcher) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            sh.server.respond("GET", "/me/ai", 200, myAiBody(tasteRemaining = 3))
            sh.server.respond(
                "POST",
                draftPath(sh),
                403,
                buildJsonObject {
                    put(
                        "error",
                        buildJsonObject {
                            put("code", JsonPrimitive("forbidden"))
                            put("message", JsonPrimitive("no"))
                            put("details", buildJsonObject { put("reason", JsonPrimitive("ai_consent_required")) })
                            put("request_id", JsonPrimitive("r"))
                        },
                    )
                },
            )
            advanceUntilIdle()
            assertEquals(true, sh.graph.aiConsent.granted.value)
            // The allowance read after the refusal fails, so only the 403 itself can flip the answer.
            sh.server.respond("GET", "/me/ai", 500, null)
            vm.captured(shot)
            advanceUntilIdle()
            assertEquals(false, sh.graph.aiConsent.granted.value)
            sh.close()
        }
}
