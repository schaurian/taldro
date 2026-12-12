package com.taldro.app.vm

import kotlin.test.assertIs
import kotlinx.coroutines.launch
import com.taldro.app.net.TaldroError
import com.taldro.app.fake.inventoryIdsDetails
import com.taldro.app.fake.summaries
import com.taldro.app.auth.Role
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.fake.inviteBody
import com.taldro.app.fake.memberBody
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MembersViewModelTest {
    private fun members(g: TestGraph) =
        MembersViewModel(
            session = g.session,
            inventories = g.graph.inventories,
            active = g.active,
            scope = g.scope,
        )

    /** As in `SettingsViewModelTest`: pump, name the state the answer lands in, then pump for what it queued. */
    private suspend fun <T> TestScope.awaitState(
        flow: StateFlow<T>,
        done: (T) -> Boolean,
    ) {
        advanceUntilIdle()
        flow.first { done(it) }
        advanceUntilIdle()
    }

    @Test
    fun an_owner_sees_the_member_list_and_the_invites() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val mate = g.server.addUser("mate@taldro.test")
            g.server.addMember(home.id, mate, "editor")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(
                    memberBody(owner.id, owner.email, "owner"),
                    memberBody(mate.id, mate.email, "editor"),
                ),
            )
            g.server.respond(
                "GET",
                "/inventories/${home.id}/invites",
                200,
                bodies(inviteBody("i-1", "ABCDEFGHJK", maxUses = 3, uses = 1)),
            )
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            assertTrue(vm.state.value.isOwner)
            assertEquals("Home", vm.state.value.inventoryName)
            assertEquals(
                listOf(owner.id, mate.id),
                vm.state.value.members
                    .map { it.userId },
            )
            assertEquals(
                listOf("ABCDEFGHJK"),
                vm.state.value.invites
                    .map { it.code },
            )
            assertEquals(owner.id, vm.state.value.meUserId)
            assertFalse(vm.state.value.loading)

            g.server.clearRequests()
            vm.cycleRole(owner.id)
            vm.remove(owner.id)
            advanceUntilIdle()
            assertTrue(
                g.server.requests.isEmpty(),
                "the caller's own row renders neither control; leaving is Settings' job, so 6.8 runs (4.8)",
            )
            g.close()
        }

    @Test
    fun a_role_change_sends_the_next_role_and_replaces_the_row() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val mate = g.server.addUser("mate@taldro.test")
            g.server.addMember(home.id, mate, "editor")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "editor")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            g.server.clearRequests()
            g.server.respond(
                "PATCH",
                "/inventories/${home.id}/members/${mate.id}",
                200,
                memberBody(mate.id, mate.email, "owner"),
            )
            vm.cycleRole(mate.id)
            awaitState(vm.state) { state -> state.members.any { it.userId == mate.id && it.role.value == "owner" } }

            assertEquals(listOf("/inventories/${home.id}/members/${mate.id}"), g.server.requests.map { it.path })
            assertEquals(listOf("PATCH"), g.server.requests.map { it.method })
            val sent =
                g.server.requests
                    .last()
                    .body as JsonObject
            assertEquals("owner", (sent["role"] as JsonPrimitive).content)
            assertEquals(
                "owner",
                vm.state.value.members
                    .first { it.userId == mate.id }
                    .role.value,
            )
            assertNull(vm.state.value.busyUserId)
            g.close()
        }

    @Test
    fun removing_a_member_drops_the_row() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val mate = g.server.addUser("mate@taldro.test")
            g.server.addMember(home.id, mate, "editor")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "editor")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            g.server.respond("DELETE", "/inventories/${home.id}/members/${mate.id}", 204, null)
            vm.remove(mate.id)
            awaitState(vm.state) { it.members.size == 1 }

            assertEquals(
                listOf(owner.id),
                vm.state.value.members
                    .map { it.userId },
            )
            assertNull(vm.state.value.error)
            g.close()
        }

    @Test
    fun creating_an_invite_sends_the_expiry_and_the_cap_and_shows_the_new_code() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            vm.toggleCompose()
            vm.setExpiryHours("24")
            vm.setMaxUses("3")
            vm.cycleInviteRole()
            assertEquals(Role.OWNER, vm.state.value.inviteRole, "editor is the default, one tap advances it")
            vm.cycleInviteRole()
            assertEquals(Role.VIEWER, vm.state.value.inviteRole)

            g.server.clearRequests()
            g.server.respond(
                "POST",
                "/inventories/${home.id}/invites",
                201,
                inviteBody("i-9", "MNPQRSTUVW", role = "viewer", maxUses = 3),
            )
            vm.createInvite()
            awaitState(vm.state) { it.newInvite != null }

            val body =
                g.server.requests
                    .last()
                    .body as JsonObject
            assertEquals("viewer", (body["role"] as JsonPrimitive).content)
            assertEquals("24", (body["expires_in_hours"] as JsonPrimitive).content)
            assertEquals("3", (body["max_uses"] as JsonPrimitive).content)
            assertEquals(
                "MNPQRSTUVW",
                vm.state.value.newInvite
                    ?.code,
            )
            assertEquals(
                listOf("MNPQRSTUVW"),
                vm.state.value.invites
                    .map { it.code },
            )
            assertFalse(vm.state.value.composing)
            assertEquals("168", vm.state.value.expiryHours, "back to the default, not to never")
            assertEquals("1", vm.state.value.maxUses)

            g.server.clearRequests()
            vm.toggleCompose()
            vm.setExpiryHours("soon")
            vm.createInvite()
            advanceUntilIdle()
            assertEquals("Hours must be a whole number", vm.state.value.errorMessage)
            assertTrue(g.server.requests.isEmpty(), "an unparsable expiry never reaches the API")
            g.close()
        }

    /**
     * Security audit M3: an untouched invite form makes the web's invite, a week and one use, not a
     * standing key that never expires and admits anybody any number of times.
     * Mutation: `DEFAULT_INVITE_EXPIRY_HOURS = ""` -> the body carries no `expires_in_hours`.
     */
    @Test
    fun an_untouched_invite_lasts_a_week_and_one_use() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }
            vm.toggleCompose()
            g.server.clearRequests()
            g.server.respond(
                "POST",
                "/inventories/${home.id}/invites",
                201,
                inviteBody("i-8", "ABCDEFGHJK", maxUses = 1),
            )
            vm.createInvite()
            awaitState(vm.state) { it.newInvite != null }
            val body =
                g.server.requests
                    .last()
                    .body as JsonObject
            assertEquals("168", (body["expires_in_hours"] as JsonPrimitive).content)
            assertEquals("1", (body["max_uses"] as JsonPrimitive).content)
            g.close()
        }

    @Test
    fun revoking_an_invite_drops_it() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner")),
            )
            g.server.respond(
                "GET",
                "/inventories/${home.id}/invites",
                200,
                bodies(inviteBody("i-1", "ABCDEFGHJK"), inviteBody("i-2", "KLMNPQRSTU")),
            )
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            g.server.clearRequests()
            g.server.respond("DELETE", "/inventories/${home.id}/invites/i-1", 204, null)
            vm.revokeInvite("i-1")
            awaitState(vm.state) { it.invites.size == 1 }

            assertEquals(listOf("/inventories/${home.id}/invites/i-1"), g.server.requests.map { it.path })
            assertEquals(
                listOf("i-2"),
                vm.state.value.invites
                    .map { it.id },
            )
            assertNull(vm.state.value.busyInviteId)
            g.close()
        }

    @Test
    fun an_editor_sees_the_member_list_only() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val editor = g.server.addUser("editor@taldro.test")
            g.server.addMember(home.id, editor, "editor")
            g.signedIn(editor, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(editor.id, editor.email, "editor")),
            )
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            assertFalse(vm.state.value.isOwner)
            assertEquals(2, vm.state.value.members.size)
            assertTrue(
                vm.state.value.invites
                    .isEmpty(),
            )
            assertTrue(
                g.server.requests.none { it.path.endsWith("/invites") },
                "an editor never asks for invites, so 403 forbidden is unreachable by design",
            )

            vm.cycleRole(owner.id)
            vm.remove(owner.id)
            advanceUntilIdle()
            assertTrue(
                g.server.requests.none { it.method == "PATCH" || it.method == "DELETE" },
                "the view model refuses admin actions it does not render",
            )
            g.close()
        }

    /**
     * A promotion past the plan's seats says how many are taken and what frees one: the owner reading it is the one
     * person who can act on it (web plan, decided question 5).
     * Mutation: drop the `PlanRefused` arm of `withError` -> the line reads the context-free `SEATS_REFUSED`.
     */
    @Test
    fun a_promotion_past_the_seats_says_how_many_are_taken() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val mate = g.server.addUser("mate@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.server.addMember(home.id, mate, "viewer")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "viewer")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }
            g.server.fail(
                "PATCH",
                "/inventories/${home.id}/members/${mate.id}",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 8L, "used" to 8L),
            )

            vm.cycleRole(mate.id)
            awaitState(vm.state) { it.busyUserId == null && it.error != null }

            assertEquals(PlanCopy.seatsPromoteRefused(8, 8), vm.state.value.errorMessage)
            assertEquals(
                "forbidden",
                vm.state.value.error
                    ?.code,
            )
            g.close()
        }

    /**
     * Leave moved here from Settings (design review r2): People is its one home on every platform, and this is the
     * path that runs the inventory-gone rule (6.8).
     *
     * MUTATION (must-run, data): drop `session.onInventoryGone(inventoryId)` from `leave` -> the active inventory
     * stays the one just left and the `garage` assertion fails.
     */
    @Test
    fun leaving_hands_the_inventory_to_the_gone_rule() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val garage = g.server.addInventory("Garage", owner)
            g.signedIn(owner, home.id)
            val vm = members(g)
            val events = mutableListOf<MembersEvent>()
            g.scope.launch { vm.events.collect { events += it } }
            awaitState(vm.state) { !it.loading }

            g.server.respond("DELETE", "/inventories/${home.id}/members/${owner.id}", 204, null)
            g.server.respond("GET", "/inventories", 200, summaries(garage))
            vm.leave()
            awaitState(g.active.current) { it?.id == garage.id }

            assertEquals(listOf<MembersEvent>(MembersEvent.Left), events.toList())
            assertEquals(garage.id, g.active.id, "one inventory left, so 6.8 phase three selects it")
            assertIs<com.taldro.app.auth.SessionNotice.AccessLost>(g.session.notice.value)
            assertNull(vm.state.value.error)
            g.close()
        }

    /** A refused leave (`last_owner`) says why and changes nothing. */
    @Test
    fun a_leave_refused_by_last_owner_keeps_the_inventory() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            val vm = members(g)
            awaitState(vm.state) { !it.loading }

            g.server.fail(
                "DELETE",
                "/inventories/${home.id}/members/${owner.id}",
                409,
                "last_owner",
                details = inventoryIdsDetails(home.id),
            )
            vm.leave()
            awaitState(vm.state) { it.error != null }

            assertIs<TaldroError.LastOwner>(vm.state.value.error)
            assertEquals(home.id, g.active.id, "a refused leave keeps the active inventory")
            assertFalse(vm.state.value.leaveBusy)
            g.close()
        }

    /**
     * The only owner is told before pressing, as on the web. MUTATION: make `soleOwner` always false -> the first
     * assertion fails.
     */
    @Test
    fun the_only_owner_is_a_sole_owner_and_two_owners_are_not() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            val mate = g.server.addUser("mate@taldro.test")
            g.server.addMember(home.id, mate, "editor")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "editor")),
            )
            val vm = members(g)
            awaitState(vm.state) { !it.loading }
            assertTrue(vm.state.value.soleOwner)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "owner")),
            )
            vm.refresh()
            awaitState(vm.state) { !it.loading }
            assertFalse(vm.state.value.soleOwner)
            g.close()
        }
}
