package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.teamsPlan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the plan screen and the Settings group know about the plan, and when they ask (#186). */
class PlanViewModelTest {
    private suspend fun TestScope.rig(): TestGraph {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
        return g
    }

    private fun TestGraph.planVm() = PlanViewModel(plans = graph.plans, scope = scope)

    private suspend fun TestScope.settle(vm: PlanViewModel): PlanUiState {
        advanceUntilIdle()
        val state = vm.state.first { !it.loading }
        advanceUntilIdle()
        return state
    }

    /**
     * A screen asks as it is shown, and a view model built for a screen that was never shown asks nothing: the
     * plan is read where it is drawn, once per showing (plans plan, decided question 13).
     * Mutation: call `refresh()` from `init` -> the first assertion reads 1.
     */
    @Test
    fun reads_the_plan_when_a_screen_asks_and_not_before() =
        runTest {
            val g = rig()
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())
            val vm = g.planVm()
            advanceUntilIdle()
            assertEquals(0, g.server.count("GET", "/me/plan"))

            vm.refresh()
            val state = settle(vm)

            assertEquals(teamsPlan(), state.plan)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            assertFalse(state.unavailable)
            assertNull(state.loadError)
            g.close()
        }

    /**
     * Between the contract and API PR 3 the route answers 501: that is "not available on this server yet", said
     * once, and not a failure to retry (web plan, decided question 12).
     * Mutation: treat `not_implemented` like any other failure -> `assertTrue(state.unavailable)` fails.
     */
    @Test
    fun answers_the_contract_window_honestly() =
        runTest {
            val g = rig()
            g.server.fail("GET", "/me/plan", 501, "not_implemented")
            val vm = g.planVm()

            vm.refresh()
            val state = settle(vm)

            assertTrue(state.unavailable)
            assertNull(state.loadError)
            assertNull(state.plan)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            g.close()
        }

    /**
     * A refresh that fails keeps the plan the screen already shows: the About line does not blink to nothing
     * because a second read timed out.
     * Mutation: set `plan = null` in the `Err` branch -> `assertEquals(teamsPlan(), state.plan)` fails.
     */
    @Test
    fun a_failed_refresh_keeps_the_plan_it_had_and_says_why() =
        runTest {
            val g = rig()
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.refresh()
            settle(vm)

            g.server.fail("GET", "/me/plan", 500, "internal")
            vm.refresh()
            val state = settle(vm)

            assertEquals(teamsPlan(), state.plan)
            assertEquals("internal", state.loadError?.code)
            g.close()
        }
}
