import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { useAi, useMailEnabled, useRegistrationMode, useServerInfo } from '@/api/useServerInfo'

import { envelope, serverInfo, serverWithAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useServerInfo', () => {
  it('reads the public settings out of GET /server', async () => {
    server.use(
      http.get(`${base}/server`, () =>
        HttpResponse.json(serverInfo({ registration: 'invite', email: true })),
      ),
    )
    const { result } = renderHook(() => useServerInfo(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual({
      version: '0.0.0-test',
      registration: 'invite',
      email: true,
      ai: {
        drafts: false,
        find: false,
        ask: false,
        smart_search: false,
        generic: false,
        actions: false,
      },
      demo: null,
      legal: {
        privacy_url: 'https://taldro.com/privacy',
        ai_privacy_url: 'https://taldro.com/privacy#en-9',
        support_email: null,
      },
    })
  })
})

describe('useMailEnabled', () => {
  /**
   * The rule the whole feature rests on: a mail control is invisible unless the server says it
   * sends mail. The first paint of the sign-in page, the account page and the shell all happen
   * BEFORE this query has answered, so the loading answer has to be "no mail" -- anything else
   * flashes a "Forgot password?" onto a server that cannot honour it.
   * Mutation: `return useServerInfo().data?.email !== false` -> the first assertion, taken while
   * the query is still in flight, fails on `expect(result.current).toBe(false)`.
   */
  it('says there is no mail until the server says there is', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: true }))))
    const { result } = renderHook(() => useMailEnabled(), { wrapper })
    expect(result.current).toBe(false)
    await waitFor(() => expect(result.current).toBe(true))
  })

  it('says there is no mail when the capability request fails', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.error()))
    const { result } = renderHook(() => useMailEnabled(), { wrapper })
    // Long enough for the one retry to have happened and failed.
    await waitFor(() => expect(result.current).toBe(false), { timeout: 5000 })
  })
})

describe('useRegistrationMode', () => {
  /**
   * `null` is a third state, not a default. `open` while it is unknown would print "leave this
   * empty" on an invite-only server; `invite` would tell the very first person on an empty
   * instance that they need a code nobody can issue.
   * Mutation: `?? 'open'` -> `expect(result.current).toBeNull()` fails.
   */
  it('is null until the server has answered', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    const { result } = renderHook(() => useRegistrationMode(), { wrapper })
    expect(result.current).toBeNull()
    await waitFor(() => expect(result.current).toBe('invite'))
  })
})

describe('useAi', () => {
  it('reads the ai object out of GET /server', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))
    const { result } = renderHook(() => useServerInfo(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    // `find` rides with `drafts` on the fixture, as it does on the API: both mean "a provider
    // is configured" (#342). A test about a server that gates them apart says so with
    // `serverWithAi({ find: false })`.
    expect(result.current.data?.ai).toEqual({
      drafts: true,
      find: true,
      ask: false,
      smart_search: false,
      generic: false,
      actions: false,
    })
  })

  /**
   * The rule the whole slice rests on: AI is invisible unless the server says it exists. The
   * first paint of every screen happens BEFORE this query has answered, so the loading answer
   * has to be "no AI" -- anything else flashes an AI control onto a server that has none.
   * Mutation: make `useAi` answer `{ drafts: true, ask: false, generic: false }` while loading
   * -> the first assertion, taken while the query is still in flight, fails.
   */
  it('says there is no AI until the server says there is', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))
    const { result } = renderHook(() => useAi(), { wrapper })
    expect(result.current).toEqual({
      drafts: false,
      find: false,
      ask: false,
      smart_search: false,
      generic: false,
      actions: false,
    })
    await waitFor(() => expect(result.current.drafts).toBe(true))
  })

  /**
   * And a server that cannot be asked is a server with no AI, not a server with an unknown
   * amount of it. `GET /server` is anonymous, so a failure here is an ingress or a network, and
   * neither is a reason to draw a button whose request cannot succeed either.
   */
  it('says there is no AI when the server cannot be asked', async () => {
    server.use(
      http.get(`${base}/server`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    const { result } = renderHook(() => useAi(), { wrapper })
    await waitFor(() => expect(result.current.drafts).toBe(false), { timeout: 10_000 })
    expect(result.current).toEqual({
      drafts: false,
      find: false,
      ask: false,
      smart_search: false,
      generic: false,
      actions: false,
    })
  }, 15_000)
})
