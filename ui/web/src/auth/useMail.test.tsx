import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import {
  useChangeEmail,
  useForgot,
  useResendVerification,
  useReset,
  useVerify,
} from '@/auth/useMail'

import { envelope, unverified } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapperFor(qc: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
  }
}

describe('the five mail calls', () => {
  it('posts exactly the body each route declares', async () => {
    const seen: Record<string, unknown> = {}
    server.use(
      http.post(`${base}/auth/forgot`, async ({ request }) => {
        seen['forgot'] = await request.json()
        return new HttpResponse(null, { status: 202 })
      }),
      http.post(`${base}/auth/reset`, async ({ request }) => {
        seen['reset'] = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/auth/verify`, async ({ request }) => {
        seen['verify'] = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/me/verification/resend`, async ({ request }) => {
        // The route takes NO body at all. A `{}` here would be a 400 that reads like a bug in
        // the route rather than in the call.
        seen['resend'] = await request.text()
        return new HttpResponse(null, { status: 202 })
      }),
      http.post(`${base}/me/email`, async ({ request }) => {
        seen['email'] = await request.json()
        return new HttpResponse(null, { status: 202 })
      }),
    )
    const qc = makeQueryClient()
    const wrapper = wrapperFor(qc)

    const forgot = renderHook(() => useForgot(), { wrapper })
    forgot.result.current.mutate('k@example.com')
    await waitFor(() => expect(forgot.result.current.isSuccess).toBe(true))
    expect(seen['forgot']).toEqual({ email: 'k@example.com' })

    const reset = renderHook(() => useReset(), { wrapper })
    reset.result.current.mutate({ token: 'T', newPassword: 'hunter2hunter2' })
    await waitFor(() => expect(reset.result.current.isSuccess).toBe(true))
    expect(seen['reset']).toEqual({ token: 'T', new_password: 'hunter2hunter2' })

    const verify = renderHook(() => useVerify(), { wrapper })
    verify.result.current.mutate('V')
    await waitFor(() => expect(verify.result.current.isSuccess).toBe(true))
    expect(seen['verify']).toEqual({ token: 'V' })

    const resend = renderHook(() => useResendVerification(), { wrapper })
    resend.result.current.mutate()
    await waitFor(() => expect(resend.result.current.isSuccess).toBe(true))
    expect(seen['resend']).toBe('')

    const change = renderHook(() => useChangeEmail(), { wrapper })
    change.result.current.mutate({ newEmail: 'new@example.com', currentPassword: 'old-secret' })
    await waitFor(() => expect(change.result.current.isSuccess).toBe(true))
    expect(seen['email']).toEqual({ new_email: 'new@example.com', current_password: 'old-secret' })
  })

  /**
   * A verify changes `email_verified_at` and, for an email-change link, the `email` itself -- so
   * the cached session is now a lie, and the banner would stay up. `invalidateQueries` is NOT
   * enough: the router's sign-in guard reads the session through `ensureQueryData`, which serves
   * stale data without revalidating, so the next navigation would read the old body straight out
   * of the cache. Removing it is what makes the next reader fetch.
   *
   * Mutation: `qc.invalidateQueries({ queryKey: qk.me() })` instead of `removeQueries` ->
   * `expect(qc.getQueryData(qk.me())).toBeUndefined()` fails, finding the unverified user.
   */
  it('forgets the cached session after a successful verify', async () => {
    const qc = makeQueryClient()
    qc.setQueryData(qk.me(), unverified())
    const { result } = renderHook(() => useVerify(), { wrapper: wrapperFor(qc) })

    result.current.mutate('V')
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(qc.getQueryData(qk.me())).toBeUndefined()
  })

  /**
   * A refused verify must leave the session alone: a 410 says nothing about who is signed in, and
   * dropping `/me` there would make a signed-in reader's next navigation re-probe for nothing.
   * Mutation: move `removeQueries` into `onSettled` -> `expect(qc.getQueryData(qk.me())).toMatchObject({ email_verified_at: null })`
   * fails with undefined.
   */
  it('leaves the cached session alone when the link is refused', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('gone', 'already used', { reason: 'token_used' }), {
          status: 410,
        }),
      ),
    )
    const qc = makeQueryClient()
    qc.setQueryData(qk.me(), unverified())
    const { result } = renderHook(() => useVerify(), { wrapper: wrapperFor(qc) })

    result.current.mutate('V')
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(result.current.error?.code).toBe('gone')
    expect(qc.getQueryData(qk.me())).toMatchObject({ email_verified_at: null })
  })
})
