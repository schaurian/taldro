package com.taldro.app.repo

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InventoryWrite
import com.taldro.app.api.generated.models.InviteDto
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.InviteWrite
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.api.generated.models.RoleWrite
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.toWire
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

    /**
     * Public (API section 7): a code previews before any token exists. Signed in, the bearer goes along, so the API
     * can refuse a member an owner removed with the accept's own 410 instead of offering a join it then refuses.
     */
    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = client.hasToken()) { invites.previewInvite(normalise(code)) }

    suspend fun acceptInvite(code: String): ApiResult<InventorySummary> =
        client
            .call { invites.acceptInvite(normalise(code)) }
            .onOk { upsertCached(it) }

    /** The caller's own id: leaving is `DELETE …/members/{me}`. On Ok the caller runs `Session.onInventoryGone`. */
    suspend fun leave(userId: String): ApiResult<Unit> {
        val inventoryId = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.removeMember(inventoryId, userId) }.reportGone(inventoryId)
    }

    /** `GET /inventories/{inv}/members` — viewer and up (API section 7). */
    suspend fun members(): ApiResult<List<MemberDto>> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.listMembers(inv) }.reportGone(inv)
    }

    /** `PATCH /inventories/{inv}/members/{user}` — owner only; 409 `last_owner` on demoting the last owner. */
    suspend fun setRole(
        userId: String,
        role: Role,
    ): ApiResult<MemberDto> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.updateMember(inv, userId, RoleWrite(role = role.toWire())) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/members/{user}` — owner, or self (`leave`). */
    suspend fun remove(userId: String): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.removeMember(inv, userId) }.reportGone(inv)
    }

    /** `GET /inventories/{inv}/invites` — owner only; the screen asks only when the role is owner. */
    suspend fun invites(): ApiResult<List<InviteDto>> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { invites.listInvites(inv) }.reportGone(inv)
    }

    /** `POST /inventories/{inv}/invites`; `expires_in_hours` 1…8760 and `max_uses` 1…1000 when given. */
    suspend fun createInvite(
        role: Role,
        expiresInHours: Int?,
        maxUses: Int?,
    ): ApiResult<InviteDto> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        val body =
            InviteWrite(
                role = role.toWire(),
                expiresInHours = expiresInHours?.toLong(),
                maxUses = maxUses,
            )
        return client.call { invites.createInvite(inv, body) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}/invites/{id}`. */
    suspend fun revokeInvite(id: String): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { invites.revokeInvite(inv, id) }.reportGone(inv)
    }

    /** `PATCH /inventories/{inv}` (4.8) — owner only; the body is `{"name"}` and the answer the fresh summary. */
    suspend fun rename(name: String): ApiResult<InventorySummary> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client
            .call { inventories.updateInventory(inv, InventoryWrite(name = name.trim())) }
            .reportGone(inv)
    }

    /**
     * The three numbering settings (API section 9) — owner only, on the same `PATCH /inventories/{inv}`.
     *
     * [name] is REQUIRED on every PATCH, numbering-only ones included, so the caller passes the name the
     * inventory already has: an omitted one is a 400, and sending anything else would rename the inventory
     * from the numbering panel.
     *
     * Each of the three is sent only when the owner CHANGED it. Null here means "leave it alone", which is
     * what an ABSENT field means on this endpoint, and `explicitNulls = false` is what turns the one into the
     * other; a `null` that reached the wire would be a 422 naming the field, which is why none ever does.
     *
     * That is not tidiness. The block seeds from `ActiveInventory`, whose summary can be older than the
     * counter — every create moves `next_number` — so a save that always sent all three would REWIND the
     * counter to whatever the screen happened to be holding while the owner was only flipping a switch.
     */
    suspend fun setNumbering(
        name: String,
        numbering: Numbering? = null,
        nextNumber: Int? = null,
        reuseNumbers: Boolean? = null,
    ): ApiResult<InventorySummary> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        val body =
            InventoryWrite(
                name = name.trim(),
                numbering = numbering,
                nextNumber = nextNumber,
                reuseNumbers = reuseNumbers,
            )
        return client.call { inventories.updateInventory(inv, body) }.reportGone(inv)
    }

    /**
     * #377: the inventory's default warranty in months, 0 (none) to 120 -- owner only, on the same PATCH, with
     * the name it requires and nothing else.
     */
    suspend fun setDefaultWarranty(
        name: String,
        months: Int,
    ): ApiResult<InventorySummary> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        val body = InventoryWrite(name = name.trim(), defaultWarrantyMonths = months)
        return client.call { inventories.updateInventory(inv, body) }.reportGone(inv)
    }

    /** `DELETE /inventories/{inv}` (4.8) — owner only; 204, and everything in it goes with it. */
    suspend fun delete(): ApiResult<Unit> {
        val inv = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { inventories.deleteInventory(inv) }.reportGone(inv)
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
