import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { CreatedTokenDto, TokenDto, UserDto } from '@/api/types'

export function useUpdateMe(): UseMutationResult<UserDto, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<UserDto, ApiError, string>({
    mutationFn: (displayName) =>
      unwrap(api.PATCH('/api/v1/me', { body: { display_name: displayName } })),
    // The response IS the user, and the shell's greeting reads the same key -- so seed it
    // rather than invalidating and paying a round trip for a body already in hand.
    onSuccess: (updated) => qc.setQueryData(qk.me(), updated),
  })
}

export function useChangePassword(): UseMutationResult<
  void,
  ApiError,
  { currentPassword: string; newPassword: string }
> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, { currentPassword: string; newPassword: string }>({
    mutationFn: ({ currentPassword, newPassword }) =>
      unwrapVoid(
        api.POST('/api/v1/me/password', {
          body: { current_password: currentPassword, new_password: newPassword },
        }),
      ),
    // The API revokes every OTHER token on a password change and keeps the one making the
    // request, so the sibling screen's list is now wrong even though nothing here shows it.
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.tokens() }),
  })
}

export function useDeleteMe(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    // A body on a DELETE, which is unusual enough to be worth stating: `DeleteMeRequest`
    // requires `password`, and a body-less call is a 400 that reads like a routing bug.
    mutationFn: (password) => unwrapVoid(api.DELETE('/api/v1/me', { body: { password } })),
    // The account is gone. Everything cached belongs to a user that no longer exists.
    onSuccess: () => {
      qc.clear()
      qc.setQueryData(qk.me(), null)
    },
  })
}

export function useTokens(): UseQueryResult<TokenDto[], ApiError> {
  return useQuery<TokenDto[], ApiError>({
    queryKey: qk.tokens(),
    queryFn: () => unwrap(api.GET('/api/v1/me/tokens')),
    // `last_used_at` moves with every request, so a cached list goes stale immediately -- and
    // this is the screen where "is that old phone still signed in?" has to be answered honestly.
    staleTime: 0,
  })
}

/**
 * The mutation variable is the whole token rather than its id, because whether it is the CURRENT
 * one decides what happens after the DELETE, and that decision belongs here rather than in one
 * page's per-call handler: the id alone threw away the only thing the hook needed to know.
 */
export function useRevokeToken(): UseMutationResult<void, ApiError, TokenDto> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, TokenDto>({
    mutationFn: (t) =>
      unwrapVoid(api.DELETE('/api/v1/me/tokens/{id}', { params: { path: { id: t.id } } })),
    onSuccess: async (_data, t) => {
      // Revoking the current token destroys the bearer the sealed cookie still carries, so asking
      // for the list again is a request that can only be answered with a 401 -- and that 401 lands
      // in the list's own error banner and sits there for the whole of POST /auth/logout and the
      // navigate away, telling the reader something failed at the exact moment the thing they
      // asked for succeeded. There is nothing left to show a list to: the page is leaving.
      if (t.current) return
      await qc.invalidateQueries({ queryKey: qk.tokens() })
    },
    onError: async (e) => {
      // Already revoked elsewhere: the list is stale, not the request.
      if (e.code === 'not_found') await qc.invalidateQueries({ queryKey: qk.tokens() })
    },
  })
}

export interface CreateTokenInput {
  name: string
  /** `null` OMITS the field: the schema's "omitted means never", not an explicit null. */
  expiresInDays: number | null
  readOnly: boolean
}

/**
 * `POST /me/tokens`. The one response in the whole API that carries a secret, and it carries it
 * exactly once -- so nothing here caches it, seeds it, or puts it in a query key. It is handed to
 * the caller and lives in that component's state until the dialog closes.
 *
 * `expires_in_days` is omitted rather than sent as null for "never", the same trade
 * `InvitesPage::writeOf` makes with `expires_in_hours`: omission is what the schema documents and
 * the shape that survives the day the range validation stops accepting null. `read_only` is always
 * sent, because it is a boolean the person chose rather than a field they left blank.
 *
 * It carries a [`CREATE_TOKEN_MUTATION`] key for one reason: so the dialog can find this mutation
 * in the cache and remove it. `UseMutationResult.reset` does not -- it detaches the component and
 * leaves the mutation, `state.data` and the secret in it, sitting in the `MutationCache` until
 * garbage collection, five minutes later by default.
 */
export const CREATE_TOKEN_MUTATION = ['me', 'tokens', 'create'] as const

export function useCreateToken(): UseMutationResult<CreatedTokenDto, ApiError, CreateTokenInput> {
  const qc = useQueryClient()
  return useMutation<CreatedTokenDto, ApiError, CreateTokenInput>({
    mutationKey: CREATE_TOKEN_MUTATION,
    mutationFn: ({ name, expiresInDays, readOnly }) =>
      unwrap(
        api.POST('/api/v1/me/tokens', {
          body: {
            name,
            ...(expiresInDays === null ? {} : { expires_in_days: expiresInDays }),
            read_only: readOnly,
          },
        }),
      ),
    // The list is now longer by one, and it is on the screen behind the dialog.
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.tokens() }),
  })
}
