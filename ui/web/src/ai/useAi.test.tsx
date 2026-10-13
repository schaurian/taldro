import { QueryClientProvider } from '@tanstack/react-query'
import { act, renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import {
  useAskTaldro,
  useDraftFromPhoto,
  useFindByPhoto,
  useMyAi,
  useReadReceipt,
  useSmartSearch,
} from '@/ai/useAi'
import { makeQueryClient } from '@/api/client'
import type { ImageWrite } from '@/api/types'
import { useServerInfo } from '@/api/useServerInfo'

import {
  aiDraft,
  askAnswer,
  findAnswer,
  findCandidate,
  inventory,
  myAi,
  receiptAnswer,
  searchResults,
  serverWithAi,
} from '../../test/fixtures'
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
    expect(result.current.data).toEqual(myAi({ access: 'taste', taste_remaining: 12 }))
  })

  /**
   * Inside an inventory the counter is what pays THERE: an AI action is charged to the plan
   * covering the inventory it happens in, which may be somebody else's.
   * Mutation: drop the `inventory` query parameter -> `seen` reads `[null]`.
   */
  it('asks what pays for AI in the inventory it is given', async () => {
    const seen: (string | null)[] = []
    server.use(
      http.get(`${base}/me/ai`, ({ request }) => {
        seen.push(new URL(request.url).searchParams.get('inventory'))
        return HttpResponse.json(myAi())
      }),
    )
    const { result } = renderHook(() => useMyAi(true, inventory.id), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(seen).toEqual([inventory.id])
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

describe('ask taldro', () => {
  /**
   * The body is the contract's `AskRequest` and nothing else: `thread_id` is omitted on a first
   * question rather than sent as null, because `exactOptionalPropertyTypes` is on here and the
   * API's `Option<Uuid>` is "absent", not "null".
   * Mutation: always send `thread_id` -> the first body assertion fails on the extra key.
   */
  it('sends the question, and the thread only when there is one', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(askAnswer())
      }),
    )
    const { result } = renderHook(() => useAskTaldro(inventory.id), { wrapper })
    await act(async () => {
      await result.current.mutateAsync({ question: 'where is the drill?' })
    })
    await act(async () => {
      await result.current.mutateAsync({ question: 'and the bits?', thread_id: 'T1' })
    })
    expect(bodies[0]).toEqual({ question: 'where is the drill?' })
    expect(bodies[1]).toEqual({ question: 'and the bits?', thread_id: 'T1' })
  })

  /**
   * One question is one AI action against the same counter a draft spends, so the allowance is
   * re-read after EVERY ask -- settled, not success, because a question that failed may still
   * have been charged for.
   * Mutation: `onSuccess` instead of `onSettled` -> the second count assertion reads 1.
   */
  it('re-reads the allowance after a question, answered or not', async () => {
    let allowance = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        allowance += 1
        return HttpResponse.json(myAi({ access: 'taste', taste_remaining: 5 }))
      }),
      http.post(`${base}/inventories/:inv/ai/ask`, () =>
        HttpResponse.json(
          { error: { code: 'bad_gateway', message: 'x', details: { reason: 'ai_provider' } } },
          { status: 502 },
        ),
      ),
    )
    const qc = makeQueryClient()
    const wrap = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(
      () => ({ mine: useMyAi(true), ask: useAskTaldro(inventory.id) }),
      {
        wrapper: wrap,
      },
    )
    await waitFor(() => expect(allowance).toBe(1))
    await act(async () => {
      await result.current.ask.mutateAsync({ question: 'q' }).catch(() => undefined)
    })
    await waitFor(() => expect(allowance).toBe(2))
  })

  /**
   * `503 ai_disabled` is the one answer that proves `GET /server` is stale: the capability
   * document said ask exists and the route says no provider is configured. Re-reading it is what
   * makes the nav item and the whole page disappear on the next paint.
   * Mutation: drop the `onError` handler -> `servers` stays at 1.
   */
  it('re-reads the capability document when the route says AI is off', async () => {
    let servers = 0
    server.use(
      http.get(`${base}/server`, () => {
        servers += 1
        return HttpResponse.json(serverWithAi({ ask: true }))
      }),
      http.post(`${base}/inventories/:inv/ai/ask`, () =>
        HttpResponse.json(
          { error: { code: 'unavailable', message: 'x', details: { reason: 'ai_disabled' } } },
          { status: 503 },
        ),
      ),
    )
    const qc = makeQueryClient()
    const wrap = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(
      () => ({ info: useServerInfo(), ask: useAskTaldro(inventory.id) }),
      { wrapper: wrap },
    )
    await waitFor(() => expect(servers).toBe(1))
    await act(async () => {
      await result.current.ask.mutateAsync({ question: 'q' }).catch(() => undefined)
    })
    await waitFor(() => expect(servers).toBe(2))
  })
})

describe('the smart search', () => {
  /**
   * **MUST-RUN mutation MW2 (the hook half).** A server that computes no embeddings is never
   * asked. Not "asked and ignored": the request itself is what must not happen, because
   * `GET /search` on such a server is a round trip for a list the screen will not draw.
   * Mutation: drop `enabled` from `useSmartSearch` -> `calls` is 1.
   */
  it('asks nothing when the server does not search by meaning', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/search`, () => {
        calls += 1
        return HttpResponse.json(searchResults())
      }),
    )
    const { result } = renderHook(() => useSmartSearch(inventory.id, 'drill', false), { wrapper })
    await new Promise((r) => setTimeout(r, 20))
    expect(calls).toBe(0)
    expect(result.current.data).toBeUndefined()
  })

  /** And it sends the term and a bounded limit when it is on. */
  it('sends the term and a limit of 20', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/search`, ({ request }) => {
        urls.push(new URL(request.url).search)
        return HttpResponse.json(searchResults())
      }),
    )
    const { result } = renderHook(() => useSmartSearch(inventory.id, 'a hole maker', true), {
      wrapper,
    })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    // openapi-fetch percent-encodes a space rather than using `+`; either is a legal query
    // encoding, and what matters is that the whole term survives it.
    expect(urls[0]).toContain('q=a%20hole%20maker')
    expect(urls[0]).toContain('limit=20')
  })
})

