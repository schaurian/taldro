import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { useDraftFromPhoto, useMyAi } from '@/ai/useAi'
import { makeQueryClient } from '@/api/client'
import type { ImageWrite } from '@/api/types'

import { aiDraft, inventory, myAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useMyAi', () => {
  /**
   * A server with no AI is never asked about an allowance it does not grant. `GET /me/ai`
   * answers on such a server too, so nothing breaks if it is called -- but a request per
   * navigation for a number nothing will ever draw is a request this app does not make.
   * Mutation: drop `enabled` from the query -> `calls` is 1, not 0.
   */
  it('asks nothing while the server has no AI', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        calls += 1
        return HttpResponse.json(myAi())
      }),
    )
    const { result } = renderHook(() => useMyAi(false), { wrapper })
    await waitFor(() => expect(result.current.fetchStatus).toBe('idle'))
    expect(calls).toBe(0)
    expect(result.current.data).toBeUndefined()
  })

  it('reads the remaining count when the server has AI', async () => {
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 12 })),
      ),
    )
    const { result } = renderHook(() => useMyAi(true), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual({ access: 'taste', taste_remaining: 12 })
  })
})

describe('useDraftFromPhoto', () => {
  /**
   * The body is exactly `{ image }` -- the same `ImageWrite` an item POST sends, unaltered. A
   * re-encode or a thumbnail here would hand the provider something other than the photograph
   * the person is looking at.
   * Mutation: send `{ image: { base64: w.base64 } }` -> the `toEqual` fails on the missing mime.
   */
  it('posts the picked photo unchanged and answers the draft', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(aiDraft)
      }),
    )
    const { result } = renderHook(() => useDraftFromPhoto(inventory.id), { wrapper })
    result.current.mutate(PHOTO)
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(bodies).toEqual([{ image: PHOTO }])
    expect(result.current.data?.name).toBe('Cordless drill')
  })

  /**
   * The counter falls with every action, so it is re-read after every action -- including a
   * failed one, because a failure that the server still charged for would otherwise leave a
   * stale, too-large number on screen beside the button that just failed.
   * Mutation: move the invalidation from `onSettled` to `onSuccess` -> the second `waitFor`
   * fails on `counts` staying 1.
   */
  it('re-reads the allowance after a draft, successful or not', async () => {
    let counts = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        counts += 1
        return HttpResponse.json(myAi({ access: 'taste', taste_remaining: 3 }))
      }),
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(
          {
            error: {
              code: 'bad_gateway',
              message: 'upstream',
              details: { reason: 'ai_provider' },
              request_id: 'r',
            },
          },
          { status: 502 },
        ),
      ),
    )
    const qc = makeQueryClient()
    function bothWrapper({ children }: { children: ReactNode }) {
      return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    }
    const { result } = renderHook(
      () => ({ mine: useMyAi(true), draft: useDraftFromPhoto(inventory.id) }),
      { wrapper: bothWrapper },
    )
    await waitFor(() => expect(counts).toBe(1))
    result.current.draft.mutate(PHOTO)
    await waitFor(() => expect(result.current.draft.isError).toBe(true))
    await waitFor(() => expect(counts).toBe(2))
    expect(result.current.draft.error?.code).toBe('bad_gateway')
  })
})
