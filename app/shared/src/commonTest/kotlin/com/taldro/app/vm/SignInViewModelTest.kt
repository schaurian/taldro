package com.taldro.app.vm

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.taldro.app.auth.AuthCopy
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.plan.PlanCopy
import com.taldro.app.scan.LaunchInviteGate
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {
    private val base = "https://staging.api.taldro.com"
    private val t = "2026-09-11T00:00:00Z"
    private val tokenName = "Pixel 6 (taldro)"

    /** viewModelScope runs on Dispatchers.Main; the test scheduler drives it. */
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun userJson(id: String = "u1") =
        """{"id":"$id","email":"a@example.com","display_name":"A","created_at":"$t"}"""

    private fun authJson() = json("""{"token":"tal_new","user":${userJson()}}""")

    private fun inventoryJson(
        id: String,
        name: String,
    ) = """{"id":"$id","name":"$name","role":"editor","item_count":0,"created_at":"$t","updated_at":"$t"}"""

    private fun inventoriesJson(vararg inv: Pair<String, String>) =
        json(inv.joinToString(prefix = "[", postfix = "]") { (id, name) -> inventoryJson(id, name) })

    private fun viewModel(g: TestGraph) =
        SignInViewModel(
            account = g.account,
            session = g.session,
            baseUrl = g.graph.baseUrl,
            tokenName = tokenName,
            capabilities = g.graph.capabilities,
        )

    /**
     * Runs what is queued (the launched call reaches the fake, whose Unconfined engine answers inside that work, per
     * ruling S2), waits until the state is [done] — naming the state the call ends in — then runs what it queued.
     */
    private suspend fun TestScope.awaitState(
        vm: SignInViewModel,
        done: (SignInUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.state.first(done)
        advanceUntilIdle()
    }

    private fun TestGraph.bodyOf(path: String) =
        server.requests
            .first { it.path == path }
            .body
            ?.jsonObject

    private fun fillLogin(vm: SignInViewModel) {
        vm.setBaseUrl(base)
        vm.setEmail("a@example.com")
        vm.setPassword("correct horse")
    }

    private suspend fun TestScope.fillRegister(
        vm: SignInViewModel,
        code: String,
    ) {
        vm.setBaseUrl(base)
        vm.toggleRegister()
        vm.setEmail("b@example.com")
        vm.setPassword("correct horse")
        vm.setDisplayName("B")
        vm.setInviteCode(code)
        // A code starts the debounced preview, which on a device answers long before Register is tapped. Let it answer
        // here too (the fake has no route for it: "Unknown code"), or it races the register answer for inviteMessage.
        if (code.isNotBlank()) awaitState(vm) { it.inviteMessage != null }
    }

    @Test
    fun aSuccessfulLoginSignsInAndSelectsTheOnlyInventory() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", "/auth/login", 200, authJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals(
                "tal_new",
                g.session.current.value
                    ?.token,
            )
            assertEquals(
                base,
                g.session.current.value
                    ?.baseUrl,
            )
            assertEquals(
                "inv-a",
                g.session.active.value
                    ?.id,
            )
            assertEquals(
                tokenName,
                g
                    .bodyOf("/auth/login")
                    ?.get("token_name")
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals("", vm.state.value.password)
            assertNull(vm.state.value.error)
            g.close()
        }

    @Test
    fun invalidCredentialsRendersInlineAndKeepsTheEmail() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/login", 401, "invalid_credentials")
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals("Email or password is wrong", vm.state.value.errorMessage)
            assertEquals(
                "invalid_credentials",
                vm.state.value.error
                    ?.code,
            )
            assertEquals("a@example.com", vm.state.value.email)
            assertEquals(false, vm.state.value.busy)
            assertNull(g.session.current.value)
            g.close()
        }

    @Test
    fun emailTakenRendersOnTheEmailField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 409, "email_taken")
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(
                "email_taken",
                vm.state.value.error
                    ?.code,
            )
            assertEquals("That email is already registered", vm.state.value.fieldErrors["email"])
            g.close()
        }

    @Test
    fun anExpiredInviteRendersOnTheCodeField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 410, "invite_expired")
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(
                "invite_expired",
                vm.state.value.error
                    ?.code,
            )
            assertEquals(InviteCopy.EXPIRED, vm.state.value.errorMessage)
            assertEquals(InviteCopy.EXPIRED, vm.state.value.inviteMessage)
            g.close()
        }

    @Test
    fun anUnknownCodeSaysUnknownCode() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 404, "not_found")
            val vm = viewModel(g)
            fillRegister(vm, code = "nope")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(
                "not_found",
                vm.state.value.error
                    ?.code,
            )
            assertEquals("Unknown code", vm.state.value.errorMessage)
            g.close()
        }

    @Test
    fun anEmptyCodeSendsNoInviteCodeAndSaysInviteCodeNeeded() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            // What the API answers when no code is sent to an instance that already has users.
            g.server.fail(
                "POST",
                "/auth/register",
                422,
                "validation_failed",
                details = json("""[{"field":"invite_code","message":"is required"}]"""),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "   ")

            vm.register()
            awaitState(vm) { !it.busy }

            // API section 5: the field is omitted, so the first user of an empty instance can bootstrap.
            assertTrue("invite_code" !in (g.bodyOf("/auth/register") ?: error("no request")))
            assertEquals(
                "validation_failed",
                vm.state.value.error
                    ?.code,
            )
            assertEquals("Invite code needed", vm.state.value.errorMessage)
            assertEquals("Invite code needed", vm.state.value.inviteMessage)
            g.close()
        }

    @Test
    fun validationFailedFillsOneMessagePerField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/auth/register",
                422,
                "validation_failed",
                details =
                    json(
                        """[{"field":"email","message":"must contain @"},
                           {"field":"password","message":"must be 8 to 128 characters"}]""",
                    ),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(
                "validation_failed",
                vm.state.value.error
                    ?.code,
            )
            assertEquals(
                mapOf("email" to "must contain @", "password" to "must be 8 to 128 characters"),
                vm.state.value.fieldErrors,
            )
            g.close()
        }

    /**
     * 6.7, "unmapped fields into the screen's error line". SignIn has no input for `token_name` — the app builds it
     * from the device model — so without this the user would see only the envelope's bare "validation failed".
     */
    @Test
    fun aValidationErrorOnAFieldTheScreenHidesReachesTheErrorLine() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/auth/login",
                422,
                "validation_failed",
                message = "validation failed",
                details = json("""[{"field":"token_name","message":"must not contain control characters"}]"""),
            )
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals("must not contain control characters", vm.state.value.errorMessage)
            assertEquals(
                "validation_failed",
                vm.state.value.error
                    ?.code,
            )
            g.close()
        }

    /** 6.7: `internal` shows the request id, the one thing that lets a report be traced in the API's logs. */
    @Test
    fun aFiveHundredShowsTheRequestId() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/login", 500, "internal", message = "internal error")
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            // The fake stamps `fake-req-<n>`; login is the first request this test makes.
            assertEquals("Something went wrong (request fake-req-1)", vm.state.value.errorMessage)
            assertEquals(
                "internal",
                vm.state.value.error
                    ?.code,
            )
            g.close()
        }

    /** Only `internal` carries the id in 6.7; a 503 is a retry, not something to quote. */
    @Test
    fun aFiveOhThreeShowsNoRequestId() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/login", 503, "unavailable", message = "try again")
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals("Something went wrong", vm.state.value.errorMessage)
            assertEquals(
                "unavailable",
                vm.state.value.error
                    ?.code,
            )
            g.close()
        }

    @Test
    fun theInvitePreviewIsDebouncedAndReadsInventoryAsRole() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/invites/abc", 200, json("""{"inventory_name":"Home","role":"editor"}"""))
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.toggleRegister()

            vm.setInviteCode("ab")
            advanceTimeBy(PREVIEW_DEBOUNCE_MS - 1)
            vm.setInviteCode("abc")
            advanceTimeBy(PREVIEW_DEBOUNCE_MS - 1)
            // `/server` and nothing else: typing the server address now costs one anonymous capability ask on
            // the same debounce, and the invite preview still has not fired for either half-typed code.
            assertEquals(listOf("/server"), g.server.requests.map { it.path })
            awaitState(vm) { it.inviteMessage != null }

            assertEquals(listOf("/server", "/invites/abc"), g.server.requests.map { it.path })
            assertEquals("Home · Can edit", vm.state.value.inviteMessage)
            g.close()
        }

    /**
     * An invite link opened while signed out (`/invite/<code>`, AppGraph.launchInvites): Register, with the code in
     * its field and the preview fetched -- and nothing else sent until the person presses Register.
     */
    @Test
    fun anInviteLinkOpensRegisterWithTheCodeFilledIn() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.graph.baseUrl.set(base)
            g.server.respond("GET", "/invites/abc", 200, json("""{"inventory_name":"Home","role":"editor"}"""))
            val invites = LaunchInviteGate()
            invites.offer("abc")
            val vm =
                SignInViewModel(
                    account = g.account,
                    session = g.session,
                    baseUrl = g.graph.baseUrl,
                    tokenName = tokenName,
                    capabilities = g.graph.capabilities,
                    invites = invites,
                )
            awaitState(vm) { it.inviteMessage != null }

            assertEquals(SignInMode.Register, vm.state.value.mode)
            assertEquals("abc", vm.state.value.inviteCode)
            assertEquals("Home · Can edit", vm.state.value.inviteMessage)
            assertNull(invites.pending.value, "taken, so no other screen fills it in again")
            assertEquals(listOf("/invites/abc"), g.server.requests.map { it.path })
            g.close()
        }

    /** The register response carries the inventory the account landed in (4.2), so nothing is listed. */
    @Test
    fun aSuccessfulRegisterSelectsTheResponsesInventoryWithoutAFetch() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val registered = """{"token":"tal_new","user":${userJson()},"inventory":${inventoryJson(
                "inv-j",
                "Joined",
            )}}"""
            g.server.respond("POST", "/auth/register", 200, json(registered))
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(
                "inv-j",
                g.session.active.value
                    ?.id,
            )
            assertEquals("inv-j", g.tokenStore.stored?.activeInventoryId)
            // `/server` leads: `setBaseUrl` schedules the capability ask before the code field schedules the
            // preview, and both land on the same 400 ms debounce.
            assertEquals(
                listOf("/server", "/invites/invite-1", "/auth/register"),
                g.server.requests.map { it.path },
            )
            assertEquals("", vm.state.value.password)
            g.close()
        }

    /**
     * Publishing `current` swaps SignIn out, and TaldroApp clears the SignIn graph's view models with it; the
     * inventory pick that follows a login must not die with this view model's scope.
     */
    @Test
    fun aLoginStillSelectsTheInventoryWhenItsViewModelIsClearedMidway() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", "/auth/login", 200, authJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val listing = g.server.gate("GET", "/inventories")
            val owner = ViewModelStore()
            val vm =
                ViewModelProvider.create(
                    owner,
                    viewModelFactory { initializer { viewModel(g) } },
                )[SignInViewModel::class]
            fillLogin(vm)

            vm.submit()
            advanceUntilIdle()
            listing.arrived.await()
            assertEquals(
                "tal_new",
                g.session.current.value
                    ?.token,
                "signed in: the graph switch happens here",
            )
            owner.clear()
            listing.release.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                "inv-a",
                g.session.active.value
                    ?.id,
            )
            assertEquals("inv-a", g.tokenStore.stored?.activeInventoryId)
            g.close()
        }

    /**
     * The first account on a fresh self-hosted server. `GET /server` says `invite`, the person has no code,
     * and the API accepts them anyway because the instance is empty. Until this test the Register button was
     * disabled in exactly that state, so the one account the server would take could not be asked for from the
     * phone.
     *
     * MUST-RUN mutation: put the old block back where it can be reached from here -- an early
     * `if (entered.capability.inviteRequired && entered.inviteCode.isBlank()) return` at the top of
     * `register()`, which is what `registerBlocked` did to the button -> this fails with
     * "expected:<[/server, /auth/register]> but was:<[/server]>". The screen half of the same rule is
     * `SignInAuthSurfacesTest.theInviteFieldIsRequiredWhereTheServerSaidInviteAndRegisterStaysOn`.
     */
    @Test
    fun registerOnAFreshInviteOnlyServerWithNoCodeStillAsksTheApi() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.setServer(registration = "invite", email = false)
            val registered = """{"token":"tal_new","user":${userJson()},"inventory":${inventoryJson(
                "inv-first",
                "Home",
            )}}"""
            g.server.respond("POST", "/auth/register", 200, json(registered))
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.toggleRegister()
            vm.setEmail("b@example.com")
            vm.setPassword("correct horse")
            vm.setDisplayName("B")
            // No invite code, and the server said `invite`: the state the old `registerBlocked` refused.
            awaitState(vm) { it.capability.inviteRequired }

            vm.register()
            awaitState(vm) { !it.busy }

            // The request list leads, so the mutation above reads as a missing request rather than as a
            // NoSuchElementException out of `bodyOf`.
            assertEquals(listOf("/server", "/auth/register"), g.server.requests.map { it.path })
            // Sent as no code at all, not as an empty string -- an empty `invite_code` is a 422 on the field.
            assertNull(g.bodyOf("/auth/register")?.get("invite_code"))
            assertEquals(
                "inv-first",
                g.session.active.value
                    ?.id,
            )
            g.close()
        }

    /**
     * An address on the open internet with no encryption never reaches the network, whatever the switch says.
     * The refusal happens in the view model, before any credential is put on a wire -- and the anonymous
     * capability probe does not go either, because the app has already decided it will never use this server.
     *
     * MUST-RUN mutation: drop the `PlainOnThePublicInternet` arm from `applyBaseUrl` -> the first assertion
     * fails with "expected:<[]> but was:<[/auth/login, /inventories]>".
     *
     * It asserts after `advanceUntilIdle` rather than waiting for an error to appear: a test that waited on
     * `errorMessage != null` would, under that mutation, sit in `first {}` until `runTest` gave up after a
     * minute -- red, but red as a timeout, which says nothing about what went wrong.
     */
    @Test
    fun aPlainHttpServerOnTheInternetIsNeverDialled() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", "/auth/login", 200, authJson())
            val vm = viewModel(g)
            vm.setBaseUrl("http://taldro.example.com")
            vm.setEmail("a@example.com")
            vm.setPassword("correct horse")
            vm.setPlainHttpAccepted(true)

            vm.submit()
            advanceUntilIdle()

            assertEquals(emptyList(), g.server.requests.map { it.path })
            assertEquals(AuthCopy.PLAIN_HTTP_REFUSED, vm.state.value.errorMessage)
            assertNull(g.session.current.value)
            g.close()
        }

    /**
     * A private address is offered rather than assumed: without the confirmation nothing with a password in it
     * is sent. The anonymous `GET /server` is, so the screen can say what kind of server this is before the
     * person decides -- the asymmetry is the point, and it is what the two request lists below record.
     *
     * MUST-RUN mutation: drop the `plainHttpAccepted` guard from `applyBaseUrl` -> the first assertion fails
     * with "expected:<[/server]> but was:<[/auth/login, /inventories, /server]>" -- the debounced probe
     * lands last there. As in the test above, the assertion
     * comes after `advanceUntilIdle` rather than after a wait on an error that the mutation never produces.
     */
    @Test
    fun aPlainHttpServerOnYourOwnNetworkWaitsForTheConfirmation() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", "/auth/login", 200, authJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val vm = viewModel(g)
            vm.setBaseUrl("http://192.168.1.50:8081")
            vm.setEmail("a@example.com")
            vm.setPassword("correct horse")

            vm.submit()
            advanceUntilIdle()

            assertEquals(listOf("/server"), g.server.requests.map { it.path })
            assertEquals(AuthCopy.PLAIN_HTTP_NOT_CONFIRMED, vm.state.value.errorMessage)

            vm.setPlainHttpAccepted(true)
            vm.submit()
            awaitState(vm) { !it.busy && it.errorMessage == null }

            assertTrue("/auth/login" in g.server.requests.map { it.path }, "the confirmation dials it")
            assertEquals(
                "http://192.168.1.50:8081",
                g.session.current.value
                    ?.baseUrl,
            )
            g.close()
        }

    /**
     * A registration whose invite would take a seat that does not exist is refused WHOLE -- no account was created
     * (API decided question 19) -- and the sentence says so, and what to ask the inviter for.
     * Mutation: drop the `PlanRefused` arm of `message` -> the line reads the generic "Something went wrong".
     */
    @Test
    fun aRegistrationWithEverySeatTakenCreatesNothingAndSaysSo() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/auth/register",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 1L, "used" to 1L),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(PlanCopy.SEATS_REGISTER_REFUSED, vm.state.value.errorMessage)
            assertEquals(
                "forbidden",
                vm.state.value.error
                    ?.code,
            )
            assertNull(g.session.current.value)
            g.close()
        }
}
