package com.taldro.app.repo

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.inventory
import com.taldro.app.fake.inventoryJson
import com.taldro.app.fake.previewJson
import com.taldro.app.fake.resourceDetails
import com.taldro.app.fake.user
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class InventoryRepositoryTest {
    private val base = "https://staging.api.taldro.com"

    private fun inventories(vararg rows: Pair<String, String>) =
        JsonArray(rows.map { (id, name) -> inventoryJson(id, name) })

    private suspend fun TestGraph.signedIn(): TestGraph {
        session.signIn(base, "tal_new", user("u1", "a@example.com"))
        return this
    }

    private fun TestGraph.lastCall() = server.requests.last().let { "${it.method} ${it.path}" }

    private fun TestGraph.cachedIds() = lists.peek<List<InventorySummary>>(ListKeys.INVENTORIES)?.value?.map { it.id }

    @Test
    fun listStoresTheInventoriesEntry() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))

            val result = g.graph.inventories.list()
            advanceUntilIdle()

            assertIs<ApiResult.Ok<List<InventorySummary>>>(result)
            assertEquals(listOf("inv-a"), result.value.map { it.id })
            assertEquals(listOf("inv-a"), g.cachedIds(), "the entry is stored, not invalidated (6.3)")
            g.close()
        }

    @Test
    fun createSendsTheTrimmedNameAndInsertsTheSummaryIntoTheEntry() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.graph.inventories.list()
            advanceUntilIdle()
            g.server.respond("POST", "/inventories", 201, inventoryJson("inv-n", "New"))

            val created = g.graph.inventories.create("  New  ")
            advanceUntilIdle()

            assertIs<ApiResult.Ok<InventorySummary>>(created)
            assertEquals("inv-n", created.value.id)
            assertEquals(
                """{"name":"New"}""",
                g.server.requests
                    .last()
                    .body
                    .toString(),
            )
            assertEquals(listOf("inv-a", "inv-n"), g.cachedIds())
            g.close()
        }

    @Test
    fun createLeavesTheEntryAbsentWhenNothingHasListedYet() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn() // no GET /inventories, so no entry
            g.server.respond("POST", "/inventories", 201, inventoryJson("inv-n", "New"))

            val created = g.graph.inventories.create("New")
            advanceUntilIdle()

            assertIs<ApiResult.Ok<InventorySummary>>(created)
            assertNull(g.cachedIds(), "an entry holding only the created inventory would be a lie (6.6)")
        }

    @Test
    fun acceptInviteReplacesTheSummaryWithTheSameIdSoJoiningTwiceIsIdempotent() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.graph.inventories.list()
            advanceUntilIdle()
            g.server.respond("POST", "/invites/ABC123/accept", 200, inventoryJson("inv-a", "A", role = "editor"))

            val joined = g.graph.inventories.acceptInvite(" abc123 ")
            advanceUntilIdle()

            assertIs<ApiResult.Ok<InventorySummary>>(joined)
            assertEquals("inv-a", joined.value.id)
            assertEquals("POST /invites/ABC123/accept", g.lastCall(), "the code is trimmed and upper-cased")
            assertEquals(listOf("inv-a"), g.cachedIds(), "replaced by id, never appended twice")
            assertEquals(
                listOf("editor"),
                g.lists
                    .peek<List<InventorySummary>>(ListKeys.INVENTORIES)
                    ?.value
                    ?.map { it.role.value },
            )
            g.close()
        }

    @Test
    fun previewInviteSendsTheTokenOnlyWhenSignedInAndMapsAnExpiredCode() =
        runTest {
            val g = TestGraph(scheduler = testScheduler) // not signed in yet: the preview still works anonymously
            g.server.respond("GET", "/invites/ABC123", 200, previewJson("Home"))

            val ok = g.graph.inventories.previewInvite("abc123")

            assertIs<ApiResult.Ok<InvitePreview>>(ok)
            assertEquals("Home", ok.value.inventoryName)
            assertEquals(listOf(null), g.server.requests.map { it.bearer })

            // Signed in, the bearer goes along: the API refuses a removed member's preview (M3 follow-up).
            // Mutation: `previewInvite` back to `auth = false` -> the bearer is null.
            g.signedIn()
            assertIs<ApiResult.Ok<InvitePreview>>(g.graph.inventories.previewInvite("abc123"))
            assertEquals(
                "tal_new",
                g.server.requests
                    .last()
                    .bearer,
            )

            g.server.fail("GET", "/invites/GONE", 410, "invite_expired")
            val expired = g.graph.inventories.previewInvite("gone")

            assertIs<ApiResult.Err>(expired)
            assertIs<TaldroError.InviteExpired>(expired.error)
            assertEquals("invite_expired", expired.error.code)
            g.close()
        }

    @Test
    fun leaveSendsTheCallersOwnIdAndMapsLastOwner() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.session.selectInventory(inventory("inv-a", "A"))
            advanceUntilIdle()
            g.server.fail(
                method = "DELETE",
                pathPrefix = "/inventories/inv-a/members/u1",
                status = 409,
                code = "last_owner",
                details = buildJsonObject { put("inventory_ids", buildJsonArray { add("inv-a") }) },
            )

            val result = g.graph.inventories.leave("u1")

            assertIs<ApiResult.Err>(result)
            val error = assertIs<TaldroError.LastOwner>(result.error)
            assertEquals(listOf("inv-a"), error.inventoryIds)
            assertEquals("DELETE /inventories/inv-a/members/u1", g.lastCall())
            g.close()
        }

    @Test
    fun a404NamingTheInventoryIsReportedThroughActiveInventory() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            // Phase one of 6.8 refetches and still sees it, so the rule stops there and this test observes
            // only what the repository reported.
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.session.selectInventory(inventory("inv-a", "A"))
            advanceUntilIdle()
            val reported = mutableListOf<String>()
            g.scope.launch { g.active.gone.collect { reported += it } }
            advanceUntilIdle()
            g.server.fail(
                method = "DELETE",
                pathPrefix = "/inventories/inv-a/members/u1",
                status = 404,
                code = "not_found",
                details = resourceDetails("inventory"),
            )

            g.graph.inventories.leave("u1")
            advanceUntilIdle()

            assertEquals(listOf("inv-a"), reported)
            assertEquals(
                "inv-a",
                g.session.active.value
                    ?.id,
                "still listed, so 6.8 phase one stops",
            )
            g.close()
        }
}
