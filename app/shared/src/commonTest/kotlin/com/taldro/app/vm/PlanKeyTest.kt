package com.taldro.app.vm

import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.lapsedPlan
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The key form's rules (#186; plans plan, decided question 8): what the field holds, what is sent and how often,
 * what a refusal leaves behind, and that the key does not outlive its request.
 */
class PlanKeyTest {
    private suspend fun TestScope.rig(): TestGraph {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
        return g
    }

    private fun TestGraph.planVm() = PlanViewModel(plans = graph.plans, clock = clock, scope = scope)

    /**
     * A key arrives by mail, wrapped: the field holds it without a single space or line break, so what is on
     * screen is what will be sent.
     * Mutation: `PlanKey(raw)` instead of `PlanKey.of(raw)` in `setKey` -> the field keeps the line breaks.
     */
    @Test
    fun the_field_holds_the_key_without_the_spaces_and_line_breaks_a_mail_client_put_in() =
        runTest {
            val g = rig()
            val vm = g.planVm()

            vm.setKey("  " + PLAN_KEY.chunked(24).joinToString("\n  ") + "\n")

            assertEquals(
                PLAN_KEY,
                vm.state.value.key
                    .reveal(),
            )
            g.close()
        }

    /**
     * The spaces a mail client puts INSIDE a key are not only ASCII: a no-break space (U+00A0) where it joined two
     * words, a thin space (U+2009) from a typographic editor. The web's `normalizeKey` is JavaScript's `\s`, which
     * removes both; Kotlin's and Java's regex `\s` is ASCII-only, so a `Regex("\\s")` here would leave them in the
     * field, send them, and read the web-valid key as `plan_key_malformed`.
     * Mutation: `normalizeKey` as `raw.replace(Regex("\\s"), "")` -> the U+00A0 and the U+2009 stay and
     * `assertEquals` fails.
     */
    @Test
    fun the_field_removes_the_unicode_spaces_a_mail_client_put_in_too() =
        runTest {
            val g = rig()
            val vm = g.planVm()

            vm.setKey(PLAN_KEY.take(20) + "\u00A0" + PLAN_KEY.drop(20).take(20) + "\u2009" + PLAN_KEY.drop(40))

            assertEquals(
                PLAN_KEY,
                vm.state.value.key
                    .reveal(),
            )
            g.close()
        }

    /**
     * **MUST-RUN mutation MB2.** The key lives in the state while it is typed and not one frame longer than its
     * request: gone the moment a 200 lands. And the state never PRINTS it -- a crash report or a `println` of the
     * state reads `PlanKey(hidden)`.
     * Mutation: delete `key = PlanKey.EMPTY,` from `redeem`'s `Ok` branch -> `assertEquals("", …)` reads the key.
     * Nothing else clears it: `setKey` is the only other writer, and nothing calls it after the 200.
     */
    @Test
    fun the_key_leaves_the_state_once_it_is_accepted_and_never_prints() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)
            assertEquals(
                PLAN_KEY,
                vm.state.value.key
                    .reveal(),
            )
            assertFalse(
                vm.state.value
                    .toString()
                    .contains(PLAN_KEY),
                "the typing state printed the key",
            )

            vm.redeem()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals("", state.key.reveal())
            assertEquals(PlanCopy.KEY_ACCEPTED, state.result)
            assertEquals(teamsPlan(), state.plan)
            assertFalse(state.toString().contains(PLAN_KEY), "the accepted state printed the key")
            g.close()
        }

    /**
     * A refusal is one line in the words of its reason, with the API code beside it for flows, and the key stays
     * in the field: fixing a truncated paste is one edit (web plan, decided question 8).
     * Mutation: clear the key in the `Err` branch -> `assertEquals(PLAN_KEY, …)` fails.
     */
    @Test
    fun a_refused_key_stays_in_the_field_and_the_refusal_names_its_reason() =
        runTest {
            val g = rig()
            g.server.fail("POST", "/me/plan/redeem", 409, "conflict", details = planRefusalDetails("plan_key_claimed"))
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)

            vm.redeem()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(PlanCopy.KEY_CLAIMED, state.keyRefusal)
            assertEquals("conflict", state.keyRefusalCode)
            assertEquals(PLAN_KEY, state.key.reveal())
            assertNull(state.result)
            assertFalse(state.redeeming)
            g.close()
        }

    /**
     * The rate-limit line counts what the API said, rounded UP as the web's `retryAfterSeconds` does
     * (`Math.ceil`). The API sends whole seconds today; a fractional `retry_after_seconds` read as a whole number
     * is no number at all, and "Try again shortly" where the web says "in 1 second" is two clients disagreeing
     * about one answer.
     * Mutation: `details.long("retry_after_seconds")` back in `ErrorParser` -> 0.4 and 2.5 are null and both lines
     * read "shortly".
     */
    @Test
    fun a_fractional_retry_after_is_counted_up_to_the_next_second_as_the_web_does() =
        runTest {
            val g = rig()
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)
            val lines =
                listOf(0.4, 2.5, 42.0).map { seconds ->
                    g.server.fail(
                        "POST",
                        "/me/plan/redeem",
                        429,
                        "rate_limited",
                        details = buildJsonObject { put("retry_after_seconds", seconds) },
                    )
                    vm.redeem()
                    advanceUntilIdle()
                    vm.state.value.keyRefusal
                }

            assertEquals(
                listOf(
                    "Too many tries from here. Try again in 1 second.",
                    "Too many tries from here. Try again in 3 seconds.",
                    "Too many tries from here. Try again in 42 seconds.",
                ),
                lines,
            )
            g.close()
        }

    /** A lapsed key is accepted and reported (API decided question 7's twin): the line says whose plan expired. */
    @Test
    fun a_lapsed_key_is_accepted_and_says_whose_plan_expired() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, lapsedPlan().body())
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)

            vm.redeem()
            advanceUntilIdle()

            assertEquals(PlanCopy.keyAccepted(lapsedPlan(), g.clock.now()), vm.state.value.result)
            g.close()
        }

    /**
     * An empty field sends nothing, and one tap sends one request even if a second tap lands before the answer.
     * Mutation: drop the `canRedeem` guard in `redeem` -> the first count reads 1.
     */
    @Test
    fun nothing_is_sent_for_an_empty_field_and_one_request_for_two_quick_taps() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.setKey(" \n\t ")
            vm.redeem()
            advanceUntilIdle()
            assertEquals(0, g.server.count("POST", "/me/plan/redeem"))

            vm.setKey(PLAN_KEY)
            vm.redeem()
            vm.redeem()
            advanceUntilIdle()
            assertEquals(1, g.server.count("POST", "/me/plan/redeem"))
            g.close()
        }
}
