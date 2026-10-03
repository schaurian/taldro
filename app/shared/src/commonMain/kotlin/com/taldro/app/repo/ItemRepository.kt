package com.taldro.app.repo

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.DuplicateAnswer
import com.taldro.app.api.generated.models.DuplicateProbe
import com.taldro.app.api.generated.models.DuplicateRequest
import com.taldro.app.api.generated.models.GeneratedTag
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.ItemDetail
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.PlacementAnswer
import com.taldro.app.api.generated.models.PlacementRequest
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.SearchResults
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.NullableField
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.patchBody
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Every item read and write (spec 6.6). Returned items are applied write-through to [ItemCache] and
 * [TagIndex]; a write invalidates the `children:` keys it touched; a 404 or 409 on a write runs 6.4;
 * a 404 whose `details.resource` names the inventory goes to [ActiveInventory.reportGone] (6.8).
 * The repository never holds or calls `Session`.
 */
class ItemRepository(
    private val client: TaldroClient,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {
    suspend fun get(id: String): ApiResult<ItemDetail> {
        val inv = active.id ?: return noInventory()
        return finish(client.call { items.getItem(inv, id) }, inv) { applyItem(it.toItem()) }
    }

    /**
     * One page of a level. The first page — [cursor] null — is stored under `children:<parentId ?: "root">` for
     * Browse and Item (6.3); a later page is answered and never stored, or it would replace the level's first
     * page and the next warm start would open the level in its middle. The answer's `nextCursor` is the next
     * call's [cursor]; null means the level is exhausted.
     */
    suspend fun children(
        parentId: String?,
        limit: Int = CHILDREN_LIMIT,
        cursor: String? = null,
    ): ApiResult<ItemsPage> =
        listing(parent = parentId ?: ROOT, q = null, limit = limit, cursor = cursor) { page ->
            if (cursor == null) lists.put(ListKeys.children(parentId), page)
        }

    /**
     * One page of EVERY live item in the inventory: `parent` OMITTED, which the OpenAPI document describes as
     * "omitted for every live item" and which [TagIndex] has always paged to build itself. It is Home's default
     * scope (redesign 5) and the one listing the app never showed a user. Never stored: the flat listing is not
     * a level, so it has no `children:` key, and caching it under one would shadow the top level's page.
     */
    suspend fun everything(
        limit: Int = CHILDREN_LIMIT,
        cursor: String? = null,
    ): ApiResult<ItemsPage> = listing(parent = null, q = null, limit = limit, cursor = cursor)

    /** One page of `q` over the whole inventory; [cursor] pages on exactly as [children] does. Never stored. */
    suspend fun search(
        q: String,
        limit: Int = SEARCH_LIMIT,
        cursor: String? = null,
    ): ApiResult<ItemsPage> = listing(parent = null, q = q, limit = limit, cursor = cursor)

    /**
     * `GET …/search`: the word match AND, on a server that computes embeddings, the matches by meaning under
     * it. NOT an AI route -- no provider is dialled, nothing leaves the server and nobody is billed -- which is
     * why it lives here beside [search] and not on `AiRepository`. It takes no `parent` and no cursor: it is a
     * ranked top-N over the whole inventory, which is why only Home draws its results.
     */
    suspend fun searchByMeaning(
        q: String,
        limit: Long = MEANING_LIMIT,
    ): ApiResult<SearchResults> {
        val inv = active.id ?: return noInventory()
        return client.call { items.search(inv, q, limit) }
    }

    /**
     * `POST …/placement` (#374): where a new item with these words most likely belongs. NOT an AI route --
     * no provider, nothing billed -- which is why it lives here beside [searchByMeaning]. Never cached: the
     * answer is about words nobody has saved.
     */
    suspend fun suggestPlacement(body: PlacementRequest): ApiResult<PlacementAnswer> {
        val inv = active.id ?: return noInventory()
        return client.call { items.suggestPlacement(inv, body) }
    }

    /** #378: is any of these already here? Asking writes nothing; never stored. */
    suspend fun findDuplicates(probes: List<DuplicateProbe>): ApiResult<DuplicateAnswer> {
        val inv = active.id ?: return noInventory()
        return client.call { items.findDuplicates(inv, DuplicateRequest(probes = probes)) }
    }

    /**
     * One page of `q` inside one level: `parent` AND `q` in the same request, which the server has always
     * accepted (its two predicates compose) and no caller sent together before. [parentId] null is the top
     * level, spelled `root` on the wire as [children] spells it; "everywhere" is [search]. Never stored.
     */
    suspend fun searchIn(
        parentId: String?,
        q: String,
        limit: Int = SEARCH_LIMIT,
        cursor: String? = null,
    ): ApiResult<ItemsPage> = listing(parent = parentId ?: ROOT, q = q, limit = limit, cursor = cursor)

    /** The one `GET …/items` call: every page it answers is applied write-through to the index. */
    private suspend fun listing(
        parent: String?,
        q: String?,
        limit: Int,
        cursor: String?,
        store: suspend (ItemsPage) -> Unit = {},
    ): ApiResult<ItemsPage> {
        val inv = active.id ?: return noInventory()
        val result =
            client.call { items.listItems(inv, parent = parent, q = q, limit = limit.toLong(), cursor = cursor) }
        return finish(result, inv) { page ->
            page.items.forEach { index.apply(it) }
            store(page)
        }
    }

    suspend fun create(body: CreateItem): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val result = client.call { items.createItem(inv, body) }
        return finish(
            result = result,
            inv = inv,
            onOk = { item ->
                applyItem(item)
                lists.invalidate(ListKeys.children(item.parentId))
            },
            onErr = { invalidateOnWriteFailure(it, null) },
        )
    }

    /** Partial update. Rejects `tags` and `properties`: those go through the read-modify-write pairs (5.8). */
    suspend fun patch(
        id: String,
        body: UpdateItem,
        nulls: Set<NullableField> = emptySet(),
    ): ApiResult<ItemDto> {
        require(body.tags == null && body.properties == null) {
            "patch() cannot send tags or properties; use addTag/removeTag/setProperty/removeProperty (spec 5.8)"
        }
        return send(id, body, nulls)
    }

    suspend fun move(
        id: String,
        parentId: String?,
    ): ApiResult<ItemDto> {
        val previous = cache.get(id)?.parentId ?: index.byId(id)?.parentId
        val nulls = if (parentId == null) setOf(NullableField.PARENT_ID) else emptySet()
        val result = patch(id, UpdateItem(parentId = parentId), nulls)
        if (result is ApiResult.Ok) {
            lists.invalidate(ListKeys.children(previous))
            lists.invalidate(ListKeys.children(result.value.parentId))
        }
        return result
    }

    /**
     * The item's number (API section 9). A value replaces it; [number] null REMOVES it, and that null has to
     * travel as [NullableField.NUMBER]: the client's `Json` has `explicitNulls = false`, so
     * `UpdateItem(number = null)` encodes to `{}` — "leave it alone" — and a clear would be a silent no-op.
     * The same tri-state `parent_id` and `image` already take.
     */
    suspend fun setNumber(
        id: String,
        number: String?,
    ): ApiResult<ItemDto> =
        if (number == null) {
            patch(id, UpdateItem(), nulls = setOf(NullableField.NUMBER))
        } else {
            patch(id, UpdateItem(number = number))
        }

    suspend fun setQuantity(
        id: String,
        quantity: Int,
    ): ApiResult<ItemDto> = patch(id, UpdateItem(quantity = quantity.coerceIn(0, MAX_QUANTITY)))

    /**
     * #378: **Add n to it** and its **Undo**. A RELATIVE change, applied by the server as `quantity + delta` in
     * one statement, so two people adding at once both count -- never a quantity read here and written back.
     */
    suspend fun addToQuantity(
        id: String,
        delta: Int,
    ): ApiResult<ItemDto> = patch(id, UpdateItem(quantityDelta = delta))

    suspend fun addTag(
        id: String,
        tag: String,
    ): ApiResult<ItemDto> = readModifyWrite(id) { fresh -> UpdateItem(tags = (fresh.tags + tag).distinct()) }

    /**
     * Mints (or re-reads) this item's printable `tt-…` tag (`POST …/tags/generate`). Idempotent server-side,
     * so a second call for the same item answers the same tag — which is why nothing here is cached: the
     * authority is the endpoint, not a local guess. The item itself gains a tag, so its cached copy is stale
     * afterwards; the label sheet re-reads what it needs and nothing else on screen shows the tag list.
     */
    suspend fun generateTag(id: String): ApiResult<GeneratedTag> {
        val inv = active.id ?: return noInventory()
        return finish(client.call { items.generateTag(inv, id) }, inv) { cache.invalidate(id) }
    }

    suspend fun removeTag(
        id: String,
        tag: String,
    ): ApiResult<ItemDto> = readModifyWrite(id) { fresh -> UpdateItem(tags = fresh.tags.filterNot { it == tag }) }

    suspend fun setProperty(
        id: String,
        key: String,
        value: String,
    ): ApiResult<ItemDto> = setProperties(id) { it + (key to value) }

    suspend fun removeProperty(
        id: String,
        key: String,
    ): ApiResult<ItemDto> = setProperties(id) { it - key }

    suspend fun setProperties(
        id: String,
        mutate: (Map<String, String>) -> Map<String, String>,
    ): ApiResult<ItemDto> = readModifyWrite(id) { fresh -> UpdateItem(properties = mutate(fresh.properties)) }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun setImage(
        id: String,
        jpeg: ByteArray,
    ): ApiResult<ItemDto> =
        patch(id, UpdateItem(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = "image/jpeg")))

    /**
     * #377: the item's purchase, replaced WHOLE (never merged, Decided question 9). [purchase] null deletes it,
     * and that null has to travel as [NullableField.PURCHASE] for the reason [setNumber] gives.
     */
    suspend fun setPurchase(
        id: String,
        purchase: PurchaseWrite?,
    ): ApiResult<ItemDto> =
        if (purchase == null) {
            patch(id, UpdateItem(), nulls = setOf(NullableField.PURCHASE))
        } else {
            patch(id, UpdateItem(purchase = purchase))
        }

    suspend fun removeImage(id: String): ApiResult<ItemDto> =
        patch(id, UpdateItem(), nulls = setOf(NullableField.IMAGE))

    suspend fun trash(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        val previous = cache.get(id)?.parentId ?: index.byId(id)?.parentId
        val result = client.call { items.deleteItem(inv, id) }
        return finish(
            result = result,
            inv = inv,
            onOk = {
                // One DELETE trashes the whole subtree (API 9) and answers 204, so the local index is the
                // only thing that knows the descendants: drop them here, or their tags keep resolving to
                // items the server has already trashed.
                index.removeSubtree(id).forEach { cache.invalidate(it) }
                lists.invalidate(ListKeys.children(previous))
                lists.invalidate(ListKeys.TRASH)
            },
            onErr = { invalidateOnWriteFailure(it, id) },
        )
    }

    suspend fun restore(id: String): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val result = client.call { items.restoreItem(inv, id) }
        return finish(
            result = result,
            inv = inv,
            onOk = { item ->
                // The mirror image of `trash`, and it cannot be closed locally: the server restores every
                // row of the deletion while the body carries the root alone, so restored descendants stay
                // out of the index until the next rebuild and 5.4's miss path answers for them meanwhile.
                applyItem(item)
                lists.invalidate(ListKeys.children(item.parentId))
                lists.invalidate(ListKeys.TRASH)
            },
            onErr = { invalidateOnWriteFailure(it, id) },
        )
    }

    /** The rule of 5.8: `GET` immediately before the `PATCH`, body computed from what came back. */
    private suspend fun readModifyWrite(
        id: String,
        body: (ItemDto) -> UpdateItem,
    ): ApiResult<ItemDto> =
        when (val fresh = get(id)) {
            is ApiResult.Err -> fresh
            is ApiResult.Ok -> send(id, body(fresh.value.toItem()), emptySet())
        }

    /** The one place a `PATCH` body is sent: the `JsonObject` of [patchBody] through `raw {}` (6.1). */
    private suspend fun send(
        id: String,
        body: UpdateItem,
        nulls: Set<NullableField>,
    ): ApiResult<ItemDto> {
        val inv = active.id ?: return noInventory()
        val payload = patchBody(client.json, body, nulls)
        val result =
            client.raw(
                {
                    patch("inventories/$inv/items/$id") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                },
                ItemDto.serializer(),
            )
        return finish(result, inv, onOk = { applyItem(it) }, onErr = { invalidateOnWriteFailure(it, id) })
    }

    private suspend fun applyItem(item: ItemDto) {
        cache.apply(item)
        if (item.inventoryId == active.id) index.apply(item)
    }

    private suspend fun <T> finish(
        result: ApiResult<T>,
        inv: String,
        onErr: suspend (TaldroError) -> Unit = {},
        onOk: suspend (T) -> Unit,
    ): ApiResult<T> {
        when (result) {
            is ApiResult.Ok -> onOk(result.value)
            is ApiResult.Err -> if (!reportGoneIfInventory(result.error, inv)) onErr(result.error)
        }
        return result
    }

    /** 6.8: a 404 naming the inventory is never an item error and never refreshes anything. */
    private fun reportGoneIfInventory(
        error: TaldroError,
        inv: String,
    ): Boolean {
        val gone = error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY
        if (gone) active.reportGone(inv)
        return gone
    }

    /** 6.4: any 404 or 409 on a write. */
    private suspend fun invalidateOnWriteFailure(
        error: TaldroError,
        itemId: String?,
    ) {
        val stale =
            when (error) {
                is TaldroError.TagTaken -> error.itemId
                // Both number conflicts are 409s on a write, so 6.4 applies to them exactly as it does to the
                // other four: the local index decided nothing, but it has just been contradicted about which
                // strings this inventory holds, and a stale entry is what sends the next scan the wrong way.
                is TaldroError.NotFound, is TaldroError.Cycle, is TaldroError.NotTrashed,
                is TaldroError.NumberRetired, is TaldroError.NumbersExhausted,
                -> itemId
                else -> return
            }
        if (stale != null) cache.invalidate(stale)
        lists.invalidate(ListKeys.CHILDREN)
        index.refresh()
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    companion object {
        const val CHILDREN_LIMIT = 1_000
        const val SEARCH_LIMIT = 50
        const val MEANING_LIMIT = 20L
        const val MAX_QUANTITY = 1_000_000
        const val ROOT = "root"
    }
}

/**
 * `GET …/items/{id}` answers `ItemDetail`: `ItemDto`'s fourteen fields, flattened into an independent class, plus
 * `path`. A field-by-field copy keeps the cache and the index storing plain `ItemDto`s and needs no `Json`, so any
 * caller can use it; read `path` off the `ItemDetail` before converting. A required field the generator adds to
 * `ItemDto` stops this compiling, which is the signal wanted.
 */
fun ItemDetail.toItem(): ItemDto =
    ItemDto(
        childCount = childCount,
        createdAt = createdAt,
        description = description,
        id = id,
        inventoryId = inventoryId,
        name = name,
        properties = properties,
        quantity = quantity,
        tags = tags,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        image = image,
        number = number,
        parentId = parentId,
        purchase = purchase,
    )
