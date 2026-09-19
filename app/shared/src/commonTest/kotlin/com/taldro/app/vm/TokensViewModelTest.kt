package com.taldro.app.vm

import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.TokenSecret
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.createdTokenBody
import com.taldro.app.fake.tokenBody
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Settings › *Devices and tokens*.
 *
 * The secret is the subject of three of these cases, and they are the reason this file exists: `POST
 * /me/tokens`'s 201 is the only body in the whole API that carries a bearer in plain text, the API stores
 * only its hash, and `GET /me/tokens` has no such field -- so a client that loses it, prints it or keeps it
 * has each failed in a different, permanent way.
 */
class TokensViewModelTest {
    private val sessionRow = tokenBody("t-1", "phone", current = true)
    private val apiRow =
        tokenBody(
            "t-2",
            "backup",
            current = false,
            kind = "api",
            expiresAt = "2026-12-01T00:00:00Z",
            readOnly = true,
        )

    private suspend fun TestScope.ready(
        g: TestGraph,
        rows: kotlinx.serialization.json.JsonArray = bodies(sessionRow, apiRow),
    ): TokensViewModel {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.graph.baseUrl.set("https://api.example")
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, rows)
        val vm = TokensViewModel(account = g.graph.account, session = g.session, scope = g.scope)
        advanceUntilIdle()
        vm.state.first { !it.loading }
        advanceUntilIdle()
        return vm
    }

    /**
     * The three fields this release made visible reach the state intact. Before them a row could only be
     * dated: which credential it is, whether it may write and when it stops working were all invisible.
     * Mutation: drop `read_only` from `tokenBody` -> `assertEquals(true, ...)` reads null.
     */
    @Test
    fun the_list_shows_both_kinds_with_their_expiry_and_flag() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            val rows = vm.state.value.tokens
            assertEquals(listOf("t-1", "t-2"), rows.map { it.id })
            assertTrue(rows[1].readOnly)
            assertEquals("api", rows[1].kind.value)
            assertTrue(rows[0].current)
            assertNull(rows[0].expiresAt)
            g.close()
        }

    /**
     * One request, carrying exactly what the person chose. `expires_in_days` is ABSENT for "never": the field
     * is optional and 0 is not "never" to the API -- the schema bounds it 1…3650, so a 0 is a 422.
     * Mutation: send `expiresInDays = 0` for Never -> `assertFalse(body.containsKey("expires_in_days"))` fails.
     */
    @Test
    fun creating_a_token_sends_the_name_the_days_and_the_flag_once() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", "/me/tokens", 201, createdTokenBody("t-3", "backup", "tal_secret"))
            g.server.clearRequests()
            vm.openCreate()
            vm.setName("  backup ")
            vm.setExpiry(TokenExpiry.Days90)
            vm.setReadOnly(true)
            vm.create()
            vm.state.first { it.secret != null }
            advanceUntilIdle()
            assertEquals(1, g.server.calls().count { it == "POST /me/tokens" })
            val body =
                g.server.requests
                    .first { it.path == "/me/tokens" }
                    .body!!
                    .jsonObject
            assertEquals("backup", body["name"]!!.jsonPrimitive.content)
            assertEquals("90", body["expires_in_days"]!!.jsonPrimitive.content)
            assertEquals("true", body["read_only"]!!.jsonPrimitive.content)

            g.server.respond("POST", "/me/tokens", 201, createdTokenBody("t-4", "forever", "tal_other"))
            g.server.clearRequests()
            vm.dismissSecret()
            vm.openCreate()
            vm.setName("forever")
            vm.create()
            vm.state.first { it.secret != null }
            advanceUntilIdle()
            val never =
                g.server.requests
                    .first { it.path == "/me/tokens" }
                    .body!!
                    .jsonObject
            assertFalse(never.containsKey("expires_in_days"), "never means the field is not sent at all")
            g.close()
        }

    /**
     * The secret exists for exactly as long as its panel does. `GET /me/tokens` has no such field and the API
     * stores only a hash, so a refetch cannot bring it back -- which is what the panel's "this is the only
     * time it is shown" promises, and what makes dropping it the only correct dismissal.
     * Mutation: keep `secret` on `dismissSecret` -> `assertNull(vm.state.value.secret)` fails.
     */
    @Test
    fun the_secret_is_published_once_and_is_gone_the_moment_it_is_dismissed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", "/me/tokens", 201, createdTokenBody("t-3", "backup", "tal_secret"))
            vm.openCreate()
            vm.setName("backup")
            vm.create()
            vm.state.first { it.secret != null }
            assertEquals(
                "tal_secret",
                vm.state.value.secret!!
                    .reveal(),
            )
            assertEquals("backup", vm.state.value.secretName)
            vm.dismissSecret()
            assertNull(vm.state.value.secret)
            vm.refresh()
            advanceUntilIdle()
            assertNull(vm.state.value.secret, "no listing carries a secret")
            g.close()
        }

    /**
     * The state is a `data class`, and a `data class`'s generated `toString()` prints every field: a crash
     * report, the Compose layout inspector and any stray `println` all reach for exactly that. The value
     * class is what makes "never logged" a property of the type rather than a rule people remember.
     * Mutation: delete `TokenSecret.toString()` -> the first assertion reads `TokenSecret(value=tal_abc)`.
     */
    @Test
    fun the_secret_never_prints_itself() =
        runTest {
            assertEquals("TokenSecret(hidden)", TokenSecret("tal_abc").toString())
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("POST", "/me/tokens", 201, createdTokenBody("t-3", "backup", "tal_abc"))
            vm.openCreate()
            vm.setName("backup")
            vm.create()
            vm.state.first { it.secret != null }
            assertFalse(
                vm.state.value
                    .toString()
                    .contains("tal_abc"),
                "the state must not print the secret",
            )
            g.close()
        }

    /**
     * A blank name never leaves the device. The API answers 422 on `name`; a round trip for an answer an
     * `isBlank()` already holds can only fail for a second, confusing reason.
     * Mutation: remove the guard -> `assertTrue(g.server.calls().none { ... })` fails.
     */
    @Test
    fun a_blank_name_never_leaves_the_device() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.clearRequests()
            vm.openCreate()
            vm.setName("   ")
            vm.create()
            advanceUntilIdle()
            assertTrue(g.server.calls().none { it == "POST /me/tokens" }, "the app already knows this answer")
            assertEquals(AuthCopy.TOKEN_NAME_REQUIRED, vm.state.value.nameError)
            g.close()
        }

    /**
     * The only refusal a person can fix, and fixing it means typing another name -- so it lands on the name
     * box and the panel stays open with what they typed still in it.
     * Mutation: close the panel on any error -> `assertTrue(vm.state.value.creating)` fails.
     */
    @Test
    fun a_duplicate_name_lands_on_the_name_box_and_the_panel_stays_open() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.fail("POST", "/me/tokens", 409, "token_name_taken")
            vm.openCreate()
            vm.setName("backup")
            vm.create()
            vm.state.first { it.nameError != null }
            assertEquals(AuthCopy.TOKEN_NAME_TAKEN, vm.state.value.nameError)
            assertTrue(vm.state.value.creating, "the name is corrected in place")
            assertEquals("backup", vm.state.value.name)
            assertNull(vm.state.value.secret)
            g.close()
        }

    /**
     * `403 forbidden` + `details.reason = session_required`: an API token may not mint another one, because a
     * token that could would be a token that cannot be revoked.
     * Mutation: drop the reason check in `createTokenFailure` -> the assertion reads "Something went wrong".
     */
    @Test
    fun an_api_token_cannot_mint_a_token_and_is_told_why() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.fail(
                "POST",
                "/me/tokens",
                403,
                "forbidden",
                details = buildJsonObject { put("reason", AuthCopy.REASON_SESSION_REQUIRED) },
            )
            vm.openCreate()
            vm.setName("backup")
            vm.create()
            vm.state.first { it.errorMessage != null }
            assertEquals(AuthCopy.SESSION_REQUIRED, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * The row marked `current` is this device: revoking it is signing out, and deleting it by id would leave
     * the app holding a bearer the server has already forgotten.
     * Mutation: treat `current` like any other row -> `assertNull(g.session.current.value)` fails.
     */
    @Test
    fun revoking_the_current_row_signs_out_and_revoking_another_refetches() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = ready(g)
            g.server.respond("DELETE", "/me/tokens/t-2", 204, null)
            g.server.respond("GET", "/me/tokens", 200, bodies(sessionRow))
            g.server.clearRequests()
            vm.revoke("t-2")
            vm.state.first { it.tokens.size == 1 }
            assertEquals(
                listOf("t-1"),
                vm.state.value.tokens
                    .map { it.id },
            )
            assertNull(vm.state.value.busyTokenId)
            assertEquals(listOf("/me/tokens/t-2", "/me/tokens"), g.server.requests.map { it.path })

            g.server.respond("POST", "/auth/logout", 204, null)
            g.server.clearRequests()
            vm.revoke("t-1")
            g.session.current.first { it == null }
            assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path })
            assertNull(g.session.current.value)
            g.close()
        }
}
