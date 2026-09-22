package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskRequest
import com.taldro.app.api.generated.models.DraftRequest
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.ThreadSummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.map
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import com.taldro.app.api.generated.models.Thread as WireThread

/**
 * The two AI operations, over the generated client.
 *
 * It caches nothing and invalidates nothing, and that is the whole shape of it: neither a draft nor a
 * question is a write. No
 * item exists yet, no list is stale, no cache entry is wrong. Everything this returns is a suggestion the
 * person has not accepted, and the only thing that ever reaches the server afterwards is the `POST …/items`
 * the Add button makes.
 */
class AiRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    /**
     * `POST /inventories/{inv}/ai/draft`, carrying the SAME compressed JPEG `ItemRepository.setImage` sends --
     * one `ImageWrite`, one encoding, one compression path, so what the model reads is what gets stored.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun draft(jpeg: ByteArray): ApiResult<AiDraft> {
        val inv = active.id ?: return noInventory()
        val body = DraftRequest(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = JPEG))
        return client.call { ai.draft(inv, body) }
    }

    /**
     * `POST /inventories/{inv}/ai/ask`. One question is ONE AI action, against the same ledger and the same
     * counter a draft spends. The body carries exactly the question and, for a follow-up, the thread it
     * continues -- nothing about how the question was typed or spoken, because the API has no field for it
     * and audio never leaves this device.
     */
    suspend fun ask(
        threadId: String?,
        question: String,
    ): ApiResult<AskAnswer> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.ask(inv, AskRequest(threadId = threadId, question = question)) }
    }

    suspend fun threads(): ApiResult<List<ThreadSummary>> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.listThreads(inv) }.map { it.threads }
    }

    suspend fun thread(id: String): ApiResult<WireThread> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.getThread(inv, id) }
    }

    suspend fun deleteThread(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.deleteThread(inv, id) }
    }

    suspend fun deleteThreads(): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.deleteThreads(inv) }
    }

    /** `GET /me/ai`: the caller's own allowance, asked before a photograph is taken and again after each draft. */
    suspend fun allowance(): ApiResult<MyAi> = client.call { ai.myAi() }

    /**
     * `GET /me/ai?inventory=<active>`: what pays for AI in the inventory on screen (#186) -- an AI action is
     * charged to the plan covering the inventory it happens in, which may be somebody else's plan. The draft
     * form and the ask screen ask this; Settings asks [allowance], the account's strongest plan.
     */
    suspend fun allowanceHere(): ApiResult<MyAi> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.myAi(inventory = inv) }
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
