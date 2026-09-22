package com.taldro.app.vm

import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.fake.HOME_KEY_ID
import com.taldro.app.fake.KEY_ID
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.heldPlan
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Removing a key (#186; plans plan, decided question 4): which key goes, when anything goes at all, and what the
 * screen says afterwards. The account in these cases holds TWO keys, Teams (shown: the strongest) and Home.
 */
class PlanRemoveTest {
    private val two =
        teamsPlan().copy(
            held = listOf(heldPlan(), heldPlan(keyId = HOME_KEY_ID, plan = PlanName.HOME, licensee = "The Schauers")),
        )

    private suspend fun TestScope.ready(): Pair<TestGraph, PlanViewModel> {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/plan", 200, two.body())
        val vm = PlanViewModel(plans = g.graph.plans, clock = g.clock, scope = g.scope)
        vm.refresh()
        advanceUntilIdle()
        g.server.clearRequests()
        return g to vm
    }

    private fun TestGraph.releasedKeys(): List<String?> =
        server.requests.filter { it.method == "DELETE" && it.path == "/me/plan" }.map { it.query["key_id"] }

    /**
     * **MUST-RUN mutation MB5.** The hold under the Home row releases the Home key -- never the Teams key the page
     * shows at the top, which is what `DELETE /me/plan` without a key, or with the shown key, would take.
     * Mutation: `plans.release(snapshot.plan?.keyId ?: keyId)` in `remove` -> the recorded `key_id` is `KEY_ID`
     * and the first assertion fails. `remove` is the only caller of `release`.
     */
    @Test
    fun removes_the_key_of_its_row_and_not_the_one_the_page_shows() =
        runTest {
            val (g, vm) = ready()
            g.server.respond("DELETE", "/me/plan", 204, null)

            vm.askRemove(HOME_KEY_ID)
            vm.remove(HOME_KEY_ID)
            advanceUntilIdle()

            assertEquals(listOf<String?>(HOME_KEY_ID), g.releasedKeys())
            assertEquals(PlanCopy.KEY_REMOVED, vm.state.value.result)
            assertNull(vm.state.value.confirmingKeyId)
            assertEquals(1, g.server.count("GET", "/me/plan"), "the keys held are read again after a removal")
            g.close()
        }

    /**
     * A removal needs its row's confirmation open: a stray call from anywhere else, or for another row, releases
     * nothing.
     * Mutation: drop the `confirmingKeyId != keyId` guard in `remove` -> the first count reads 1.
     */
    @Test
    fun nothing_is_released_without_its_row_s_confirmation_open() =
        runTest {
            val (g, vm) = ready()
            g.server.respond("DELETE", "/me/plan", 204, null)

            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), g.releasedKeys())

            vm.askRemove(KEY_ID)
            vm.remove(HOME_KEY_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), g.releasedKeys())
            g.close()
        }

    /**
     * A 404 is a key another device already removed: the reader's intent is true, so the confirmation closes and
     * says so (web plan, decided question 10).
     * Mutation: treat `NotFound` like any other failure -> `result` is null and the confirmation stays open.
     */
    @Test
    fun a_key_already_removed_elsewhere_closes_the_confirmation_and_says_so() =
        runTest {
            val (g, vm) = ready()
            g.server.fail("DELETE", "/me/plan", 404, "not_found")

            vm.askRemove(KEY_ID)
            vm.remove(KEY_ID)
            advanceUntilIdle()

            assertEquals(PlanCopy.KEY_ALREADY_REMOVED, vm.state.value.result)
            assertNull(vm.state.value.confirmingKeyId)
            assertNull(vm.state.value.removeFailure)
            g.close()
        }

    /** Any other failure stays inside the confirmation, in words, so the hold is one step from another try. */
    @Test
    fun a_failed_removal_stays_in_its_confirmation_and_says_why() =
        runTest {
            val (g, vm) = ready()
            g.server.fail("DELETE", "/me/plan", 409, "conflict", details = planRefusalDetails("plan_instance_key"))

            vm.askRemove(KEY_ID)
            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(PlanCopy.INSTANCE_NOTE, vm.state.value.removeFailure)
            assertEquals(KEY_ID, vm.state.value.confirmingKeyId)

            g.server.fail("DELETE", "/me/plan", 500, "internal")
            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(PlanCopy.REMOVE_FAILED, vm.state.value.removeFailure)

            vm.cancelRemove()
            assertNull(vm.state.value.confirmingKeyId)
            assertNull(vm.state.value.removeFailure)
            g.close()
        }
}
