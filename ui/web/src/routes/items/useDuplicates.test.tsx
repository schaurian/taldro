import { QueryClientProvider } from '@tanstack/react-query'
import { act, renderHook } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import type { DuplicateProbe } from '@/api/types'

import { dupMatch, envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'
import { DUPLICATE_DEBOUNCE_MS, probeKey } from './duplicateState'
import { useDuplicates } from './useDuplicates'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

/** Advances the fake clock in small steps, letting each request and its answer land. */
async function tick(ms: number) {
  for (let left = ms; left > 0; left -= 10) {
    await act(() => vi.advanceTimersByTimeAsync(Math.min(10, left)))
  }
}

function recorder(bodies: unknown[], status = 200) {
  return http.post(`${base}/inventories/:inv/duplicates`, async ({ request }) => {
    bodies.push(await request.json())
    return status === 200
      ? HttpResponse.json({ results: [{ matches: [dupMatch('name')] }] })
      : HttpResponse.json(envelope('not_implemented', 'not yet'), { status })
  })
}

const probe = (name: string, tags: string[] = []): DuplicateProbe => ({
  name,
  description: '',
  properties: {},
  tags,
})

describe('useDuplicates', () => {
  beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] }))
  afterEach(() => vi.useRealTimers())

  it('asks once, 500 ms after the typing stops, with the last words', async () => {
    const bodies: unknown[] = []
    server.use(recorder(bodies))
    const { result, rerender } = renderHook(
      ({ p }: { p: DuplicateProbe | null }) => useDuplicates(inventory.id, p, true),
      { wrapper, initialProps: { p: null as DuplicateProbe | null } },
    )
    for (const name of ['Boh', 'Bohr', 'Bohrm', 'Bohrmaschine']) {
      rerender({ p: probe(name) })
      await tick(100)
    }
    await tick(DUPLICATE_DEBOUNCE_MS - 150)
    expect(bodies).toHaveLength(0)
    await tick(300)
    expect(bodies).toEqual([{ probes: [probe('Bohrmaschine')] }])
    expect(result.current).toEqual({
      for: probeKey(probe('Bohrmaschine')),
      matches: [dupMatch('name')],
    })
  })

  it('a tag added asks without waiting', async () => {
    const bodies: unknown[] = []
    server.use(recorder(bodies))
    const { rerender } = renderHook(
      ({ p }: { p: DuplicateProbe | null }) => useDuplicates(inventory.id, p, true),
      { wrapper, initialProps: { p: probe('Bohrmaschine') as DuplicateProbe | null } },
    )
    await tick(100)
    expect(bodies).toHaveLength(1)
    rerender({ p: probe('Bohrmaschine', ['shelf-b-3']) })
    await tick(100)
    expect(bodies).toEqual([
      { probes: [probe('Bohrmaschine')] },
      { probes: [probe('Bohrmaschine', ['shelf-b-3'])] },
    ])
  })

  it('a 501 is no hint', async () => {
    const bodies: unknown[] = []
    server.use(recorder(bodies, 501))
    const { result } = renderHook(() => useDuplicates(inventory.id, probe('Bohrmaschine'), true), {
      wrapper,
    })
    await tick(200)
    expect(bodies).toHaveLength(1)
    expect(result.current).toBeUndefined()
  })

  it('asks nothing while disabled', async () => {
    const bodies: unknown[] = []
    server.use(recorder(bodies))
    const { result } = renderHook(() => useDuplicates(inventory.id, probe('Bohrmaschine'), false), {
      wrapper,
    })
    await tick(DUPLICATE_DEBOUNCE_MS + 200)
    expect(bodies).toHaveLength(0)
    expect(result.current).toBeUndefined()
  })
})
