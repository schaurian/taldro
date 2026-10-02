import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'

import { inventory, placementAnswer } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'
import { PLACEMENT_DEBOUNCE_MS } from './place'
import { usePlacement } from './usePlacement'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

const WORDS = { name: 'HDMI cable', description: '', properties: {} }
const settle = () => new Promise((r) => setTimeout(r, PLACEMENT_DEBOUNCE_MS + 400))

describe('usePlacement', () => {
  it('asks once the words have settled, with the words', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/placement`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(placementAnswer())
      }),
    )
    const { result } = renderHook(() => usePlacement(inventory.id, WORDS, true), { wrapper })
    await waitFor(() => expect(result.current.data).toEqual(placementAnswer()), { timeout: 3000 })
    expect(bodies).toEqual([WORDS])
  })

  /**
   * A pinned place asks nothing: the page passes `enabled = false` once the place was given or
   * picked. Mutation (MW5): drop `enabled &&` from the query's `enabled` -> one request.
   */
  it('asks nothing while disabled', async () => {
    let asked = 0
    server.use(
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    renderHook(() => usePlacement(inventory.id, WORDS, false), { wrapper })
    await settle()
    expect(asked).toBe(0)
  })

  it('asks nothing without words', async () => {
    let asked = 0
    server.use(
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    renderHook(() => usePlacement(inventory.id, null, true), { wrapper })
    await settle()
    expect(asked).toBe(0)
  })

  /**
   * Parity #8: a FAILED ask after an answer is no suggestion (the row draws Top level), never the
   * previous words' place. `keepPreviousData` covers the wait between two answers only.
   */
  it('a failed ask after an answer leaves no suggestion', async () => {
    let fail = false
    server.use(
      http.post(`${base}/inventories/:inv/placement`, () =>
        fail
          ? HttpResponse.json(
              { error: { code: 'internal', message: 'boom', details: null, request_id: 'r' } },
              { status: 500 },
            )
          : HttpResponse.json(placementAnswer()),
      ),
    )
    const { result, rerender } = renderHook(({ body }) => usePlacement(inventory.id, body, true), {
      wrapper,
      initialProps: { body: WORDS },
    })
    await waitFor(() => expect(result.current.data).toEqual(placementAnswer()), { timeout: 3000 })
    fail = true
    rerender({ body: { ...WORDS, name: 'Drill bits' } })
    await waitFor(() => expect(result.current.isError).toBe(true), { timeout: 3000 })
    expect(result.current.data).toBeUndefined()
  })
})
