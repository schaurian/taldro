package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskRequest
import com.taldro.app.api.generated.models.ConfirmRequest
import com.taldro.app.api.generated.models.DraftRequest
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.api.generated.models.ThreadSummary
import com.taldro.app.api.generated.models.UndoResult
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.map
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import com.taldro.app.api.generated.models.Thread as WireThread

/**
 * The AI operations, over the generated client.
 *
 * It caches nothing: neither a draft nor a question is a write, and everything those return is a suggestion
 * the person has not accepted. The one exception is an Ask proposal's **Do it** and **Undo** (#460), which do
 * write items on the server; those two hand the ids they touched to [afterWrite].
 */
class AiRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
    /** Asked before a draft or a question is sent (App Store 5.1.2(i)); see [AiConsent]. */
    private val consent: AiConsent,
    /**
     * Run after a confirm or an undo has WRITTEN items (#460), with the ids the proposal names, so the item
     * caches, the listed levels and the tag index stop answering with what was there before. The graph wires
     * it; nothing else in this class writes.
     */
    private val afterWrite: suspend (Set<String>) -> Unit = {},
) {
    /**
     * `POST /inventories/{inv}/ai/draft`, carrying the SAME compressed JPEG `ItemRepository.setImage` sends --
     * one `ImageWrite`, one encoding, one compression path, so what the model reads is what gets stored.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun draft(
        jpeg: ByteArray,
        auto: Boolean = false,
    ): ApiResult<AiDraft> {
        val inv = active.id ?: return noInventory()
        // The permission first: on Not now the photograph goes nowhere. [auto] is the switch's own draft.
        if (!consent.ensure(AiConsentFor.DRAFT, auto)) return ApiResult.Err(AiConsent.declined)
        val body = DraftRequest(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = JPEG))
        return client.call { ai.draft(inv, body) }.also { if (it is ApiResult.Err) consent.observe(it.error) }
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
        if (!consent.ensure(AiConsentFor.ASK)) return ApiResult.Err(AiConsent.declined)
        return client
            .call { ai.ask(inv, AskRequest(threadId = threadId, question = question)) }
            .also { if (it is ApiResult.Err) consent.observe(it.error) }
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

    /** `GET …/ai/proposals/{id}`: a proposal read again, re-validated by the server (#460). */
    suspend fun proposal(id: String): ApiResult<ProposalView> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.getProposal(inv, id) }
    }

    /**
     * `POST …/ai/proposals/{id}/confirm`: the ONE write an AI proposal makes, and only from **Do it**. The body
     * carries which stored choice was picked and which ops are skipped -- never a value. Spends nothing.
     */
    suspend fun confirm(
        id: String,
        body: ConfirmRequest,
    ): ApiResult<ProposalView> {
        val inv = active.id ?: return noInventory()
        val result = client.call { ai.confirmProposal(inv, id, body) }
        if (result is ApiResult.Ok) afterWrite(idsOf(result.value))
        return result
    }

    /** `POST …/ai/proposals/{id}/cancel`. Spends nothing and writes nothing. */
    suspend fun cancel(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.cancelProposal(inv, id) }
    }

    /** `POST …/ai/changes/{change}/undo`: puts back what a confirm wrote, as far as it still can. */
    suspend fun undo(
        changeId: String,
        view: ProposalView,
    ): ApiResult<UndoResult> {
        val inv = active.id ?: return noInventory()
        val result = client.call { ai.undoChange(inv, changeId) }
        if (result is ApiResult.Ok) afterWrite(idsOf(view) + result.value.undone)
        return result
    }

    /** Every item a proposal names: what a confirm or an undo may have written. */
    private fun idsOf(view: ProposalView): Set<String> =
        view.ops
            .flatMap { op -> op.items + op.choices + op.contents + listOfNotNull(op.to) + op.toChoices }
            .map { it.id }
            .toSet()

    /** Whether this account has allowed AI (`GET /me/ai`'s `ai_consent_at`); null until something read it. */
    val consentGranted: kotlinx.coroutines.flow.StateFlow<Boolean?> get() = consent.granted

    /** Settings' **Allow AI features** switch: `PUT` or `DELETE /me/ai-consent`. */
    suspend fun setConsent(on: Boolean): ApiResult<Unit> = consent.set(on)

    /** `GET /me/ai`: the caller's own allowance, asked before a photograph is taken and again after each draft. */
    suspend fun allowance(): ApiResult<MyAi> =
        client.call { ai.myAi() }.also { if (it is ApiResult.Ok) consent.observe(it.value) }

    /**
     * `GET /me/ai?inventory=<active>`: what pays for AI in the inventory on screen (#186) -- an AI action is
     * charged to the plan covering the inventory it happens in, which may be somebody else's plan. The draft
     * form and the ask screen ask this; Settings asks [allowance], the account's strongest plan.
     */
    suspend fun allowanceHere(): ApiResult<MyAi> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.myAi(inventory = inv) }.also { if (it is ApiResult.Ok) consent.observe(it.value) }
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
