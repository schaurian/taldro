package com.taldro.app.net

import com.taldro.app.ai.AiCapability
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.api.generated.models.ReceiptInputs
import com.taldro.app.api.generated.models.ReceiptPhotoMode
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCapability
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `GET /api/v1/server` is the route that decides which auth controls and which AI controls exist at all.
 * These tests are about the seam, not about a screen: what it publishes before anybody asks, when it asks
 * again, and what it does when it cannot ask.
 *
 * Both halves live here because both come out of the one document. The AI lane's plan names a second file
 * under `ai/`; its own ruling 3 puts the seam in `net/`, and a second test class of the same name in a
 * second package would describe the same object twice.
 */
class ServerCapabilitiesTest {
    /** The capability of a server with drafts and nothing else: what slice 1's cases have always meant. */
    private val draftsOnly = AiCapability(drafts = true, ask = false, generic = false, smartSearch = false)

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

    /**
     * Before anything is asked the app holds [AiCapability.NONE], and that is not a placeholder: it is the
     * state in which no AI control is composed anywhere. A default of `drafts = true` would draw a button
     * against a server that answers 503.
     * Mutation: start `mutableAi` at a capability with `drafts = true` -> the assertion fails.
     */
    @Test
    fun no_ai_is_offered_before_the_server_has_been_asked() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)
            assertTrue(sh.server.calls().isEmpty(), "asking is explicit; construction asks nothing")
        }

    /**
     * The document's `ai` object becomes the two booleans the app uses. `ask` and `smart_search` are
     * deliberately dropped: both are false in this release, and a field that only ever says no is a field
     * somebody will one day read as a promise.
     * Mutation: read `generic = false` in `toCapability` -> the `generic` assertion fails.
     */
    @Test
    fun the_ai_object_becomes_the_capability() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(drafts = true, generic = true)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(
                AiCapability(
                    drafts = true,
                    ask = false,
                    generic = true,
                    smartSearch = false,
                    // #377: `ai.receipt_inputs` is always sent and read as it is; `receipts` follows the server.
                    receipts = false,
                    receiptInputs = ReceiptInputs(maxLines = 40, pdf = true, photo = ReceiptPhotoMode.OFF, text = true),
                ),
                sh.graph.capabilities.ai.value,
            )
        }

    /**
     * A server that cannot be asked offers no AI either. The safe half of "AI is invisible when no provider
     * is configured" is the half that has to hold when the network is the thing that is missing.
     * Mutation: leave `mutableAi.value` alone in the `Err` arm -> the last assertion still reads
     * `drafts = true`.
     */
    @Test
    fun a_server_that_cannot_be_asked_offers_no_ai() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.server.setServer(drafts = true, generic = false)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertTrue(sh.graph.capabilities.ai.value.drafts)
            // Twice: the client retries a GET that threw exactly once (see the KDoc above).
            sh.server.failNetwork("GET", "/server", times = 2)
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)
        }

    /**
     * The Settings switch resolved. Never chosen means ON, but only where there is AI to turn on: a server
     * without it must not be left showing a switch that promises something it cannot do.
     * Mutation: return `choice ?: true` without the `capability.drafts &&` -> the first assertion fails.
     */
    @Test
    fun the_switch_defaults_on_only_where_the_server_has_ai() {
        assertEquals(false, autoDraftEnabled(choice = null, capability = AiCapability.NONE))
        assertEquals(true, autoDraftEnabled(choice = null, capability = draftsOnly))
        assertEquals(false, autoDraftEnabled(choice = false, capability = draftsOnly))
        assertEquals(true, autoDraftEnabled(choice = true, capability = draftsOnly))
        assertEquals(false, autoDraftEnabled(choice = true, capability = AiCapability.NONE))
    }

    /**
     * The operator's own links reach the app, and an operator who named none gets none -- not taldro.com's,
     * whose policy does not speak for their server. A server older than the field keeps the published app's.
     * Mutation: make `toServerLegal` return [ServerLegal.HOSTED] whatever the server sent -> the second and
     * third assertions fail.
     */
    @Test
    fun the_operators_links_replace_the_published_apps() =
        runTest {
            sh = TestGraph(scheduler = testScheduler)
            sh.graph.baseUrl.set("https://api.example")
            sh.graph.capabilities.refresh()
            advanceUntilIdle()
            assertEquals(ServerLegal.HOSTED, sh.graph.capabilities.legal.value, "an older server: the app's own")

            sh.server.serverLegal =
                buildJsonObject {
                    put("privacy_url", "https://example.org/privacy")
                    put("ai_privacy_url", "https://example.org/privacy#ai")
                    put("support_email", "help@example.org")
                }
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(
                ServerLegal("https://example.org/privacy", "https://example.org/privacy#ai", "help@example.org"),
                sh.graph.capabilities.legal.value,
            )

            sh.server.serverLegal =
                buildJsonObject {
                    put("privacy_url", JsonNull)
                    put("ai_privacy_url", JsonNull)
                    put("support_email", JsonNull)
                }
            sh.graph.capabilities.refresh(force = true)
            advanceUntilIdle()
            assertEquals(ServerLegal(null, null, null), sh.graph.capabilities.legal.value)
        }
}
