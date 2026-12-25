import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import { act, renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import {
  useAskTaldro,
  useCancelProposal,
  useConfirmProposal,
  useDeleteThread,
  useDeleteThreads,
  useDraftFromPhoto,
  useFindByPhoto,
  useProposal,
  useReadReceipt,
  useSmartSearch,
  useThread,
  useThreads,
  useUndoChange,
} from '@/ai/useAi'
import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import type { ImageWrite } from '@/api/types'

import {
  THREAD_ID,
  aiDraft,
  askAnswer,
  findAnswer,
  inventory,
  proposalView,
  receiptAnswer,
  searchResults,
  thread,
  threadSummary,
} from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

/**
 * Nightly #196 left most of `useAi.ts` with nothing behind it: the path each hook fills in (msw's
 * `:inv` matches a literal `{inv}` too), the cache key each one reads or drops, and the exact
 * invalidations each one asks for (`{}` invalidates everything and so passed every count-based
 * test). These pin them: the request's own path, and the client's calls, argument for argument.
 */

const INV = inventory.id
const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }
const PROPOSAL = 'pppppppp-pppp-7ppp-8ppp-pppppppppppp'
const CHANGE = 'cccccccc-cccc-7ccc-8ccc-cccccccccccc'

function spied(): {
  qc: QueryClient
  invalidated: ReturnType<typeof vi.fn>
  removed: ReturnType<typeof vi.fn>
  wrapper: (p: { children: ReactNode }) => ReactNode
} {
  const qc = makeQueryClient()
  const invalidated = vi.spyOn(qc, 'invalidateQueries') as unknown as ReturnType<typeof vi.fn>
  const removed = vi.spyOn(qc, 'removeQueries') as unknown as ReturnType<typeof vi.fn>
  function wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
  }
  return { qc, invalidated, removed, wrapper }
}

function failure(status: number, code: string, details?: unknown) {
  return HttpResponse.json(
    { error: { code, message: 'x', details, request_id: 'r' } },
    { status },
  )
}

/** Records the pathname (and query) of every request the handler answers. */
function recorder(): { paths: string[]; note: (r: Request) => void } {
  const paths: string[] = []
  return { paths, note: (r) => paths.push(new URL(r.url).pathname + new URL(r.url).search) }
}

const SERVER_KEY = { queryKey: qk.server() }
const MYAI_KEY = { queryKey: qk.myAi() }

/**
 * The four AI mutations that spend an action share one rule for `GET /server`: only an
 * `unavailable` whose reason is `ai_disabled` re-reads it. Everything else leaves it alone, and
 * every outcome -- answered, refused, or refused with no detail at all -- re-reads `myAi`.
 */
interface Spender {
  name: string
  route: string
  useHook: () => { mutate: (...args: never[]) => void; isPending: boolean }
  input: unknown
  ok: () => Response
}

const spenders: Spender[] = [
  {
    name: 'useDraftFromPhoto',
    route: 'draft',
    useHook: () => useDraftFromPhoto(INV),
    input: PHOTO,
    ok: () => HttpResponse.json(aiDraft),
  },
  {
    name: 'useFindByPhoto',
    route: 'find',
    useHook: () => useFindByPhoto(INV),
    input: PHOTO,
    ok: () => HttpResponse.json(findAnswer()),
  },
  {
    name: 'useAskTaldro',
    route: 'ask',
    useHook: () => useAskTaldro(INV),
    input: { question: 'where is the drill?' },
    ok: () => HttpResponse.json(askAnswer()),
  },
  {
    name: 'useReadReceipt',
    route: 'receipt',
    useHook: () => useReadReceipt(INV).read,
    input: { source: { kind: 'text', text: 'Summe 12,00' } },
    ok: () => HttpResponse.json(receiptAnswer()),
  },
]

describe.each(spenders)('$name', ({ route, useHook, input, ok }) => {
  async function run(answer: () => Response) {
    const rec = recorder()
    server.use(
      http.post(`${base}/inventories/:inv/ai/${route}`, ({ request }) => {
        rec.note(request)
        return answer()
      }),
    )
    const s = spied()
    const { result } = renderHook(useHook, { wrapper: s.wrapper })
    act(() => {
      // Each hook gets its own input; the table cannot type the four at once.
      ;(result.current.mutate as (v: unknown) => void)(input)
    })
    await waitFor(() => expect(result.current.isPending).toBe(false))
    await waitFor(() => expect(s.invalidated).toHaveBeenCalledWith(MYAI_KEY))
    return { ...s, paths: rec.paths }
  }

  it('posts to this inventory and re-reads the allowance, by key', async () => {
    const { paths, invalidated } = await run(ok)
    expect(paths).toEqual([`/api/v1/inventories/${INV}/ai/${route}`])
    expect(invalidated).not.toHaveBeenCalledWith(SERVER_KEY)
  })

  it('re-reads the server document on ai_disabled, and only then', async () => {
    const disabled = await run(() => failure(503, 'unavailable', { reason: 'ai_disabled' }))
    expect(disabled.invalidated).toHaveBeenCalledWith(SERVER_KEY)

    const busy = await run(() => failure(503, 'unavailable', { reason: 'ai_busy' }))
    expect(busy.invalidated).not.toHaveBeenCalledWith(SERVER_KEY)

    // The reason without the code: not the stale-capability answer.
    const forbidden = await run(() => failure(403, 'forbidden', { reason: 'ai_disabled' }))
    expect(forbidden.invalidated).not.toHaveBeenCalledWith(SERVER_KEY)

    const upstream = await run(() => failure(502, 'bad_gateway'))
    expect(upstream.invalidated).not.toHaveBeenCalledWith(SERVER_KEY)
  })

  // `objectDetail()?.` -> `objectDetail().` threw inside onError, and onSettled -- the allowance
  // re-read `run` waits for -- never ran.
  it('survives an unavailable with no detail at all', async () => {
    const bare = await run(() => failure(503, 'unavailable'))
    expect(bare.invalidated).not.toHaveBeenCalledWith(SERVER_KEY)
  })
})

