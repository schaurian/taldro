import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InviteDto, InviteWrite } from '@/api/types'

export function useInvites(inv: string): UseQueryResult<InviteDto[], ApiError> {
  return useQuery<InviteDto[], ApiError>({
    queryKey: qk.invites(inv),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/invites', { params: { path: { inv } } })),
  })
}

export function useCreateInvite(inv: string): UseMutationResult<InviteDto, ApiError, InviteWrite> {
  const qc = useQueryClient()
  return useMutation<InviteDto, ApiError, InviteWrite>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/invites', { params: { path: { inv } }, body })),
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.invites(inv) }),
  })
}

/**
 * Revoking takes the invite's `id`. The code is what a person carries and the id is what the
 * route names: `DELETE .../invites/<code>` is a 400 on staging, because the segment is parsed
 * as a uuid before anything else looks at it.
 */
export function useRevokeInvite(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/invites/{id}', { params: { path: { inv, id } } }),
      ),
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.invites(inv) }),
  })
}

/**
 * The link handed to a person. `window.location.origin` rather than a configured value: the UI
 * is same-origin by construction, so the origin a reader is on is the origin an invitee should
 * be sent to — and a hard-coded `production.taldro.com` would send a staging tester to production.
 */
export function inviteUrl(code: string, origin: string = window.location.origin): string {
  return `${origin}/invite/${encodeURIComponent(code)}`
}
