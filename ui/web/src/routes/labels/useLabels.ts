import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { GeneratedTag, ItemDetail } from '@/api/types'

/**
 * `POST …/items/{id}/tags/generate`: the item's printable `tt-…` tag, minted or re-read. Idempotent
 * server-side, so a second call for the same item answers the same tag and there is nothing to cache here —
 * the authority is the endpoint, not a local guess.
 *
 * What the success changes is narrow, and so is what it touches. The item gains exactly one tag, so its own
 * cached body gets that tag written in; the lookups of that one tag — this inventory's and the cross-inventory
 * one — are REMOVED, because they may say "nothing carries that" (removed, not invalidated, for
 * `useCreateItem`'s reason: a stale body would paint until the refetch). Lists and search results that show
 * tags are marked stale without a refetch, so the next screen that mounts one reads it fresh.
 *
 * Not `invalidateInventory`: a sheet mounts one item query per label, and an inventory-wide invalidation per
 * label refetched every one of them per success — 20 labels cost 230 item GETs.
 */
export function useGenerateTag(inv: string): UseMutationResult<GeneratedTag, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<GeneratedTag, ApiError, string>({
    mutationFn: (id) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/tags/generate', {
          params: { path: { inv, id } },
        }),
      ),
    onSuccess: async ({ tag }, id) => {
      qc.setQueryData<ItemDetail>(qk.item(inv, id), (old) =>
        old === undefined || old.tags.includes(tag) ? old : { ...old, tags: [...old.tags, tag] },
      )
      qc.removeQueries({ queryKey: qk.lookup(inv, tag) })
      qc.removeQueries({ queryKey: qk.lookup(null, tag) })
      await Promise.all([
        qc.invalidateQueries({ queryKey: ['items', inv], refetchType: 'none' }),
        qc.invalidateQueries({ queryKey: ['search', inv], refetchType: 'none' }),
      ])
    },
  })
}
