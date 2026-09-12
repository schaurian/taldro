package com.taldro.app.repo

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupResponse
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import io.ktor.client.request.get
import io.ktor.http.encodeURLPathPart

/**
 * The two lookup endpoints (API 7). No screen calls them: `ScanResolver` is the only caller (5.1). Both go through
 * `raw {}` with the tag percent-encoded as one path segment, never through the generated `LookupApi`: a QR payload
 * carries `/`, `?` or `#`, which the generated operation splits into the wrong route (task 2 deprecates
 * `GeneratedApis.lookup` for exactly this, and `TaldroClientTest` pins it).
 */
class LookupRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val active: ActiveInventory,
) {
    /** `GET /inventories/{inv}/lookup/{tag}` — trashed items included, which makes 5.4's case two possible. */
    suspend fun inInventory(tag: String): ApiResult<ItemDto> {
        val inv = active.id ?: return ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
        val path = "inventories/$inv/lookup/${tag.encodeURLPathPart()}"
        val result = client.raw({ get(path) }, ItemDto.serializer())
        when (result) {
            is ApiResult.Ok -> {
                cache.apply(result.value)
                index.apply(result.value)
            }

            is ApiResult.Err -> {
                val error = result.error
                if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                    active.reportGone(inv)
                }
            }
        }
        return result
    }

    /** `GET /lookup/{tag}` — every inventory the caller is a member of; an empty match list is a 200. */
    suspend fun everywhere(tag: String): ApiResult<LookupResponse> {
        val result = client.raw({ get("lookup/${tag.encodeURLPathPart()}") }, LookupResponse.serializer())
        if (result is ApiResult.Ok) {
            val activeId = active.id
            result.value.matches.forEach { match ->
                cache.apply(match.item)
                if (match.inventory.id == activeId) index.apply(match.item)
            }
        }
        return result
    }
}
