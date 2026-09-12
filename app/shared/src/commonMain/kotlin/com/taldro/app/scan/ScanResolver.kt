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
    /** Emits [ResolveStep.Provisional] at most once, then exactly one [ResolveStep.Confirmed]. */
    fun resolve(tag: String): Flow<ResolveStep> =
        flow {
            val inventory = active.current.value
            val guess = index.lookup(tag)
            if (inventory == null) {
                val error = TaldroError.BadRequest(null, "No inventory is selected", null)
                emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
                return@flow
            }
            if (guess == null) {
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
                        index.remove(guess.itemId)
                        classifyEverywhere(tag, inventory, guess = null, corrected = true)
                    } else {
                        emit(ResolveStep.Confirmed(Resolution.Failed(tag, error, guess), corrected = false))
                    }
                }
            }
        }

    private suspend fun FlowCollector<ResolveStep>.classifyEverywhere(
        tag: String,
        inventory: InventorySummary,
        guess: IndexEntry?,
        corrected: Boolean,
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
                        matches.isEmpty() -> Resolution.Unknown(tag)
                        matches.size == 1 -> Resolution.Elsewhere(tag, matches.first())
                        else -> Resolution.Several(tag, matches)
                    }
                emit(ResolveStep.Confirmed(resolution, corrected))
            }
        }
    }
}
