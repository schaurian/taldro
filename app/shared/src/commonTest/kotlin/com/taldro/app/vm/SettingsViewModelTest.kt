package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.fieldDetails
import com.taldro.app.fake.inventoryIdsDetails
import com.taldro.app.fake.summaries
import com.taldro.app.fake.summary
import com.taldro.app.fake.tokenBody
import com.taldro.app.fake.userBody
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.platform.ThemePreference
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsViewModelTest {
    private fun settings(g: TestGraph) =
        SettingsViewModel(
            session = g.session,
            account = g.graph.account,
            inventories = g.graph.inventories,
            exports = g.graph.exports,
            active = g.active,
            preferences = g.graph.preferences,
            verification = g.graph.verification,
            capabilities = g.graph.capabilities,
            baseUrl = g.graph.baseUrl,
            version = "1.4.0",
            scope = g.scope,
        )

    /**
     * Pumps the scheduler, which carries the launched call to the fake and back (its engine is `Unconfined`), then
     * names the state the case waits for — [flow] is [done] — and pumps once more for what that state queued.
     */
    private suspend fun <T> TestScope.awaitState(
        flow: StateFlow<T>,
        done: (T) -> Boolean,
    ) {
        advanceUntilIdle()
        flow.first { done(it) }
        advanceUntilIdle()
    }

    /** Every case starts signed in with a token list on screen; this is that setup, in one place. */
    private suspend fun TestScope.settingsWithTokens(
        g: TestGraph,
        tokens: JsonArray = bodies(),
    ): SettingsViewModel {
        g.server.respond("GET", "/me/tokens", 200, tokens)
        val vm = settings(g)
        awaitState(vm.state) { !it.tokensLoading }
        return vm
    }

    /**
     * Redesign spec 3.7: "the signed-in email (fetched by GET /me and rendered NOWHERE today)".
     *
     * MUTATION that fails this test: drop `email = ambient.email` from the `mutable.update` in
     * `SettingsViewModel`'s init (or `email = user?.email.orEmpty()` from the `Ambient` it is built from). The
     * state keeps its `""` default, "Your account" heads a block that cannot say which account it is, and the
     * one question that section could not answer stays unanswered.
     */
    @Test
    fun the_signed_in_address_reaches_the_state_for_your_account_to_render() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            val vm = settingsWithTokens(g)

            assertEquals("owner@taldro.test", vm.state.value.email)
            assertEquals("owner", vm.state.value.savedDisplayName, "the display name is still its own field")
        }

    @Test
    fun a_password_change_reports_its_field_error_and_a_success_refetches_the_token_list() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            val vm =
                settingsWithTokens(
                    g,
                    bodies(tokenBody("t-1", "phone", current = true), tokenBody("t-2", "tablet", current = false)),
                )
            assertEquals(
                listOf("t-1", "t-2"),
                vm.state.value.tokens
                    .map { it.id },
            )

            g.server.clearRequests()
            g.server.fail(
                "POST",
                "/me/password",
                422,
                "validation_failed",
                details = fieldDetails("new_password" to "must be 8 to 128 characters"),
            )
            vm.setCurrentPassword("correct horse")
            vm.setNewPassword("short")
            vm.savePassword()
            awaitState(vm.state) { it.error != null }

            assertEquals("must be 8 to 128 characters", vm.state.value.fieldErrors["new_password"])
            assertEquals(
                "validation_failed",
                vm.state.value.error
                    ?.code,
            )
            assertEquals("short", vm.state.value.newPassword, "a rejected change keeps what was typed")
            assertEquals(listOf("/me/password"), g.server.requests.map { it.path }, "no refetch after a failure")

            g.server.clearRequests()
            g.server.respond("POST", "/me/password", 204, null)
            g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
            vm.setNewPassword("a longer password")
            vm.savePassword()
            awaitState(vm.state) { it.tokens.size == 1 }

            assertTrue(vm.state.value.passwordChanged)
            assertEquals("", vm.state.value.newPassword)
            assertEquals("", vm.state.value.currentPassword)
            assertTrue(
                vm.state.value.fieldErrors
                    .isEmpty(),
            )
            assertEquals(
                listOf("t-1"),
                vm.state.value.tokens
                    .map { it.id },
                "the server revoked every other token",
            )
            assertEquals(listOf("/me/password", "/me/tokens"), g.server.requests.map { it.path })
            g.close()
        }

    @Test
    fun a_wrong_current_password_lands_on_its_field_and_never_signs_out() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.fail("POST", "/me/password", 401, "invalid_credentials")
            vm.setCurrentPassword("wrong")
            vm.setNewPassword("a longer password")
            vm.savePassword()
            awaitState(vm.state) { it.error != null }

            assertEquals("Current password is wrong", vm.state.value.fieldErrors["current_password"])
            assertEquals(
                "invalid_credentials",
                vm.state.value.error
                    ?.code,
            )
            assertFalse(vm.state.value.passwordChanged)
            assertTrue(g.session.current.value != null, "invalid_credentials never signs out (11.4)")
            g.close()
        }

    @Test
    fun the_display_name_saves_once_and_reports_its_field_error() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.clearRequests()
            g.server.fail(
                "PATCH",
                "/me",
                422,
                "validation_failed",
                details = fieldDetails("display_name" to "is required"),
            )
            vm.setDisplayName("")
            vm.saveDisplayName()
            awaitState(vm.state) { it.error != null }
            assertEquals("is required", vm.state.value.fieldErrors["display_name"])

            g.server.respond("PATCH", "/me", 200, userBody(owner.id, owner.email, "New Name"))
            vm.setDisplayName(" New Name ")
            vm.saveDisplayName()
            awaitState(vm.state) { it.savedDisplayName == "New Name" }

            assertEquals("New Name", vm.state.value.savedDisplayName)
            assertEquals("New Name", vm.state.value.displayName)
            assertFalse(vm.state.value.displayNameDirty)
            assertEquals(listOf("/me", "/me"), g.server.requests.map { it.path }, "one PATCH per save, no refetch")
            assertEquals(
                "New Name",
                g.server.requests
                    .last()
                    .body
                    ?.fieldText("display_name"),
                "the trimmed name",
            )
            g.close()
        }

    @Test
    fun revoking_another_token_removes_its_row() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/me/tokens",
                200,
                bodies(tokenBody("t-1", "phone", current = true), tokenBody("t-2", "tablet", current = false)),
            )
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.clearRequests()
            g.server.respond("DELETE", "/me/tokens/t-2", 204, null)
            g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
            vm.revokeToken("t-2")
            awaitState(vm.state) { it.tokens.size == 1 }

            assertEquals(
                listOf("t-1"),
                vm.state.value.tokens
                    .map { it.id },
            )
            assertNull(vm.state.value.busyTokenId)
            assertEquals(listOf("/me/tokens/t-2", "/me/tokens"), g.server.requests.map { it.path })
            assertEquals(listOf("DELETE", "GET"), g.server.requests.map { it.method })
            g.close()
        }

    @Test
    fun revoking_the_current_token_signs_out_instead_of_deleting_it() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies(tokenBody("t-1", "phone", current = true)))
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.clearRequests()
            g.server.respond("POST", "/auth/logout", 204, null)
            vm.revokeToken("t-1")
            awaitState(g.session.current) { it == null }

            assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path })
            assertNull(g.session.current.value)
            assertNull(g.tokenStore.stored)
            g.close()
        }

    @Test
    fun sign_out_wipes_the_session_even_when_logout_fails() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.clearRequests()
            g.server.fail("POST", "/auth/logout", 500, "internal")
            vm.signOut()
            awaitState(g.session.current) { it == null }

            assertEquals(listOf("/auth/logout"), g.server.requests.map { it.path }, "best effort, once")
            assertNull(g.session.current.value)
            assertNull(g.tokenStore.stored)
            assertNull(g.active.current.value)
            g.close()
        }

    @Test
    fun leave_refused_by_last_owner_names_the_inventory_and_changes_nothing() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.fail(
                "DELETE",
                "/inventories/${home.id}/members/${owner.id}",
                409,
                "last_owner",
                details = inventoryIdsDetails(home.id),
            )
            vm.leave()
            awaitState(vm.state) { it.error != null }

            val error = assertIs<TaldroError.LastOwner>(vm.state.value.error)
            assertEquals(listOf(home.id), error.inventoryIds, "a member route names only its own inventory")
            assertEquals("last_owner", error.code)
            assertContains(
                vm.state.value.errorMessage
                    .orEmpty(),
                "Home",
            )
            assertEquals(home.id, g.active.id, "a refused leave keeps the active inventory")
            g.close()
        }

    @Test
    fun leaving_hands_the_inventory_to_the_gone_rule() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val garage = g.server.addInventory("Garage", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            val events = mutableListOf<SettingsEvent>()
            g.scope.launch { vm.events.collect { events += it } }
            awaitState(vm.state) { !it.tokensLoading }

            g.server.respond("DELETE", "/inventories/${home.id}/members/${owner.id}", 204, null)
            g.server.respond("GET", "/inventories", 200, summaries(garage))
            vm.leave()
            awaitState(g.active.current) { it?.id == garage.id }

            assertEquals(listOf<SettingsEvent>(SettingsEvent.Left), events.toList())
            assertEquals(garage.id, g.active.id, "one inventory left, so 6.8 phase three selects it")
            assertIs<com.taldro.app.auth.SessionNotice.AccessLost>(g.session.notice.value)
            assertNull(vm.state.value.error)
            g.close()
        }

    @Test
    fun the_two_scanner_preferences_toggle_their_backing_state() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            assertTrue(vm.state.value.hapticsEnabled)
            assertTrue(vm.state.value.keepAwake)
            vm.setHaptics(false)
            vm.setKeepAwake(false)
            advanceUntilIdle()

            assertFalse(vm.state.value.hapticsEnabled)
            assertFalse(vm.state.value.keepAwake)
            assertFalse(g.haptics.enabled, "the Haptics seam is the one the pipeline plays through")
            assertEquals("Home", vm.state.value.inventoryName)
            assertEquals("1.4.0", vm.state.value.version)
            g.close()
        }

    /** The owner asked for System / Light / Dark in Settings, remembered across restarts. */
    @Test
    fun the_theme_choice_defaults_to_system_and_is_written_through_to_its_store() =
        runTest {
            val remembered = ThemePreference.InMemory()
            val g = TestGraph(scheduler = testScheduler, themePreference = remembered)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            assertEquals(ThemeChoice.SYSTEM, vm.state.value.theme, "System is the default (it follows the phone)")

            vm.setTheme(ThemeChoice.DARK)
            advanceUntilIdle()
            assertEquals(ThemeChoice.DARK, vm.state.value.theme)
            assertEquals(ThemeChoice.DARK, g.graph.preferences.theme.value, "TaldroApp reads the same flow")
            assertEquals(ThemeChoice.DARK, remembered.read(), "and the store outlives the process")

            vm.setTheme(ThemeChoice.LIGHT)
            advanceUntilIdle()
            assertEquals(ThemeChoice.LIGHT, vm.state.value.theme)
            assertEquals(ThemeChoice.LIGHT, remembered.read())
            g.close()
        }

    /** A graph built over a store that already holds a choice starts there, without anyone setting it. */
    @Test
    fun a_remembered_theme_is_in_force_before_settings_is_ever_opened() =
        runTest {
            val remembered = ThemePreference.InMemory(ThemeChoice.DARK)
            val g = TestGraph(scheduler = testScheduler, themePreference = remembered)
            assertEquals(ThemeChoice.DARK, g.graph.preferences.theme.value)
            g.close()
        }

    // --- 4.8: rename and delete the inventory, delete the account ---

    @Test
    fun renaming_the_inventory_sends_only_the_name_and_refreshes_the_summary() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()
            // The in-memory model has no PATCH /inventories/{inv}, so the route is canned (plan defects, 2).
            g.server.respond("PATCH", "/inventories/${home.id}", 200, summary(home.copy(name = "Garage")))

            vm.setInventoryName(" Garage ")
            assertTrue(vm.state.value.inventoryNameDirty)
            vm.saveInventoryName()
            awaitState(vm.state) { !it.inventoryNameBusy }

            val patch = g.server.requests.single { it.method == "PATCH" }
            assertEquals("/inventories/${home.id}", patch.path)
            assertEquals("Garage", patch.body!!.fieldText("name"), "trimmed, and the only field sent")
            // refreshInventories re-sets ActiveInventory from the fresh summary, which is what renames the chip.
            assertTrue(g.server.requests.any { it.method == "GET" && it.path == "/inventories" })
            assertEquals("", vm.state.value.inventoryNameDraft)
            g.close()
        }

    @Test
    fun deleting_the_inventory_hands_it_to_the_gone_rule() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val garage = g.server.addInventory("Garage", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            val events = mutableListOf<SettingsEvent>()
            g.scope.launch { vm.events.collect { events += it } }
            awaitState(vm.state) { !it.tokensLoading }

            g.server.respond("DELETE", "/inventories/${home.id}", 204, null)
            g.server.respond("GET", "/inventories", 200, summaries(garage))
            vm.deleteInventory()
            advanceUntilIdle()

            assertEquals(
                listOf<SettingsEvent>(SettingsEvent.Left),
                events.toList(),
                "the screen pops to Scan, as after a leave",
            )
            assertEquals(garage.id, g.active.id, "6.8 picked the one that is left")
            g.close()
        }

    /**
     * A refused irreversible action must leave a coherent screen: the banner readable, the busy flag down (no
     * spinner that never resolves) and **no** `Left` event, because the inventory is still there and popping to
     * `Scan` would send the user to a screen for an inventory that was never deleted.
     */
    @Test
    fun a_refused_inventory_delete_shows_the_error_and_navigates_nowhere() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            val vm = settingsWithTokens(g)
            val events = mutableListOf<SettingsEvent>()
            g.scope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()

            g.server.fail(
                "DELETE",
                "/inventories/${home.id}",
                409,
                "last_owner",
                details = inventoryIdsDetails(home.id),
            )
            vm.deleteInventory()
            awaitState(vm.state) { it.error != null }

            assertFalse(vm.state.value.deleteInventoryBusy, "the control comes back; no spinner that never ends")
            assertEquals(
                "last_owner",
                vm.state.value.error
                    ?.code,
                "settings.errorCode renders this",
            )
            // `assertContains(CharSequence, CharSequence, …)`'s third parameter is `ignoreCase`, not the
            // message, so the message is named.
            assertContains(
                vm.state.value.errorMessage
                    .orEmpty(),
                "Home",
                message = "the banner names the inventory",
            )
            assertEquals(emptyList(), events, "nothing was deleted, so the screen must not pop to Scan")
            assertEquals(home.id, g.active.id, "the inventory is still active and still exists")
            assertTrue(g.session.current.value != null, "and nobody was signed out")
            g.close()
        }

    /** The same contract for a refused account delete: the field error shows, and nothing navigates or wipes. */
    @Test
    fun a_refused_account_delete_keeps_the_session_and_navigates_nowhere() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            val vm = settingsWithTokens(g)
            val events = mutableListOf<SettingsEvent>()
            g.scope.launch { vm.events.collect { events += it } }
            advanceUntilIdle()

            g.server.fail("DELETE", "/me", 401, "invalid_credentials")
            vm.setDeleteAccountPassword("wrong")
            vm.deleteAccount()
            awaitState(vm.state) { !it.deleteAccountBusy }

            assertEquals("That password is wrong", vm.state.value.fieldErrors["password"])
            assertFalse(vm.state.value.deleteAccountBusy)
            assertEquals(emptyList(), events)
            assertTrue(g.tokenStore.stored != null, "still signed in")
            assertEquals(
                "wrong",
                vm.state.value.deleteAccountPassword,
                "the typed password survives, so the row stays composed and the user can correct it",
            )
            g.close()
        }

    @Test
    fun neither_inventory_write_is_offered_or_sent_for_an_editor() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val editor = g.server.addUser("editor@taldro.test")
            g.server.addMember(home.id, editor, "editor")
            g.signedIn(editor, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()

            assertFalse(vm.state.value.isOwner, "the screen hides both controls")
            vm.setInventoryName("Garage")
            vm.saveInventoryName()
            vm.deleteInventory()
            advanceUntilIdle()

            assertTrue(
                g.server.requests.none { it.method == "PATCH" || it.method == "DELETE" },
                "the view model refuses even if a stale recomposition taps",
            )
            g.close()
        }

    @Test
    fun deleting_the_account_sends_the_typed_password_and_wipes_the_session() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }
            g.server.clearRequests()
            g.server.respond("DELETE", "/me", 204, null)

            vm.setDeleteAccountPassword("hunter2")
            vm.deleteAccount()
            advanceUntilIdle()

            val sent = g.server.requests.single { it.method == "DELETE" && it.path == "/me" }
            assertEquals("hunter2", sent.body!!.fieldText("password"))
            assertNull(g.tokenStore.stored, "the token died with the account")
            g.close()
        }

    @Test
    fun a_wrong_password_lands_on_the_delete_field_and_a_last_owner_names_the_inventories() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond("GET", "/me/tokens", 200, bodies())
            val vm = settings(g)
            awaitState(vm.state) { !it.tokensLoading }

            g.server.fail("DELETE", "/me", 401, "invalid_credentials")
            vm.setDeleteAccountPassword("wrong")
            vm.deleteAccount()
            awaitState(vm.state) { !it.deleteAccountBusy }
            // The refusal belongs to this field, not to the Change password one above it.
            assertEquals("That password is wrong", vm.state.value.fieldErrors["password"])
            assertNull(vm.state.value.fieldErrors["current_password"])
            assertTrue(g.tokenStore.stored != null, "a refused delete signs nobody out")

            g.server.fail(
                "DELETE",
                "/me",
                409,
                "last_owner",
                details = inventoryIdsDetails(home.id),
            )
            vm.deleteAccount()
            awaitState(vm.state) { it.error is TaldroError.LastOwner }
            assertContains(
                vm.state.value.errorMessage
                    .orEmpty(),
                "Home",
            )
            g.close()
        }
}

/** `Recorded.body` is the request JSON; this reads one string field out of it. */
private fun kotlinx.serialization.json.JsonElement.fieldText(name: String): String? =
    (this as? kotlinx.serialization.json.JsonObject)
        ?.get(name)
        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
        ?.content
