import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import { toApiError } from '@/api/errors'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { AuthResponseNoToken, UserDto } from '@/api/types'

/**
 * The `/me` probe, as a plain function: `null` means signed out, a 401 resolves and anything
 * else throws. The router's `requireSignedIn` guard runs outside React and cannot use the hook,
 * so both read `/me` through this one body -- otherwise the guard and the shell could disagree
 * about what a 401 means while writing the same cache key.
 */
export async function fetchSession(): Promise<UserDto | null> {
  try {
    return await unwrap(api.GET('/api/v1/me'))
  } catch (e) {
    const err = toApiError(e)
    if (err.code === 'unauthorized') return null
    throw err
  }
}

/** `null` means signed out. A 401 resolves; anything else throws. */
export function useSession(): UseQueryResult<UserDto | null, ApiError> {
  return useQuery<UserDto | null, ApiError>({
    queryKey: qk.me(),
    queryFn: fetchSession,
    // Signed-out is a legitimate answer, not a failure to retry into.
    retry: (attempt, error) => attempt < 2 && error.code !== 'unauthorized',
  })
}

export interface SignInInput {
  email: string
  password: string
  tokenName: string
  remember: boolean
}

export function useSignIn(): UseMutationResult<AuthResponseNoToken, ApiError, SignInInput> {
  const qc = useQueryClient()
  return useMutation<AuthResponseNoToken, ApiError, SignInInput>({
    mutationFn: ({ email, password, tokenName, remember }) =>
      unwrap(
        api.POST('/api/v1/auth/login', {
          body: { email, password, token_name: tokenName },
          // `remember` belongs to the *proxy*, not to the API: the proxy strips it before
          // forwarding and uses it to pick the cookie's lifetime, so api/openapi.json does not
          // declare it and `params.query` is typed `never` for this path. A per-request
          // querySerializer is openapi-fetch's typed way to write a query string the document
          // does not know about. `0` means a tab-lifetime cookie instead of the configured
          // 30 days.
          querySerializer: () => (remember ? '' : 'remember=0'),
        }),
      ),
    onSuccess: async (data) => {
      // The proxy removed `token`; `user` is the rest of the body and is exactly what /me
      // would answer, so seed the cache with it instead of paying a round trip.
      qc.setQueryData(qk.me(), data.user)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useSignOut(): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: () => unwrapVoid(api.POST('/api/v1/auth/logout', {})),
    // Whatever happened upstream, the proxy cleared the cookie. Anything still in the cache
    // belongs to a session that no longer exists.
    onSettled: () => {
      qc.clear()
      qc.setQueryData(qk.me(), null)
    },
  })
}

const BROWSERS: [RegExp, string][] = [
  [/Firefox\/[\d.]+/, 'Firefox'],
  [/Edg\/[\d.]+/, 'Edge'],
  [/OPR\/[\d.]+/, 'Opera'],
  [/Chrome\/[\d.]+/, 'Chrome'],
  [/Version\/[\d.]+.*Safari/, 'Safari'],
]

const PLATFORMS: [RegExp, string][] = [
  [/Android/, 'Android'],
  [/iPhone|iPad|iPod/, 'iOS'],
  [/Mac OS X/, 'macOS'],
  [/Windows/, 'Windows'],
  [/Linux/, 'Linux'],
]

/**
 * The name the API stores for this device's token, shown on /account/tokens. The API bounds it
 * at 1 to 100 characters and 422s outside that, so this never returns an empty string and
 * always truncates.
 */
export function defaultTokenName(ua: string = navigator.userAgent): string {
  const browser = BROWSERS.find(([re]) => re.test(ua))?.[1]
  const platform = PLATFORMS.find(([re]) => re.test(ua))?.[1]
  const name =
    browser && platform ? `${browser} on ${platform}` : (browser ?? platform ?? 'Web browser')
  return name.slice(0, 100)
}
