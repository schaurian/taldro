import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { forgetInventory, qk } from '@/api/queryKeys'
import type { InventorySummary, InventoryWrite } from '@/api/types'

export function useInventories(): UseQueryResult<InventorySummary[], ApiError> {
  return useQuery<InventorySummary[], ApiError>({
    queryKey: qk.inventories(),
    queryFn: () => unwrap(api.GET('/api/v1/inventories')),
    // The switcher reads this on every screen; re-fetching it per navigation is wasteful and
    // a membership change is rare. Invalidated explicitly by create, delete, accept and leave.
    staleTime: 30_000,
  })
}

export function useInventoryQuery(inv: string): UseQueryResult<InventorySummary, ApiError> {
  return useQuery<InventorySummary, ApiError>({
    queryKey: qk.inventory(inv),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}', { params: { path: { inv } } })),
    // The source of `role`, and therefore of what the screen renders. Never stale.
    staleTime: 0,
    // The empty string is not an inventory id, and `GET /inventories/` is not a request worth
    // making. The shell reads this hook on every screen -- there is one scope above the header
    // and it is asked about a route that may not be an inventory at all -- so the "no inventory
    // here" case is the hook's own business rather than something every caller has to remember.
    enabled: inv !== '',
  })
}

export function useCreateInventory(): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (name) => unwrap(api.POST('/api/v1/inventories', { body: { name } })),
    onSuccess: async (created) => {
      qc.setQueryData(qk.inventory(created.id), created)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

function patchInventory(inv: string, body: InventoryWrite): Promise<InventorySummary> {
  return unwrap(api.PATCH('/api/v1/inventories/{inv}', { params: { path: { inv } }, body }))
}

export function useRenameInventory(
  inv: string,
): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (name) => patchInventory(inv, { name }),
    onSuccess: async (updated) => {
      qc.setQueryData(qk.inventory(inv), updated)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

/**
 * The whole inventory write, for the settings that are not the name.
 *
 * Separate from `useRenameInventory` rather than replacing it, because the two are separate
 * forms with separate Save buttons and a mutation carries the pending and error state of ONE of
 * them: sharing one would put a failed numbering save's banner over the name field, and would
 * make both buttons spin for either.
 *
 * `name` is required on `PATCH /inventories/{inv}` even when only a numbering setting is moving
 * (API spec section 9), so a caller changing the counter sends the name the server already has.
 */
export function useUpdateInventory(
  inv: string,
): UseMutationResult<InventorySummary, ApiError, InventoryWrite> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, InventoryWrite>({
    mutationFn: (body) => patchInventory(inv, body),
    onSuccess: async (updated) => {
      qc.setQueryData(qk.inventory(inv), updated)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useDeleteInventory(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (inv) =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}', { params: { path: { inv } } })),
    onSuccess: async (_void, inv) => {
      // Every key under this inventory now names something that does not exist. Removed rather
      // than invalidated -- a refetch of a deleted inventory is a guaranteed 404 banner -- and
      // through the one helper that owns which keys those are, shared with `useLeaveInventory`.
      await forgetInventory(qc, inv)
    },
  })
}
