package com.taldro.app.auth

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One object decides whether the app is nagging about an unconfirmed address, and both places that nag read
 * it -- the banner on Home and the block in Settings. Two owners would be two answers, and the banner would
 * outlive the Resend that fixed it on one screen but not the other.
 */
class VerificationTest {
    private lateinit var sh: TestGraph

    @AfterTest
    fun tearDown() {
        if (::sh.isInitialized) sh.close()
    }

    private suspend fun TestScope.signedIn(
        g: TestGraph,
        verified: Boolean,
        email: Boolean = true,
    ) {
        g.server.setServer(registration = "open", email = email)
        val user = g.server.addUser("k@example.com", verified = verified)
        val home = g.server.addInventory("Home", user)
        g.graph.baseUrl.set("https://api.example")
        g.graph.capabilities.refresh()
        g.signedIn(user, home.id)
        advanceUntilIdle()
    }

    /**
     * Three conditions, and all three have to hold: a session, an unconfirmed address, and a server that
     * sends mail. A banner with a Resend on a mail-less instance would offer a button whose only possible
     * answer is 503.
     * Mutation: drop `capability.email &&` from the `show` expression -> the last assertion fails.
     */
    @Test
    fun the_banner_needs_a_session_an_unverified_address_and_a_server_with_mail() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            assertFalse(sh.graph.verification.state.value.show, "no session, no banner")
            signedIn(sh, verified = false)
            sh.graph.verification.state
                .first { it.show }
            assertEquals("k@example.com", sh.graph.verification.state.value.email)
            sh.close()

            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false, email = false)
            advanceUntilIdle()
            assertFalse(sh.graph.verification.state.value.show, "no mail on this server, no banner")
        }

    /**
     * A confirmed address shows nothing. `email_verified_at` is non-null on every account of a server with no
     * mail as well (the migration and `register` both set it), so this is the same rule seen from the other
     * side.
     * Mutation: read `user.emailVerifiedAt != null` -> `assertFalse` fails.
     */
    @Test
    fun a_verified_address_is_not_nagged_about() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = true)
            advanceUntilIdle()
            assertFalse(sh.graph.verification.state.value.show)
        }

    /**
     * A Resend is one request and one sentence, and then a `GET /me`: the API answers 202 whether it sent
     * anything or not ("or the address was already verified and nothing was sent"), so the only way the app
     * finds out that somebody opened the link on another device is to ask.
     * Mutation: drop the `session.refreshUser()` call -> `assertEquals(1, ... "GET /me")` reads 0.
     */
    @Test
    fun a_resend_sends_once_says_so_and_then_asks_who_we_are() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state
                .first { it.show }
            sh.server.respond("POST", "/me/verification/resend", 202, null)
            sh.server.clearRequests()
            sh.graph.verification.resend()
            sh.graph.verification.state
                .first { it.notice != null }
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "POST /me/verification/resend" })
            assertEquals(1, sh.server.calls().count { it == "GET /me" })
            assertEquals(AuthCopy.RESEND_SENT, sh.graph.verification.state.value.notice)
            assertFalse(sh.graph.verification.state.value.busy)
        }

    /**
     * The cooldown is the answer a Resend gets most often -- sixty seconds between two mails to one address --
     * and the number is the whole content of the message. "Something went wrong" there would send a person
     * tapping again immediately, which is the one thing that cannot work.
     * Mutation: route `RateLimited` through `mailFailure`'s generic `else` -> the assertion reads
     * "Something went wrong".
     */
    @Test
    fun a_resend_inside_the_cooldown_says_how_long_is_left() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state
                .first { it.show }
            sh.server.fail(
                "POST",
                "/me/verification/resend",
                429,
                "rate_limited",
                details = buildJsonObject { put("retry_after_seconds", 37) },
            )
            sh.graph.verification.resend()
            sh.graph.verification.state
                .first { it.notice != null }
            assertEquals(AuthCopy.mailRateLimited(37), sh.graph.verification.state.value.notice)
            assertTrue(sh.graph.verification.state.value.show, "a refused resend leaves the banner up")
        }

    /**
     * Two taps are one request. The button is in a banner that rides on every Home, so it is the easiest
     * control in the app to hit twice, and every extra hit spends a per-IP mail slot.
     * Mutation: remove the `if (busy.value) return` guard -> `assertEquals(1, ...)` reads 2.
     */
    @Test
    fun a_second_tap_while_the_first_is_in_flight_sends_nothing() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            signedIn(sh, verified = false)
            sh.graph.verification.state
                .first { it.show }
            val gate = sh.server.gate("POST", "/me/verification/resend", exact = true)
            sh.server.respond("POST", "/me/verification/resend", 202, null)
            sh.server.clearRequests()
            sh.graph.verification.resend()
            gate.arrived.await()
            sh.graph.verification.resend()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "POST /me/verification/resend" })
        }
}
