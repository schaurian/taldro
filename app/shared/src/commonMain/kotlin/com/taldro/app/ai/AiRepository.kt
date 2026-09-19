package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.DraftRequest
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The two AI operations, over the generated client.
 *
 * It caches nothing and invalidates nothing, and that is the whole shape of it: a draft is not a write. No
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

    /** `GET /me/ai`: the caller's own allowance, asked before a photograph is taken and again after each draft. */
    suspend fun allowance(): ApiResult<MyAi> = client.call { ai.myAi() }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
