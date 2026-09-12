import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { forgetInventory, qk } from '@/api/queryKeys'
import type { MemberDto, Role } from '@/api/types'

export function useMembers(inv: string): UseQueryResult<MemberDto[], ApiError> {
  return useQuery<MemberDto[], ApiError>({
    queryKey: qk.members(inv),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/members', { params: { path: { inv } } })),
  })
}

export function useUpdateMember(
  inv: string,
): UseMutationResult<MemberDto, ApiError, { user: string; role: Role }> {
  const qc = useQueryClient()
  return useMutation<MemberDto, ApiError, { user: string; role: Role }>({
    mutationFn: ({ user, role }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/members/{user}', {
          params: { path: { inv, user } },
          body: { role },
        }),
      ),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: qk.members(inv) })
      // Changing your *own* role changes what every screen may render, and that comes from
      // GET /inventories/{inv}. Without this the nav keeps offering Invites to an owner who has
      // just demoted themselves, and this screen keeps the role select that did it.
      await qc.invalidateQueries({ queryKey: qk.inventory(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

/**
 * Leaving is `remove_member` on your own id, so it is the same request — but not the same cache
 * event. Afterwards every key under this inventory names something this account can no longer
 * read, and invalidating those asks for them again. `forgetInventory` is that discipline, and it
 * is shared with `useDeleteInventory`: the same keys, lost for a different reason.
 */
export function useLeaveInventory(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (user) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/members/{user}', {
          params: { path: { inv, user } },
        }),
      ),
    onSuccess: async () => {
      await forgetInventory(qc, inv)
    },
  })
}

export function useRemoveMember(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (user) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/members/{user}', {
          params: { path: { inv, user } },
        }),
      ),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: qk.members(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
