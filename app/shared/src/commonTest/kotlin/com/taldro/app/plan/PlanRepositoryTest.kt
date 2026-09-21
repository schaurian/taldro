package com.taldro.app.plan

import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.fake.HOME_KEY_ID
import com.taldro.app.fake.NOW
import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.ApiResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The three calls of the plans contract (#186), over the generated `PlanApi` and the fake server. Each case names
 * the request it expects on the wire, because two of the three rules here are about what LEAVES the device: the
 * key only in one body, and a release that always says which key.
 */
class PlanRepositoryTest {
    private suspend fun signedIn(g: TestGraph) {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
    }

    /** The body decodes into exactly the DTO it was made from: the fixtures and the generated client agree. */
    @Test
    fun reads_the_plan_the_contract_describes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())

            val read = assertIs<ApiResult.Ok<*>>(g.graph.plans.plan())

            assertEquals(teamsPlan(), read.value)
            assertEquals(listOf("GET /me/plan"), g.server.calls())
            g.close()
        }

    /**
     * The contract marks `seats`, `ai`, `licensee`, `starts_at`, `expires_at` and `grace_until` -- and `remaining`
     * and `resets_at` inside `ai` -- optional AND nullable, so a server may leave a field out where another sends
     * `null`. The two must read alike: one DTO, one About line, one AI line (the web lane's assumption A10,
     * extended to `PlanDto`). A body with every optional field left out is compared with the same body sending
     * each as `null`.
     * Mutation (two guards, so both go): mark `licensee` `@Required` in the generated `PlanDto` AND drop
     * `explicitNulls = false` from `TaldroClient.json` -> the body without it fails to decode and the first
     * `assertIs<ApiResult.Ok<*>>` fails on an `Err`. Either alone stays green: the generated `= null` default
     * reads an absent field as null, and so does a decoder with `explicitNulls = false`, even for a required one.
     */
    @Test
    fun a_field_left_out_reads_exactly_as_a_field_sent_as_null() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            val optional = listOf("seats", "licensee", "starts_at", "expires_at", "grace_until", "key_id")
            val optionalAi = listOf("remaining", "resets_at", "granted", "rolled_over")
            val full = teamsPlan().body().jsonObject
            val ai = full.getValue("ai").jsonObject
            val leftOut = JsonObject(full - optional + ("ai" to JsonObject(ai - optionalAi)))
            val sentNull =
                JsonObject(
                    full + optional.associateWith { JsonNull } +
                        ("ai" to JsonObject(ai + optionalAi.associateWith<String, JsonElement> { JsonNull })),
                )
            g.server.respondOnce("GET", "/me/plan", 200, leftOut)
            g.server.respondOnce("GET", "/me/plan", 200, sentNull)

            val absent = assertIs<ApiResult.Ok<*>>(g.graph.plans.plan()).value as PlanDto
            val nulls = assertIs<ApiResult.Ok<*>>(g.graph.plans.plan()).value as PlanDto

            assertEquals(nulls, absent)
            assertNull(absent.licensee)
            assertNull(absent.seats)
            assertNull(absent.expiresAt)
            assertNull(absent.ai?.remaining)
            assertNull(absent.ai?.resetsAt)
            val view = PlanCopy.planView(absent, NOW)
            assertEquals(PlanCopy.planView(nulls, NOW), view)
            // Active, but with no licensee there is nobody to name: the About line is Free and nothing is dated.
            assertEquals(PlanCopy.FREE_ABOUT, view.about)
            assertNull(view.status)
            assertNull(view.seats)
            assertEquals(PlanCopy.AI_UNLIMITED, view.ai)
            g.close()
        }

    /**
     * A key arrives by mail and mail clients wrap lines INSIDE it: every whitespace character goes, and the key
     * travels once, in the body, and in nothing else -- no query, no path.
     * Mutation: send `key.reveal()` without `normalizeKey` -> the body reads the wrapped key.
     */
    @Test
    fun sends_the_key_once_in_the_body_with_every_space_and_line_break_removed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val wrapped = "  " + PLAN_KEY.chunked(24).joinToString("\r\n  ") + "\n"

            g.graph.plans.redeem(PlanKey(wrapped))

            val sent = g.server.requests.single()
            assertEquals("POST", sent.method)
            assertEquals("/me/plan/redeem", sent.path)
            assertEquals(buildJsonObject { put("key", JsonPrimitive(PLAN_KEY)) }, sent.body)
            assertTrue(sent.query.isEmpty(), "the key never rides in a query")
            g.close()
        }

    /**
     * **MUST-RUN mutation MA4.** One person may hold several plans (API decided question 1), and `DELETE /me/plan`
     * WITHOUT `key_id` releases "the one `GET /me/plan` shows" -- the strongest. A removal pressed beside the Home
     * key must never release the Teams one.
     * Mutation: `plan.releasePlan()` without `keyId` in `PlanRepository.release` -> `query["key_id"]` reads null.
     * Nothing else puts a `key_id` on the request: the generated `releasePlan` adds the parameter only when it is
     * given one.
     */
    @Test
    fun names_the_key_it_releases() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("DELETE", "/me/plan", 204, null)

            assertIs<ApiResult.Ok<Unit>>(g.graph.plans.release(HOME_KEY_ID))

            val sent = g.server.requests.single()
            assertEquals("DELETE", sent.method)
            assertEquals("/me/plan", sent.path)
            assertEquals(HOME_KEY_ID, sent.query["key_id"])
            g.close()
        }

    /** The contract's 501 window is an answer with its own code, asked once (plan decided question 10). */
    @Test
    fun the_contract_window_answers_not_implemented() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.fail("GET", "/me/plan", 501, "not_implemented")

            val refused = assertIs<ApiResult.Err>(g.graph.plans.plan())

            assertEquals("not_implemented", refused.error.code)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            g.close()
        }
}
