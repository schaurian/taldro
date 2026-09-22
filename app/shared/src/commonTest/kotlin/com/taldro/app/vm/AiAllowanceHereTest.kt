package com.taldro.app.vm

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AllowanceDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.allowanceBody
import com.taldro.app.fake.at
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An AI action is charged to the plan covering the inventory it happens in, which may be somebody else's plan
 * (spec, *Which inventories a plan covers*). So the counter beside **Ask** asks about THIS inventory -- and what
 * a spent answer does to the two controls beside it.
 */
class AiAllowanceHereTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * **MUST-RUN mutation MC4.**
     * Mutation: `allowanceHere()` calls `ai.myAi()` without `inventory` -> the recorded query has no `inventory`
     * and the first assertion fails. Nothing else puts an `inventory` on `GET /me/ai`: `allowance()` (Settings)
     * deliberately asks about the account, and the generated `myAi` adds the parameter only from its argument.
     */
    @Test
    fun inside_an_inventory_the_counter_is_what_pays_there() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val user = g.server.addUser("owner@example.com")
            val shelf = g.server.seedInventory(user, "Home")
            g.server.respond("GET", "/server", 200, serverBody(ask = true, smartSearch = true))
            g.server.respond(
                "GET",
                "/me/ai",
                200,
                myAiBody(plan = "teams", planStatus = "active", allowance = allowanceBody(remaining = 80)),
            )
            g.signedIn(user, shelf.inventory.id)
            g.server.clearRequests()

            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()

            assertEquals(shelf.inventory.id, g.server.lastRequest("GET", "/me/ai").query["inventory"])
            assertEquals("80 AI actions left", vm.state.value.counter.text)
            g.close()
        }

    /**
     * A spent allowance is the same fact as a spent taste for **Draft from photo** -- the control is not offered,
     * because the next draft can only be refused -- and no fact at all for **Ask**, which stays enabled exactly
     * as it did before plans (plans plan, decided question 9). A pure state test: both are computed properties,
     * so nothing between the answer and the control can disagree with this.
     * Mutation: `canDraftNow`'s `!counter.exhausted` becomes `myAi?.tasteRemaining != 0L` -> a spent PLAN
     * allowance (which carries no taste at all) no longer disables the draft and the second assertion fails.
     */
    @Test
    fun a_spent_allowance_takes_the_draft_away_and_leaves_ask_alone() {
        val spent =
            MyAi(
                access = AiAccess.TASTE,
                plan = PlanName.TEAMS,
                planStatus = PlanStatus.ACTIVE,
                allowance =
                    AllowanceDto(
                        periodEnd = at("2026-11-14T12:00:00Z"),
                        periodStart = at("2026-10-14T12:00:00Z"),
                        pooled = true,
                        remaining = 0,
                        resetsAt = at("2026-11-14T12:00:00Z"),
                    ),
            )
        val draft = DraftUiState(parentId = null, canDraft = true, photo = ByteArray(1), myAi = spent)
        assertTrue(draft.counter.exhausted)
        assertFalse(draft.canDraftNow)
        val ask = AskUiState(canAsk = true, typed = "where is the drill?", myAi = spent)
        assertTrue(ask.counter.exhausted)
        assertTrue(ask.canSend, "Ask stays enabled: the API answers a question it will refuse, and says why")
    }
}