describe('the reads', () => {
  it('useSmartSearch asks this inventory for the term, twenty at most', async () => {
    const rec = recorder()
    server.use(
      http.get(`${base}/inventories/:inv/search`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json(searchResults())
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useSmartSearch(INV, 'drill', true), {
      wrapper: s.wrapper,
    })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/search?q=drill&limit=20`])
  })

  it('useThreads lists this inventory’s conversations', async () => {
    const rec = recorder()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json({ threads: [threadSummary()] })
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useThreads(INV, true), { wrapper: s.wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/threads`])
  })

  it('useThread reads one conversation under its own id, and none for null', async () => {
    const rec = recorder()
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads/:id`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json(thread())
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useThread(INV, THREAD_ID), { wrapper: s.wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/threads/${THREAD_ID}`])
    expect(s.qc.getQueryData(qk.thread(INV, THREAD_ID))).toEqual(thread())

    renderHook(() => useThread(INV, null), { wrapper: s.wrapper })
    expect(s.qc.getQueryCache().find({ queryKey: qk.thread(INV, ''), exact: true })).toBeDefined()
    expect(rec.paths).toHaveLength(1)
  })

  it('useProposal reads under the conversation’s prefix, only when asked', async () => {
    const rec = recorder()
    server.use(
      http.get(`${base}/inventories/:inv/ai/proposals/:id`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json(proposalView({ id: PROPOSAL }))
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useProposal(INV, PROPOSAL, true), { wrapper: s.wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/proposals/${PROPOSAL}`])
    expect(s.qc.getQueryData(['askThread', INV, 'proposal', PROPOSAL])).toEqual(
      proposalView({ id: PROPOSAL }),
    )
  })
})

describe('the writes', () => {
  it('useDeleteThread drops that conversation and re-reads the list', async () => {
    const rec = recorder()
    server.use(
      http.delete(`${base}/inventories/:inv/ai/threads/:id`, ({ request }) => {
        rec.note(request)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useDeleteThread(INV), { wrapper: s.wrapper })
    await act(async () => result.current.mutateAsync(THREAD_ID))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/threads/${THREAD_ID}`])
    expect(s.removed.mock.calls).toEqual([[{ queryKey: qk.thread(INV, THREAD_ID) }]])
    expect(s.invalidated.mock.calls).toEqual([[{ queryKey: qk.threads(INV) }]])
  })

  it('useDeleteThreads drops every conversation here and re-reads the list', async () => {
    const rec = recorder()
    server.use(
      http.delete(`${base}/inventories/:inv/ai/threads`, ({ request }) => {
        rec.note(request)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useDeleteThreads(INV), { wrapper: s.wrapper })
    await act(async () => result.current.mutateAsync())
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/threads`])
    expect(s.removed.mock.calls).toEqual([[{ queryKey: ['askThread', INV] }]])
    expect(s.invalidated.mock.calls).toEqual([[{ queryKey: qk.threads(INV) }]])
  })

  it('useConfirmProposal confirms that proposal and invalidates the inventory', async () => {
    const rec = recorder()
    server.use(
      http.post(`${base}/inventories/:inv/ai/proposals/:id/confirm`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json(proposalView({ id: PROPOSAL, state: 'confirmed' }))
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useConfirmProposal(INV), { wrapper: s.wrapper })
    await act(async () => result.current.mutateAsync({ id: PROPOSAL, body: {} }))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/proposals/${PROPOSAL}/confirm`])
    expect(s.invalidated).toHaveBeenCalledWith({ queryKey: ['askThread', INV] })
    expect(s.invalidated).toHaveBeenCalledWith({ queryKey: qk.inventories() })
  })

  it('useCancelProposal cancels that proposal and re-reads the conversation', async () => {
    const rec = recorder()
    server.use(
      http.post(`${base}/inventories/:inv/ai/proposals/:id/cancel`, ({ request }) => {
        rec.note(request)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useCancelProposal(INV), { wrapper: s.wrapper })
    await act(async () => result.current.mutateAsync(PROPOSAL))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/proposals/${PROPOSAL}/cancel`])
    expect(s.invalidated.mock.calls).toEqual([[{ queryKey: ['askThread', INV] }]])
  })

  it('useUndoChange undoes that change and invalidates the inventory', async () => {
    const rec = recorder()
    server.use(
      http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, ({ request }) => {
        rec.note(request)
        return HttpResponse.json({ undone: [], left: [] })
      }),
    )
    const s = spied()
    const { result } = renderHook(() => useUndoChange(INV), { wrapper: s.wrapper })
    await act(async () => result.current.mutateAsync(CHANGE))
    expect(rec.paths).toEqual([`/api/v1/inventories/${INV}/ai/changes/${CHANGE}/undo`])
    expect(s.invalidated).toHaveBeenCalledWith({ queryKey: ['askThread', INV] })
    expect(s.invalidated).toHaveBeenCalledWith({ queryKey: qk.inventories() })
  })
})

describe('useReadReceipt abort', () => {
  // `controller.current?.abort()` -> `controller.current.abort()` threw on a Back before any read.
  it('is harmless before anything was read', () => {
    const s = spied()
    const { result } = renderHook(() => useReadReceipt(INV), { wrapper: s.wrapper })
    expect(() => result.current.abort()).not.toThrow()
  })
})
