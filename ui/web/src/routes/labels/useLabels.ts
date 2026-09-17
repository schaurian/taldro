import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, lookupKeys } from '@/api/queryKeys'
import type { GeneratedTag } from '@/api/types'

/**
 * `POST …/items/{id}/tags/generate`: the item's printable `tt-…` tag, minted or re-read. Idempotent
 * server-side, so a second call for the same item answers the same tag and there is nothing to cache here —
 * the authority is the endpoint, not a local guess.
 *
 * The invalidation is `useCreateItem`'s, for its reason: the item gains a tag, so every lookup answer in this
 * inventory that said "nothing carries that" may now be wrong, and the item's own body is stale.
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
    onSuccess: async () => {
      for (const queryKey of lookupKeys(inv)) qc.removeQueries({ queryKey })
      await invalidateInventory(qc, inv)
    },
  })
}
