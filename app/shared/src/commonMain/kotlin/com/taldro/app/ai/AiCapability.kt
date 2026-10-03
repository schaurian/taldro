package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiInfo
import com.taldro.app.api.generated.models.ReceiptInputs

/**
 * What `GET /api/v1/server` says this server's AI can do, as the app uses it. All four, now that slice 2
 * reads `ask` and `smart_search` as well: each is a separate fact and each hides a separate surface. `ask`
 * false means no control on Home, no destination content and no request to the ask route; `smart_search` false
 * means no "by meaning" heading, no mark and no `GET …/search`. They move independently -- `smart_search`
 * needs no provider and turns true with the embeddings configuration alone.
 *
 * [NONE] is what the app holds before it has asked and after an ask that failed. A server that cannot be
 * reached is indistinguishable from one with no provider, and both mean the same thing on screen: nothing.
 */
data class AiCapability(
    val drafts: Boolean,
    val ask: Boolean,
    val generic: Boolean,
    val smartSearch: Boolean,
    /**
     * `POST /inventories/{inv}/ai/find` (#342): Look up's **AI photo** option.
     *
     * Its own boolean even though it equals [drafts] on today's API -- both mean "a provider is configured".
     * The Look up screen depends on FIND and the draft screen on DRAFTS, so the day anything gates one and
     * not the other (a plan that sells drafts only, a model that cannot see, an operator switch) is a change
     * in one server and not in three clients.
     *
     * It defaults to false wherever the field is missing, which is [NONE] and an older server: a client that
     * guessed true would draw a button whose only possible answer is a 404.
     */
    val find: Boolean = false,
    /**
     * `ai.receipts` (#377): whether `POST …/ai/receipt` reads receipts here. Every receipt entry -- the capture
     * mode, the item's **AI add receipt**, the box's **AI add from receipt here**, the share target -- hides
     * while it is false, which it is on every server before the receipt API lands.
     */
    val receipts: Boolean = false,
    /** `ai.receipt_inputs`: which sources the server reads; a client offers exactly these. */
    val receiptInputs: ReceiptInputs? = null,
) {
    companion object {
        val NONE: AiCapability =
            AiCapability(drafts = false, ask = false, generic = false, smartSearch = false, find = false)
    }
}

fun AiInfo.toCapability(): AiCapability =
    AiCapability(
        drafts = drafts,
        ask = ask,
        generic = generic,
        smartSearch = smartSearch,
        find = find,
        receipts = receipts == true,
        receiptInputs = receiptInputs,
    )

/**
 * The Settings switch, resolved against the server.
 *
 * The stored choice is a tri-state on purpose: `null` is "never chosen", and the spec's default is ON. But it
 * is ON only where there is AI to turn on, or a self-hosted instance with no provider would show a switch,
 * already lit, promising to do something every request would answer 503 to.
 */
fun autoDraftEnabled(
    choice: Boolean?,
    capability: AiCapability,
): Boolean = capability.drafts && (choice ?: true)
