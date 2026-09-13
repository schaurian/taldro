import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, lookupKeys, qk } from '@/api/queryKeys'
import type { ItemDto, TrashEntry } from '@/api/types'

/**
 * The row we rendered is not in the trash any more: somebody restored or purged it in another
 * tab. The 409 `not_trashed` and the 404 are both answers to a request the API was right to
 * refuse, and what is wrong is the list, not the press -- so both mutations refresh the listing
 * instead of leaving a dead row on screen inviting a second attempt.
 */
export function isStaleRow(e: ApiError | null): boolean {
  return e !== null && (e.code === 'not_trashed' || e.code === 'not_found')
}

/**
 * Not paginated, and capped at 1000 entries by the API (spec section 9). There is no cursor and
 * no `next_cursor` here, so this is a plain query rather than an infinite one -- reaching for
 * `useInfiniteItems` would send a `cursor` the endpoint does not accept.
 */
export function useTrash(inv: string): UseQueryResult<TrashEntry[], ApiError> {
  return useQuery<TrashEntry[], ApiError>({
    queryKey: qk.trash(inv),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/trash', { params: { path: { inv } } })),
  })
}

/**
 * What a 409 `not_trashed` makes stale: the trash listing the row came from, and any lookup
 * result holding the same item -- which is the screen that renders "This item is in the trash."
 * with a Restore beside it, and would otherwise go on saying it for ever.
 */
async function refreshStale(qc: QueryClient, inv: string): Promise<void> {
  await Promise.all(
    [qk.trash(inv), ...lookupKeys(inv)].map((queryKey) => qc.invalidateQueries({ queryKey })),
  )
}

/**
 * What a stale row says, and it says it in a toast.
 *
 * The design spec's handling for `not_trashed` (section 6.2) is "invalidate `qk.trash(inv)` and
 * re-render, with a one-line toast", and section 11 allows the app exactly ONE
 * `role="status" aria-live="polite"` region -- the ToastProvider's. Here rather than on either
 * screen because both the trash and the lookup raise it, about the same 409.
 */
export const STALE_ROW =
  'That item has already been restored or removed somewhere else. The list has been refreshed.'

/**
 * Answers the restored `ItemDto` rather than void, and the screen needs it: the API reattaches
 * the subtree to its nearest LIVE ancestor, so `parent_id` in the response is where the item
 * actually landed, which is not always where it was.
 */
export function useRestoreItem(inv: string): UseMutationResult<ItemDto, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, string>({
    mutationFn: (id) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/restore', { params: { path: { inv, id } } }),
      ),
    // A restore brings a whole subtree back and may re-parent it, so every list in the
    // inventory is now wrong -- not only the trash.
    onSuccess: async () => invalidateInventory(qc, inv),
    onError: async (e) => {
      if (isStaleRow(e)) await refreshStale(qc, inv)
    },
  })
}

/**
 * `DELETE /trash/{id}`, not `DELETE /items/{id}`. The latter is *trashing*, which on something
 * already in the trash is a 409 `not_trashed` rather than a permanent delete: two delete verbs
 * on nearly the same path, and the easiest mistake in this API to make.
 */
export function usePurgeItem(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/trash/{id}', { params: { path: { inv, id } } }),
      ),
    onSuccess: async () => invalidateInventory(qc, inv),
    onError: async (e) => {
      if (isStaleRow(e)) await refreshStale(qc, inv)
    },
  })
}

/** Empties the whole trash. The one irreversible control in taldro that takes everything. */
export function usePurgeAll(inv: string): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: () =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/trash', { params: { path: { inv } } })),
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}
