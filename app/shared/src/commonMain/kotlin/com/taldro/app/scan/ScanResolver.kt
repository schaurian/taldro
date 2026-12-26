package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ItemCache
import com.taldro.app.index.IndexEntry
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.LookupRepository
import com.taldro.app.ui.text.numberShaped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/**
 * A tag becomes a [Resolution] (spec 5.4): the local index guess first, then the server's word. No
 * screen calls a lookup endpoint; this is the only caller of [LookupRepository]. It reads the active
 * inventory from [ActiveInventory] and never from `Session` (5.1).
 */
@Suppress("LongParameterList")
class ScanResolver(
    private val index: TagIndex,
    /** Unused: every call goes through the repositories. Kept because this signature is fixed by the plan. */
    @property:Suppress("unused", "UnusedPrivateProperty") private val api: TaldroClient,
    private val active: ActiveInventory,
    /** Unused: the repositories are what write the cache. Kept for the same reason as [api]. */
    @property:Suppress("unused", "UnusedPrivateProperty") private val cache: ItemCache,
    private val lookup: LookupRepository,
    @property:Suppress("unused", "UnusedPrivateProperty") private val items: ItemRepository,
) {
    /**
     * Emits [ResolveStep.Provisional] at most once, then exactly one [ResolveStep.Confirmed].
     *
     * [everywhere] is Look up's **All inventories**: the cross-inventory lookup answers even when the local index
     * holds the tag, so a hit here comes back as `Here` WITH its elsewhere list (or as `Several`), which the scoped
     * path never fills. No provisional step: the guess is about this inventory only, and the question was not.
     */
    fun resolve(
        tag: String,
        everywhere: Boolean = false,
        alternate: String? = null,
    ): Flow<ResolveStep> =
        if (alternate == null || alternate == tag) {
            resolveOne(tag, everywhere)
        } else {
            orAlternate(tag, everywhere, alternate)
        }

    /**
     * [tag] first; only when NOTHING carries it, [alternate] -- the same sticker's other identifier
     * ([ScannedTag.alternate]). Its answer stands only when it found something; otherwise the miss is [tag]'s,
     * so a new item is made on the UID, the identifier both phones read. One `Confirmed`, as ever, and the
     * second lookup's guess is not shown.
     */
    private fun orAlternate(
        tag: String,
        everywhere: Boolean,
        alternate: String,
    ): Flow<ResolveStep> =
        flow {
            var miss: ResolveStep.Confirmed? = null
            resolveOne(tag, everywhere).collect { step ->
                if (step is ResolveStep.Confirmed && step.resolution is Resolution.Unknown) miss = step else emit(step)
            }
            val missed = miss ?: return@flow
            var other: ResolveStep.Confirmed? = null
            resolveOne(alternate, everywhere).collect { step -> if (step is ResolveStep.Confirmed) other = step }
            val found = other?.takeIf { it.resolution !is Resolution.Unknown && it.resolution !is Resolution.Failed }
            emit(found ?: missed)
        }

    private fun resolveOne(
        tag: String,
        everywhere: Boolean,
    ): Flow<ResolveStep> =
        flow {
            val inventory = active.current.value
            val guess = index.lookup(tag)
            if (inventory == null) {
                val error = TaldroError.BadRequest(null, "No inventory is selected", null)
                emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
                return@flow
            }
            if (guess == null || everywhere) {
                classifyEverywhere(tag, inventory, guess = null, corrected = false)
                return@flow
            }
            emit(ResolveStep.Provisional(guess))
            when (val answer = lookup.inInventory(tag)) {
                is ApiResult.Ok -> {
                    val item = answer.value
                    val trashed = item.deletedAt != null
                    val resolution =
                        if (trashed) {
                            Resolution.TrashedHere(tag, item, inventory)
                        } else {
                            Resolution.Here(tag, item, inventory, elsewhere = emptyList())
                        }
                    emit(ResolveStep.Confirmed(resolution, corrected = trashed || item.id != guess.itemId))
                }

                is ApiResult.Err -> {
                    val error = answer.error
                    val namesInventory =
                        error is TaldroError.NotFound &&
                            error.resource == ErrorParser.RESOURCE_INVENTORY
                    if (error is TaldroError.NotFound && !namesInventory) {
                        // `details.resource` named the tag or the item: the entry is stale, so drop it and ask
                        // every inventory instead (5.4). The inventory case is 6.8's and keeps the guess.
                        //
                        // This 404 IS the scoped lookup, so its `details.reason` is the retired answer already:
                        // pass it down rather than let the miss path ask the same question a second time.
                        index.remove(guess.itemId)
                        classifyEverywhere(
                            tag,
                            inventory,
                            guess = null,
                            corrected = true,
                            scopedRetired = error.reason == RETIRED_REASON,
                        )
                    } else {
                        emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
                    }
                }
            }
        }

    /**
     * [scopedRetired] is what the SCOPED lookup already said about this string, when one has run: true if its
     * 404 carried `details.reason = "retired"`. Null means nothing has asked yet, and [unknownOrRetired]
     * decides whether it is worth one request to find out.
     */
    private suspend fun FlowCollector<ResolveStep>.classifyEverywhere(
        tag: String,
        inventory: InventorySummary,
        guess: IndexEntry?,
        corrected: Boolean,
        scopedRetired: Boolean? = null,
    ) {
        when (val answer = lookup.everywhere(tag)) {
            is ApiResult.Err ->
                emit(ResolveStep.Confirmed(Resolution.Failed(tag, answer.error, guess), corrected = false))

            is ApiResult.Ok -> {
                val matches = answer.value.matches
                val here = matches.firstOrNull { it.inventory.id == inventory.id }
                val elsewhere = matches.filter { it.inventory.id != inventory.id }
                val resolution =
                    when {
                        here != null && here.item.deletedAt == null ->
                            Resolution.Here(tag, here.item, inventory, elsewhere)

                        here != null -> Resolution.TrashedHere(tag, here.item, inventory)
                        matches.isEmpty() -> unknownOrRetired(tag, inventory, scopedRetired)
                        matches.size == 1 -> Resolution.Elsewhere(tag, matches.first())
                        else -> Resolution.Several(tag, matches)
                    }
                emit(ResolveStep.Confirmed(resolution, corrected))
            }
        }
    }

    /**
     * A miss that may be a RETIRED number. The cross-inventory lookup "does not list a retired number" (API
     * section 9), so the only thing that can tell the two apart is the SCOPED lookup's 404 and its
     * `details.reason`; this is the one call that asks.
     *
     * Asked only when the string is shaped exactly like a counter number and only when the inventory does not
     * reuse numbers, which is a deliberate trade and not a shortcut:
     *
     *  - it costs ONE extra request on the miss path, and the miss path is the rapid-add path — every unknown
     *    tag in a Stow session goes through here, and paying a second round trip on all of them to catch a
     *    string nobody has printed as a number would double the latency of the app's hottest loop;
     *  - a CUSTOM retired number ("SN-1178") therefore still reaches the ordinary `Unknown` sheet, and the
     *    server's 409 `number_retired` on the create is what reports it. That is the same authority rule the
     *    rest of the app follows — the client never decides a write, it reads the answer;
     *  - with `reuse_numbers` on, a retired string may be claimed again, so there is nothing to warn about and
     *    nothing to ask.
     */
    private suspend fun unknownOrRetired(
        tag: String,
        inventory: InventorySummary,
        scopedRetired: Boolean?,
    ): Resolution {
        if (inventory.reuseNumbers == true) return Resolution.Unknown(tag)
        if (scopedRetired != null) return Resolution.Unknown(tag, retired = scopedRetired)
        if (!numberShaped(tag)) return Resolution.Unknown(tag)
        val scoped = lookup.inInventory(tag)
        val retired =
            scoped is ApiResult.Err &&
                (scoped.error as? TaldroError.NotFound)?.reason == RETIRED_REASON
        return Resolution.Unknown(tag, retired = retired)
    }

    companion object {
        /** `details.reason` on the scoped lookup's 404 (API section 9). */
        const val RETIRED_REASON: String = "retired"
    }
}
