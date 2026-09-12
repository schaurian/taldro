import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { defaultTokenName, useSession } from '@/auth/useSession'
import { envelope, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useSession', () => {
  it('resolves to the user when GET /me answers 200', async () => {
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual(user)
  })

  it('resolves to null on a 401 rather than erroring', async () => {
    // A 401 is the only way the SPA learns it is signed out. There is no /session endpoint, and
    // an error state here would render a banner on the sign-in page.
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
      ),
    )
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toBeNull()
  })

  it('surfaces a real failure as an error', async () => {
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    const { result } = renderHook(() => useSession(), { wrapper })
    await waitFor(() => expect(result.current.isError).toBe(true), { timeout: 10_000 })
    expect(result.current.error?.code).toBe('internal')
  }, 15_000)
})

describe('defaultTokenName', () => {
  it('names the browser and platform', () => {
    const n = defaultTokenName(
      'Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0',
    )
    expect(n).toBe('Firefox on Linux')
  })

  it('never returns an empty name and never exceeds 100 characters', () => {
    // The API bounds token_name at 1..=100 and 422s outside it, so this can never be empty.
    expect(defaultTokenName('')).not.toBe('')
    expect(defaultTokenName('x'.repeat(500)).length).toBeLessThanOrEqual(100)
  })
})
