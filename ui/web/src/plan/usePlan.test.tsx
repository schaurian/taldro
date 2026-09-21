import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { act, renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { usePlan, useRedeemPlan, useReleasePlan } from '@/plan/usePlan'

import { HOME_KEY_ID, PLAN_KEY, envelope, freePlan, teamsPlan } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function withClient(qc: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
  }
}

describe('usePlan', () => {
  it('reads the plan this account is under', async () => {
    const { result } = renderHook(() => usePlan(), { wrapper: withClient(makeQueryClient()) })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual(freePlan())
  })

  /**
   * Between the API's contract PR and the PR that implements it, the route answers 501 every
   * time; asking three times is two requests for the same answer.
   * Mutation: add `e.code === 'not_implemented'` to `isRetryable` -> `calls` reads 3.
   */
  it('asks a route that is only a contract once', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/me/plan`, () => {
        calls += 1
        return HttpResponse.json(envelope('not_implemented', 'not yet'), { status: 501 })
      }),
    )
    const { result } = renderHook(() => usePlan(), { wrapper: withClient(makeQueryClient()) })
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(result.current.error?.code).toBe('not_implemented')
    expect(calls).toBe(1)
  })
})

describe('useRedeemPlan', () => {
  /**
   * The key goes in the body as `{ key }` and nowhere else, and what is kept afterwards is the
   * ANSWER -- which names the key by `key_id` -- in the plan's own cache entry.
   * Mutation: drop `qc.setQueryData(qk.plan(), plan)` -> the last assertion reads `undefined`.
   */
  it('sends the key in the body and keeps only the answer', async () => {
    const bodies: unknown[] = []
    const urls: string[] = []
    server.use(
      http.post(`${base}/me/plan/redeem`, async ({ request }) => {
        urls.push(request.url)
        bodies.push(await request.json())
        return HttpResponse.json(teamsPlan())
      }),
    )
    const qc = makeQueryClient()
    const { result } = renderHook(() => useRedeemPlan(), { wrapper: withClient(qc) })
    await act(async () => {
      await result.current.mutateAsync(PLAN_KEY)
    })
    expect(bodies).toEqual([{ key: PLAN_KEY }])
    expect(urls[0]).not.toContain(PLAN_KEY)
    expect(qc.getQueryData(qk.plan())).toEqual(teamsPlan())
  })
})

describe('useReleasePlan', () => {
  /**
   * **MUST-RUN mutation MA4.** Without `key_id` the API releases "the one `GET /me/plan`
   * shows" -- the STRONGEST key. A person holding Teams and Home who removes Home would lose
   * Teams. The release always names the key the reader chose.
   * Mutation: call `api.DELETE('/api/v1/me/plan', {})` -> `searchParams.get('key_id')` reads
   * `null`. Nothing else adds the parameter: the handler is the only place the URL is built.
   */
  it('names the key it releases', async () => {
    const urls: string[] = []
    server.use(
      http.delete(`${base}/me/plan`, ({ request }) => {
        urls.push(request.url)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { result } = renderHook(() => useReleasePlan(), {
      wrapper: withClient(makeQueryClient()),
    })
    await act(async () => {
      await result.current.mutateAsync(HOME_KEY_ID)
    })
    expect(urls).toHaveLength(1)
    expect(new URL(urls[0]!).searchParams.get('key_id')).toBe(HOME_KEY_ID)
  })
})
