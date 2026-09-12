package com.taldro.app.repo

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InventoryWrite
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.onErr
import com.taldro.app.net.onOk

/**
 * Inventories, invites and leaving (spec 6.6, 4.2). `list` stores the `inventories` entry; `create` and
 * `acceptInvite` insert into it or replace their id there rather than invalidating it (4.2), and only when the
 * entry exists — a cache holding one inventory because it was written by a create would be a lie. Every
 * `/inventories/{inv}/…` call maps a 404 whose `details.resource` names the inventory to
 * `ActiveInventory.reportGone`, which is where 6.8 starts.
 *
 * `Session.refreshInventories` issues the same `GET /inventories` for its own list and writes the same key;
 * `list()` is the repository read the other screens use (Settings, task 13).
 */
class InventoryRepository(
    private val client: TaldroClient,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {
    suspend fun list(): ApiResult<List<InventorySummary>> =
        client
            .call { inventories.listInventories() }
            .onOk { lists.put(ListKeys.INVENTORIES, it) }

    suspend fun create(name: String): ApiResult<InventorySummary> =
        client
            .call { inventories.createInventory(InventoryWrite(name = name.trim())) }
            .onOk { upsertCached(it) }

    /** Unauthenticated (API section 7): SignIn previews a code before any token exists. */
    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = false) { invites.previewInvite(normalise(code)) }

    suspend fun acceptInvite(code: String): ApiResult<InventorySummary> =
        client
            .call { invites.acceptInvite(normalise(code)) }
            .onOk { upsertCached(it) }

    /** The caller's own id: leaving is `DELETE …/members/{me}`. On Ok the caller runs `Session.onInventoryGone`. */
    suspend fun leave(userId: String): ApiResult<Unit> {
        val inventoryId = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.removeMember(inventoryId, userId) }.reportGone(inventoryId)
    }

    /** The server trims and upper-cases the code (API section 7); sending it normalised keeps the paths stable. */
    private fun normalise(code: String) = code.trim().uppercase()

    /**
     * On the cache's own writer, not `peek` then `put`: a refresh whose `put` is still queued would otherwise be
     * read as absent here and then overwrite the entry without the inventory the user just created (6.3). A null
     * answer keeps the "only when the entry exists" rule.
     */
    private fun upsertCached(summary: InventorySummary) =
        lists.update<List<InventorySummary>>(ListKeys.INVENTORIES) { cached -> cached?.upsert(summary) }

    private fun <T> ApiResult<T>.reportGone(inventoryId: String): ApiResult<T> =
        onErr { error ->
            if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                active.reportGone(inventoryId)
            }
        }

    private fun noActiveInventory() =
        TaldroError.NotFound(
            resource = ErrorParser.RESOURCE_INVENTORY,
            status = null,
            message = "No inventory is active",
            requestId = null,
        )
}

/** Replace the summary with the same id, or append it. Used by the repository and by `Session` (6.2). */
internal fun List<InventorySummary>.upsert(summary: InventorySummary): List<InventorySummary> =
    if (any { it.id == summary.id }) map { if (it.id == summary.id) summary else it } else this + summary
