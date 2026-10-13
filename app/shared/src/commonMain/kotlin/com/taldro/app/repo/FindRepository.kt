package com.taldro.app.repo

import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiConsentFor
import com.taldro.app.api.generated.models.FindAnswer
import com.taldro.app.api.generated.models.FindRequest
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * `POST /inventories/{inv}/ai/find` (#342), and nothing else.
 *
 * ONE call, no retry and no cache, and each of the three is a rule rather than an omission. A find spends an
 * AI action, so a retry this class made by itself would spend somebody's money without anybody pressing
 * anything; and a cache would hand the same answer back for a second photograph of the same thing, which is
 * the one case where the answer is meant to be different.
 *
 * Its own repository rather than a method on `AiRepository`: that class is the draft and the chat, whose
 * results are suggestions about an item that does not exist yet. This one is a search over items that do, and
 * `FindViewModel` is the only thing that calls it.
 */
class FindRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
    /** Asked before the photograph is sent (App Store 5.1.2(i)). */
    private val consent: AiConsent,
) {
    /**
     * [jpeg] is the compressed photograph, the SAME bytes `ItemRepository.setImage` and `AiRepository.draft`
     * send -- one compression path, so what the model reads is what would get stored.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun find(jpeg: ByteArray): ApiResult<FindAnswer> {
        val inv = active.id ?: return ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
        if (!consent.ensure(AiConsentFor.FIND)) return ApiResult.Err(AiConsent.declined)
        val body = FindRequest(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = JPEG))
        return client.call { ai.find(inv, body) }.also { if (it is ApiResult.Err) consent.observe(it.error) }
    }

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
