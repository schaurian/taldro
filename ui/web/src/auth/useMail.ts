import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'

/**
 * The five calls behind the mails. Three are anonymous -- they pass the UI proxy with no cookie
 * and therefore no `Authorization`, and the proxy's Origin check is what protects them -- and two
 * are authenticated.
 *
 * None of them takes or returns a body worth caching, so each is a plain mutation. The only cache
 * work in the file is `useVerify`'s, and its reason is at the call site.
 *
 * Every one of them passes `parseAs: 'text'`, and that is load-bearing rather than cosmetic.
 * openapi-fetch skips parsing only for a 204, a HEAD, or a response carrying `Content-Length: 0`
 * (`node_modules/openapi-fetch/dist/index.mjs`); a **202** with an empty body and no length header
 * -- which is what these three routes answer, and what any proxy re-chunking the reply produces --
 * goes to `response.json()` and throws "Unexpected end of JSON input", which `unwrapVoid` can only
 * report as a `network` failure. A route that returns nothing must never have its body parsed as
 * JSON. The error path is untouched: openapi-fetch reads a non-2xx body with `response.text()` and
 * `JSON.parse`s it whatever `parseAs` says, so the envelope, its `code` and its `details.reason`
 * still arrive -- which is what `linkFailure` branches on.
 */

/**
 * `POST /auth/forgot`. Always 202, whatever the address is: the API answers alike for a known
 * address, an unknown one, an unverified one and a string that is not an address, and the page's
 * one sentence says the same. Anything that is NOT a 202 -- a 429 from the per-IP limit, a 503
 * from a server with no mail -- is about the request, never about the address.
 */
export function useForgot(): UseMutationResult<void, ApiError, string> {
  return useMutation<void, ApiError, string>({
    mutationFn: (email) =>
      unwrapVoid(api.POST('/api/v1/auth/forgot', { body: { email }, parseAs: 'text' })),
  })
}

/** `POST /auth/reset`. 204, and every token of the account is revoked -- see `ResetPage`. */
export function useReset(): UseMutationResult<
  void,
  ApiError,
  { token: string; newPassword: string }
> {
  return useMutation<void, ApiError, { token: string; newPassword: string }>({
    mutationFn: ({ token, newPassword }) =>
      unwrapVoid(
        api.POST('/api/v1/auth/reset', {
          body: { token, new_password: newPassword },
          parseAs: 'text',
        }),
      ),
  })
}

/**
 * `POST /auth/verify`. Anonymous, and it works whether or not this browser is signed in.
 *
 * On success the cached session is REMOVED rather than invalidated. A verify changes
 * `email_verified_at` and, for an email-change link, the `email` itself; the router's sign-in
 * guard reads the session through `ensureQueryData`, which serves stale cached data without
 * revalidating, so an invalidated-but-present body would keep the old address and the banner on
 * screen until a hard reload. Removing it makes the next reader fetch.
 *
 * On failure the session is left exactly as it was: a 410 says nothing about who is signed in.
 */
export function useVerify(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (token) =>
      unwrapVoid(api.POST('/api/v1/auth/verify', { body: { token }, parseAs: 'text' })),
    onSuccess: () => {
      qc.removeQueries({ queryKey: qk.me() })
    },
  })
}

/**
 * `POST /me/verification/resend`. No body at all -- the route declares none, and a `{}` would be
 * a 400 that reads like a routing bug. 202 also when the address was already verified and nothing
 * was sent, which is why the page says "Sent." rather than "A mail is on its way to you."
 */
export function useResendVerification(): UseMutationResult<void, ApiError, void> {
  return useMutation<void, ApiError, void>({
    mutationFn: () => unwrapVoid(api.POST('/api/v1/me/verification/resend', { parseAs: 'text' })),
  })
}

/**
 * `POST /me/email`. 202: the account's address does NOT change here, it changes when the link in
 * the mail is opened -- which is why nothing in the cache is touched. The current password is
 * required so that a stolen session cannot re-home the account.
 */
export function useChangeEmail(): UseMutationResult<
  void,
  ApiError,
  { newEmail: string; currentPassword: string }
> {
  return useMutation<void, ApiError, { newEmail: string; currentPassword: string }>({
    mutationFn: ({ newEmail, currentPassword }) =>
      unwrapVoid(
        api.POST('/api/v1/me/email', {
          body: { new_email: newEmail, current_password: currentPassword },
          parseAs: 'text',
        }),
      ),
  })
}
