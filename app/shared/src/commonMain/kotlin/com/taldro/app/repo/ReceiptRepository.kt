package com.taldro.app.repo

import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiConsentFor
import com.taldro.app.api.generated.models.Receipt
import com.taldro.app.api.generated.models.ReceiptAnswer
import com.taldro.app.api.generated.models.ReceiptCreate
import com.taldro.app.api.generated.models.ReceiptRequest
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient

/**
 * Receipt intake's five routes (#377), over the generated client. Every call names its inventory: the share
 * target picks one that need not be the active one, and a receipt belongs to exactly one inventory.
 *
 * Nothing is cached. [read] is an AI action -- the only one here -- and writes nothing; [store] keeps a document
 * free of any AI call (**Attach receipt**, and Keep on a review), so the two are separate on purpose: a test that
 * counts `ai/` requests can tell them apart.
 */
class ReceiptRepository(
    private val client: TaldroClient,
    /** Asked before the document is sent (App Store 5.1.2(i)). */
    private val consent: AiConsent,
) {
    /** `POST …/ai/receipt`: one action, whatever the document's length. The client's AI deadline applies. */
    suspend fun read(
        inv: String,
        source: ReceiptSource,
        itemId: String? = null,
        parentId: String? = null,
    ): ApiResult<ReceiptAnswer> {
        if (!consent.ensure(AiConsentFor.RECEIPT)) return ApiResult.Err(AiConsent.declined)
        return client
            .call { ai.readReceipt(inv, ReceiptRequest(source = source, itemId = itemId, parentId = parentId)) }
            .also { if (it is ApiResult.Err) consent.observe(it.error) }
    }

    /** `POST …/receipts`: the document kept, with the header the review settled on. No AI. */
    suspend fun store(
        inv: String,
        body: ReceiptCreate,
    ): ApiResult<Receipt> = client.call { receipts.createReceipt(inv, body) }

    suspend fun delete(
        inv: String,
        id: String,
    ): ApiResult<Unit> = client.call { receipts.deleteReceipt(inv, id) }

    /** `GET …/receipts/{id}/document`: the bytes, for the viewer. Editors and owners only, by the API. */
    suspend fun document(
        inv: String,
        id: String,
    ): ApiResult<ByteArray> {
        val chunks = mutableListOf<ByteArray>()
        val result = client.download("inventories/$inv/receipts/$id/document") { chunk, n -> chunks += chunk.copyOf(n) }
        return when (result) {
            is ApiResult.Err -> result
            is ApiResult.Ok -> {
                val out = ByteArray(chunks.sumOf { it.size })
                var at = 0
                for (c in chunks) {
                    c.copyInto(out, at)
                    at += c.size
                }
                ApiResult.Ok(out, result.requestId)
            }
        }
    }
}
