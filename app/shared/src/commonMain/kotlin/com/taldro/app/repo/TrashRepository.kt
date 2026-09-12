package com.taldro.app.repo

import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError

/**
 * The trash tab of 4.7. The listing is live-only in the caches' sense: trashed items are never put
 * into [ItemCache] or [TagIndex], which hold what a rebuild would hold.
 */
class TrashRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {
    /** The API caps this listing at 1000 entries; the screen renders a footer when it receives that many. */
    suspend fun list(): ApiResult<List<TrashEntry>> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.listTrash(inv) }
        return finish(result, inv) { lists.put(ListKeys.TRASH, it) }
    }

    suspend fun purge(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.purgeItem(inv, id) }
        return finish(result, inv) {
            // A purge takes the subtree with it, exactly as a trash does. Entries for the descendants
            // survive to this point only when the trash that created them happened on another device,
            // which is why this is the second place the subtree rule applies.
            index.removeSubtree(id).forEach { cache.invalidate(it) }
            lists.invalidate(ListKeys.TRASH)
            lists.invalidate(ListKeys.CHILDREN)
        }
    }

    suspend fun purgeAll(): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val result = client.call { trash.purgeAll(inv) }
        return finish(result, inv) {
            lists.invalidate(ListKeys.TRASH)
            lists.invalidate(ListKeys.CHILDREN)
        }
    }

    private suspend fun <T> finish(
        result: ApiResult<T>,
        inv: String,
        onOk: suspend (T) -> Unit,
    ): ApiResult<T> {
        when (result) {
            is ApiResult.Ok -> onOk(result.value)
            is ApiResult.Err -> {
                val error = result.error
                if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                    active.reportGone(inv)
                }
            }
        }
        return result
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
}
