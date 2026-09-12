import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InventorySummary } from '@/api/types'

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

export function useRenameInventory(
  inv: string,
): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (name) =>
      unwrap(api.PATCH('/api/v1/inventories/{inv}', { params: { path: { inv } }, body: { name } })),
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
      // Every key under this inventory now names something that does not exist. Remove rather
      // than invalidate: a refetch of a deleted inventory is a guaranteed 404 banner.
      qc.removeQueries({ queryKey: ['items', inv] })
      qc.removeQueries({ queryKey: ['item', inv] })
      qc.removeQueries({ queryKey: qk.trash(inv) })
      qc.removeQueries({ queryKey: qk.members(inv) })
      qc.removeQueries({ queryKey: qk.invites(inv) })
      qc.removeQueries({ queryKey: qk.inventory(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
