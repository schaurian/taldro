package com.taldro.app.net

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `GET /api/v1/server` is the route that decides which auth controls exist at all. These tests are about
 * the seam, not about a screen: what it publishes before anybody asks, when it asks again, and what it
 * does when it cannot ask.
 */
class ServerCapabilitiesTest {
    private lateinit var sh: TestGraph

    @AfterTest
    fun tearDown() {
        if (::sh.isInitialized) sh.close()
    }

    /**
     * Before anything is asked the app holds [AuthCapability.UNKNOWN], and that is not a placeholder: it is
     * the state in which "Forgot password?" is composed nowhere and the invite field is optional -- which is
     * exactly the screen this app shipped before this plan. A default of `email = true` would draw a link
     * that answers 503.
     * Mutation: start `mutableAuth` at `AuthCapability(email = true, registration = null)` -> the first
     * assertion fails.
     */
    @Test
    fun nothing_is_offered_before_the_server_has_been_asked() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)
            assertTrue(sh.server.calls().isEmpty(), "asking is explicit; construction asks nothing")
        }

    /**
     * The document's three values become the two the app uses. `version` is deliberately dropped: Settings
     * renders the APP's version, and a second version string on the same screen is a question, not an answer.
     * Mutation: read `email = false` in `toAuthCapability` -> the `email` assertion fails.
     */
    @Test
    fun the_server_document_becomes_the_capability() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(registration = "invite", email = true)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(
                AuthCapability(email = true, registration = Registration.INVITE),
                sh.graph.capabilities.auth.value,
            )
        }

    /**
     * A second screen on the same server does not ask again -- the answer is configuration, and one anonymous
     * round trip per origin is the budget. `force` is for the server field on sign-in, which is where a person
     * points the app somewhere new.
     * Mutation: drop the `current == asked` guard -> `assertEquals(1, ...)` reads 2.
     */
    @Test
    fun the_same_origin_is_asked_once_and_force_asks_again() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(1, sh.server.calls().count { it == "GET /server" })
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(2, sh.server.calls().count { it == "GET /server" })
        }

    /**
     * With no origin there is nothing to ask. `BaseUrl` itself can never be empty -- `normalize` refuses the
     * empty string -- which is why [ServerCapabilities] takes the origin as a flow rather than as a `BaseUrl`:
     * a host that has not resolved one yet hands over an empty flow, and a request to a relative URL is the
     * one request `LastBaseUrlTest` asserts a session-less boot never makes.
     * Mutation: remove `if (current.isEmpty()) return` -> `assertTrue(sh.server.calls().isEmpty())` fails.
     */
    @Test
    fun an_empty_origin_is_not_asked_at_all() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            val noOrigin = ServerCapabilities(sh.graph.client, MutableStateFlow(""))
            noOrigin.refresh(force = true)
            advanceUntilIdle()
            assertTrue(sh.server.calls().isEmpty(), "there is no server to ask yet")
            assertEquals(AuthCapability.UNKNOWN, noOrigin.auth.value)
        }

    /**
     * A server that cannot be asked offers nothing. Not an error banner, not a retry loop, and above all not a
     * remembered "yes" from the last server: the safe half of "hide what the server cannot do" is the half
     * that has to hold when the network is the thing that is missing. `asked` is cleared with it, so the next
     * attempt is a real one.
     * Mutation: leave `mutableAuth.value` alone in the `Err` arm -> the second assertion still reads
     * `email = true`.
     */
    @Test
    fun a_server_that_cannot_be_asked_offers_nothing() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(registration = "open", email = true)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertTrue(sh.graph.capabilities.auth.value.email)
            // Twice: `TaldroClient` installs `HttpRequestRetry` with `maxRetries = 1` and retries any GET that
            // threw, so a single transport failure never reaches the caller. The plan's one-shot fault was
            // written against a client that does not retry; the client on `main` is the authority.
            sh.server.failNetwork("GET", "/server", times = 2)
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(AuthCapability.UNKNOWN, sh.graph.capabilities.auth.value)
        }
}
