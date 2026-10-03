import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InventorySummary, InvitePreview, RegisterResponseNoToken } from '@/api/types'

/**
 * The preview needs no auth, which is what makes a pasted link work; signed in, the proxy sends the
 * bearer anyway, and the API answers a removed member the same 410 the accept would.
 */
export function useInvitePreview(code: string): UseQueryResult<InvitePreview, ApiError> {
  return useQuery<InvitePreview, ApiError>({
    queryKey: qk.invitePreview(code),
    queryFn: () => unwrap(api.GET('/api/v1/invites/{code}', { params: { path: { code } } })),
    // A 404 and a 410 are both final answers about this code; retrying either says nothing new.
    retry: false,
    enabled: code.length > 0,
  })
}

export function useAcceptInvite(): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (code) =>
      unwrap(api.POST('/api/v1/invites/{code}/accept', { params: { path: { code } } })),
    onSuccess: async (summary) => {
      // The response IS the summary, so the switcher can show the new inventory without
      // waiting for a list refetch — but the list is now wrong, so invalidate it too.
      qc.setQueryData(qk.inventory(summary.id), summary)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export interface RegisterInput {
  email: string
  password: string
  displayName: string
  /** `null` or an empty string omits the field: the first user of an instance has no code. */
  inviteCode: string | null
  tokenName: string
  remember: boolean
}

export function useRegister(): UseMutationResult<RegisterResponseNoToken, ApiError, RegisterInput> {
  const qc = useQueryClient()
  return useMutation<RegisterResponseNoToken, ApiError, RegisterInput>({
    mutationFn: ({ email, password, displayName, inviteCode, tokenName, remember }) => {
      const code = inviteCode?.trim() ?? ''
      return unwrap(
        api.POST('/api/v1/auth/register', {
          body: {
            email,
            password,
            display_name: displayName,
            token_name: tokenName,
            // Omit, never send "": the schema types it nullable, but an empty string is a
            // value the API validates and refuses, and the user left it blank deliberately.
            ...(code === '' ? {} : { invite_code: code }),
          },
          // `remember` belongs to the proxy, not to the API: it is stripped before forwarding
          // and picks the sealed cookie's lifetime, so api/openapi.json does not declare it and
          // `params.query` is typed `never` here. Same mechanism as sign-in.
          querySerializer: () => (remember ? '' : 'remember=0'),
        }),
      ) as Promise<RegisterResponseNoToken>
    },
    onSuccess: async (data) => {
      qc.setQueryData(qk.me(), data.user)
      qc.setQueryData(qk.inventory(data.inventory.id), data.inventory)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