describe('useFindByPhoto', () => {
  /**
   * The call, and the one thing about it that is not obvious: it is a MUTATION and not a query.
   * A find spends money, so it must never be retried, refetched on focus, or replayed from a
   * cache when the component remounts -- all three of which a query does by default, and each
   * of which would be somebody's AI action.
   * Mutation: declare it with `useQuery` -> `calls` is 1 before anything was asked for, and
   * reaches 2 on the remount assertion.
   */
  it('spends nothing until it is asked to, and nothing twice', async () => {
    let calls = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/find`, () => {
        calls += 1
        return HttpResponse.json(findAnswer({ candidates: [findCandidate()] }))
      }),
    )
    const { result, rerender, unmount } = renderHook(() => useFindByPhoto(inventory.id), {
      wrapper,
    })
    expect(calls).toBe(0)
    act(() => {
      result.current.mutate(PHOTO)
    })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(calls).toBe(1)
    rerender()
    unmount()
    renderHook(() => useFindByPhoto(inventory.id), { wrapper })
    expect(calls).toBe(1)
  })

  /**
   * The body is `{ image }` and nothing else -- the same `ImageWrite` a draft and an item POST
   * send, unaltered, because the provider has to see the photograph the person is looking at.
   * Mutation: post to `ai/draft` -> no request reaches this handler and the `toEqual` fails.
   */
  it('posts the photo unchanged and answers the find', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/find`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(
          findAnswer({ sure: true, candidates: [findCandidate({ name: 'Bohrmaschine' })] }),
        )
      }),
    )
    const { result } = renderHook(() => useFindByPhoto(inventory.id), { wrapper })
    act(() => {
      result.current.mutate(PHOTO)
    })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(bodies).toEqual([{ image: PHOTO }])
    expect(result.current.data?.candidates[0]?.name).toBe('Bohrmaschine')
    expect(result.current.data?.sure).toBe(true)
  })

  /**
   * A find spends an AI action, so the counter beside it is re-read after every one --
   * including a failure the server may still have charged for (`find_money`: one `ai_usage` row
   * per call, whatever came back).
   * Mutation: move the invalidation from `onSettled` to `onSuccess` -> `counts` stays 1.
   */
  it('re-reads the allowance after a find, successful or not', async () => {
    let counts = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        counts += 1
        return HttpResponse.json(myAi({ access: 'taste', taste_remaining: 3 }))
      }),
      http.post(`${base}/inventories/:inv/ai/find`, () =>
        HttpResponse.json(
          {
            error: {
              code: 'bad_gateway',
              message: 'the provider did not answer',
              details: { reason: 'ai_provider' },
              request_id: 'req-test',
            },
          },
          { status: 502 },
        ),
      ),
    )
    const { result } = renderHook(
      () => ({ mine: useMyAi(true, inventory.id), find: useFindByPhoto(inventory.id) }),
      { wrapper },
    )
    await waitFor(() => expect(result.current.mine.isSuccess).toBe(true))
    expect(counts).toBe(1)
    act(() => {
      result.current.find.mutate(PHOTO)
    })
    await waitFor(() => expect(result.current.find.isError).toBe(true))
    await waitFor(() => expect(counts).toBe(2))
  })
})

describe('useReadReceipt', () => {
  /**
   * One read is one POST with the source as given; the allowance is re-read after it, answered
   * or not. Mutation: drop `onSettled` -> the second `/me/ai` read never happens.
   */
  it('posts the source once and re-reads the allowance', async () => {
    const bodies: unknown[] = []
    let allowanceReads = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/receipt`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(receiptAnswer())
      }),
      http.get(`${base}/me/ai`, () => {
        allowanceReads += 1
        return HttpResponse.json(myAi())
      }),
    )
    const { result } = renderHook(
      () => ({ r: useReadReceipt(inventory.id), mine: useMyAi(true) }),
      { wrapper },
    )
    await waitFor(() => expect(allowanceReads).toBe(1))
    act(() => result.current.r.read.mutate({ source: { kind: 'text', text: 'Summe 12,00' } }))
    await waitFor(() => expect(result.current.r.read.isSuccess).toBe(true))
    expect(bodies).toEqual([{ source: { kind: 'text', text: 'Summe 12,00' } }])
    await waitFor(() => expect(allowanceReads).toBe(2))
  })

  /** **Back** while reading: the request is aborted and the mutation fails, never succeeds. */
  it('abort stops the request', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/ai/receipt`, async () => {
        await new Promise((r) => setTimeout(r, 2000))
        return HttpResponse.json(receiptAnswer())
      }),
    )
    const { result } = renderHook(() => useReadReceipt(inventory.id), { wrapper })
    act(() => result.current.read.mutate({ source: { kind: 'text', text: 'x' } }))
    await waitFor(() => expect(result.current.read.isPending).toBe(true))
    act(() => result.current.abort())
    await waitFor(() => expect(result.current.read.isError).toBe(true))
  })
})
