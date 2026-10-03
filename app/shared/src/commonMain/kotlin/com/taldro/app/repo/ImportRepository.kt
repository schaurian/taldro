package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptCreate
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.map
import com.taldro.app.net.patchBody
import com.taldro.app.platform.ZIP_MIME
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The import's three requests, against an inventory named explicitly -- never the active one, which the
 * person may switch while photographs are still going up.
 *
 * `POST /inventories/import` takes the manifest-only zip `ExportArchives.manifestOnly` wrote, never the file
 * the person chose (issue #281). Nothing is cached and the import is never retried: it spends a one-minute
 * per-user cooldown and a second attempt is the person's to make. The photographs are [PhotoLoop]'s.
 */
class ImportRepository(
    private val client: TaldroClient,
    private val page: Long = PAGE,
) : PhotoIo {
    suspend fun import(archive: ByteArray): ApiResult<ImportSummary> {
        var offset = 0
        return client.upload(
            path = "inventories/import",
            mediaType = ZIP_MIME,
            size = archive.size.toLong(),
            read = { into ->
                if (offset >= archive.size) {
                    -1
                } else {
                    val n = minOf(into.size, archive.size - offset)
                    archive.copyInto(into, 0, offset, offset + n)
                    offset += n
                    n
                }
            },
            decode = ImportSummary.serializer(),
        )
    }

    override suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>> {
        val state = mutableMapOf<String, Boolean>()
        var cursor: String? = null
        while (true) {
            val listed =
                client.call { items.listItems(inventoryId, parent = null, q = null, limit = page, cursor = cursor) }
            val found =
                when (listed) {
                    is ApiResult.Ok -> listed.value
                    is ApiResult.Err -> return listed
                }
            found.items.forEach { state[it.id] = it.image != null }
            cursor = found.nextCursor ?: return ApiResult.Ok(state, null)
        }
    }

    /**
     * `image` and nothing else, through `patchBody` + `raw` exactly as `ItemRepository.send` does (decided
     * question 10): the generated `updateItem` would encode every other field as `null`, and a `null`
     * `parent_id` moves the item to the root.
     */
    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun upload(
        inventoryId: String,
        itemId: String,
        bytes: ByteArray,
        mime: String,
    ): ApiResult<Unit> {
        val payload =
            patchBody(
                client.json,
                UpdateItem(image = ImageWrite(base64 = Base64.Default.encode(bytes), mime = mime)),
                emptySet(),
            )
        return client
            .raw(
                {
                    patch("inventories/$inventoryId/items/$itemId") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                },
                ItemDto.serializer(),
            ).map { }
    }

    override suspend fun wait(millis: Long) = delay(millis)

    override suspend fun storeReceipt(
        inventoryId: String,
        source: ReceiptSource,
    ): ApiResult<String> =
        client.call { receipts.createReceipt(inventoryId, ReceiptCreate(source = source)) }.map { it.id }

    /** The whole purchase through the generated PATCH: an object replaces it, which is the point here. */
    override suspend fun attachReceipt(
        inventoryId: String,
        itemId: String,
        purchase: PurchaseWrite,
    ): ApiResult<Unit> {
        val payload = patchBody(client.json, UpdateItem(purchase = purchase), emptySet())
        return client
            .raw(
                {
                    patch("inventories/$inventoryId/items/$itemId") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                },
                ItemDto.serializer(),
            ).map { }
    }

    private companion object {
        const val PAGE = 1_000L
    }
}
