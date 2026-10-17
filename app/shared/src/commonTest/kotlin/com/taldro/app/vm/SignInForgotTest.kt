package com.taldro.app.vm

import com.taldro.app.api.generated.models.Registration
import com.taldro.app.auth.AuthCopy
import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Sign-in's two new jobs: asking the server what it can do, and the forgot-password mode.
 *
 * The uniform answer is the subject of half this file. `POST /auth/forgot` answers 202 for an address with a
 * verified account, an address with an unverified one, an unknown address and a string that is not an address
 * -- and the screen has to be unable to tell them apart, because that indistinguishability IS the feature.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInForgotTest {
    private val base = "https://staging.api.taldro.com"
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(g: TestGraph) =
        SignInViewModel(
            account = g.account,
            session = g.session,
            baseUrl = g.graph.baseUrl,
            tokenName = "Pixel 6 (taldro)",
            capabilities = g.graph.capabilities,
        )

    private suspend fun TestScope.settled(
        vm: SignInViewModel,
        done: (SignInUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.state.first(done)
        advanceUntilIdle()
    }

    /**
     * Builds the screen, makes the one ask the screen makes as it composes, and drops it from the record.
     * `BaseUrl` never holds the empty string -- `normalize` refuses it, so the field starts at
     * `BaseUrl.DEFAULT` -- so that first ask is about the remembered origin, and it is why the reset link is
     * on screen before anybody touches the keyboard. The tests below are about what the KEYSTROKES cost.
     */
    private suspend fun TestScope.composed(g: TestGraph): SignInViewModel {
        val vm = viewModel(g)
        vm.refreshCapability()
        advanceUntilIdle()
        g.server.clearRequests()
        return vm
    }

    /**
     * Typing an address into the server field settles and then asks, once, on the debounce the invite preview
     * already uses. A request per keystroke against a half-typed origin would be a request per keystroke
     * against somebody else's server.
     * Mutation: ask in `setBaseUrl` without the delay -> `assertEquals(1, ...)` reads 4.
     */
    @Test
    fun the_server_is_asked_once_after_the_address_settles() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "invite", email = true)
            val vm = composed(g)
            listOf("https:", "https://stag", "https://staging.api.taldro.com/", base).forEach(vm::setBaseUrl)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.email }
            assertEquals(1, g.server.calls().count { it == "GET /server" })
            assertEquals(Registration.INVITE, vm.state.value.capability.registration)
            g.close()
        }

    /**
     * A server with no mail offers no reset, and the state says so rather than the screen deciding. There is
     * nothing on the other side of that button but a 503, and a button that can only fail is worse than none.
     * Mutation: publish `AuthCapability(email = true, ...)` in the Err/absent case -> `assertFalse` fails.
     */
    @Test
    fun a_server_without_mail_offers_no_reset() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "open", email = false)
            val vm = composed(g)
            vm.setBaseUrl(base)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.registration != null }
            assertFalse(vm.state.value.capability.email, "no mail, no reset")
            g.close()
        }

    /**
     * The whole of the reset the app performs: one `POST /auth/forgot` carrying the trimmed address, and one
     * sentence. Nothing is navigated, nothing is stored, and no token is touched -- the link goes to a mailbox
     * and opens the web (plan, "Which auth surfaces").
     * Mutation: send `entered.email` untrimmed -> `assertEquals("k@example.com", ...)` reads " k@example.com ".
     */
    @Test
    fun sending_a_reset_posts_the_trimmed_address_once_and_says_the_one_sentence() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = composed(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("  k@example.com  ")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            assertEquals(1, g.server.calls().count { it == "POST /auth/forgot" })
            assertEquals(
                "k@example.com",
                g.server.requests
                    .first { it.path == "/auth/forgot" }
                    .body!!
                    .jsonObject["email"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)
            assertTrue(vm.state.value.forgotSent)
            g.close()
        }

    /**
     * The same sentence for an address nobody has. The fake answers 202 for every address because the API
     * does; a fake that 404'd an unknown one would let a client ship the enumeration leak this endpoint exists
     * to prevent, which is why Task 1's mutation 9 is run here.
     * Mutation: make `FakeTaldroServer`'s `/auth/forgot` arm answer `notFound("user", ...)` -> the second
     * `assertEquals(AuthCopy.FORGOT_SENT, ...)` reads "Something went wrong".
     */
    @Test
    fun an_unknown_address_gets_the_same_sentence_as_a_known_one() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.addUser("known@taldro.test")
            val vm = composed(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("known@taldro.test")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            val forKnown = vm.state.value.errorMessage
            vm.closeForgot()
            vm.openForgot()
            vm.setEmail("nobody@taldro.test")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            assertEquals(AuthCopy.FORGOT_SENT, forKnown)
            assertEquals(AuthCopy.FORGOT_SENT, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * The two answers a forgot CAN carry, and neither of them says anything about the address: a per-IP
     * limiter that refused before the body was parsed, and a server whose mail was switched off after the app
     * asked. Both are about the server, which is why they may be said out loud.
     * Mutation: route the 429 through `mailFailure` -> the first assertion reads
     * "A mail went out a moment ago. Try again in 42 seconds."
     */
    @Test
    fun a_rate_limited_or_mail_less_forgot_says_which_of_the_two_it_was() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = composed(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("k@example.com")
            g.server.fail(
                "POST",
                "/auth/forgot",
                429,
                "rate_limited",
                details = buildJsonObject { put("retry_after_seconds", 42) },
            )
            vm.sendReset()
            settled(vm) { it.errorMessage != null }
            assertEquals(AuthCopy.tooManyAttempts(42), vm.state.value.errorMessage)
            assertFalse(vm.state.value.forgotSent, "a refusal is not a confirmation")

            g.server.fail(
                "POST",
                "/auth/forgot",
                503,
                "unavailable",
                details = buildJsonObject { put("reason", AuthCopy.REASON_EMAIL_DISABLED) },
            )
            vm.sendReset()
            settled(vm) { it.errorMessage == AuthCopy.MAIL_OFF }
            assertEquals(AuthCopy.MAIL_OFF, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * An invite-only server refuses a registration with no code as `403 forbidden` + reason
     * `registration_closed` (`api/src/auth/handlers.rs`), NOT as a 422 on the field -- which is what the
     * screen's only mapping expected before this task, so the refusal rendered as the bare word "forbidden".
     * Mutation: drop the `REASON_REGISTRATION_CLOSED` arm -> the assertion reads "Something went wrong".
     */
    @Test
    fun an_invite_only_server_says_so_when_it_refuses_a_registration() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "invite", email = true)
            val vm = composed(g)
            vm.setBaseUrl(base)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.registration != null }
            vm.toggleRegister()
            vm.setEmail("b@example.com")
            vm.setPassword("correct horse")
            vm.setDisplayName("B")
            g.server.fail(
                "POST",
                "/auth/register",
                403,
                "forbidden",
                details = buildJsonObject { put("reason", AuthCopy.REASON_REGISTRATION_CLOSED) },
            )
            vm.register()
            settled(vm) { it.errorMessage != null }
            assertEquals(AuthCopy.REGISTRATION_CLOSED, vm.state.value.errorMessage)
            assertTrue(vm.state.value.capability.inviteRequired)
            g.close()
        }

    /**
     * An open server's blocklist (403 `forbidden` + `email_disposable`) and its daily cap (503 `unavailable` +
     * `signups_paused_today`) each get their own sentence, the first on the email field as well.
     * Mutations: drop the `REASON_EMAIL_DISPOSABLE` arm -> the first assertion reads "Something went wrong"; drop
     * the `REASON_SIGNUPS_PAUSED` arm -> the last one does (with no request id: it is a 503).
     */
    @Test
    fun an_open_server_says_why_it_refused_a_registration() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "open", email = true)
            val vm = composed(g)
            vm.setBaseUrl(base)
            advanceTimeBy(PREVIEW_DEBOUNCE_MS + 1)
            settled(vm) { it.capability.registration != null }
            vm.toggleRegister()
            vm.setEmail("b@mailinator.com")
            vm.setPassword("correct horse")
            vm.setDisplayName("B")
            g.server.fail(
                "POST",
                "/auth/register",
                403,
                "forbidden",
                details = buildJsonObject { put("reason", AuthCopy.REASON_EMAIL_DISPOSABLE) },
            )
            vm.register()
            settled(vm) { it.errorMessage != null }
            assertEquals(AuthCopy.EMAIL_DISPOSABLE, vm.state.value.errorMessage)
            assertEquals(AuthCopy.EMAIL_DISPOSABLE, vm.state.value.fieldErrors["email"])

            vm.setEmail("b@example.com")
            g.server.fail(
                "POST",
                "/auth/register",
                503,
                "unavailable",
                details =
                    buildJsonObject {
                        put("reason", AuthCopy.REASON_SIGNUPS_PAUSED)
                        put("retry_after_seconds", 3600)
                    },
            )
            vm.register()
            settled(vm) { !it.busy && it.errorMessage != null }
            assertEquals(AuthCopy.SIGNUPS_PAUSED, vm.state.value.errorMessage)
            g.close()
        }

    /**
     * Leaving the forgot mode clears its confirmation. The sentence is about the tap that produced it, and a
     * screen that still read "a mail is on its way" after Back would be claiming a mail this session never
     * asked for.
     * Mutation: drop `forgotSent = false` from `closeForgot` -> `assertFalse` fails.
     */
    @Test
    fun leaving_the_forgot_mode_clears_its_sentence() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val vm = composed(g)
            vm.setBaseUrl(base)
            vm.openForgot()
            vm.setEmail("k@example.com")
            vm.sendReset()
            settled(vm) { it.forgotSent }
            vm.closeForgot()
            assertEquals(SignInMode.SignIn, vm.state.value.mode)
            assertFalse(vm.state.value.forgotSent)
            assertEquals(null, vm.state.value.errorMessage)
            g.close()
        }
}
