import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient, signInHref } from './client'
import { ApiError } from './errors'
import { qk } from './queryKeys'

/**
 * A session the API ended (30 days after sign-in, security audit L4) must send a signed-in reader
 * to sign in, not leave every screen showing errors behind a cached `/me`.
 *
 * Mutation: drop the `queryCache` / `mutationCache` `onError` from `makeQueryClient` -> `lost` is
 * never called and `/me` keeps the user.
 */
const unauthorized = () => new ApiError({ status: 401, code: 'unauthorized', message: 'no' })
const notFound = () => new ApiError({ status: 404, code: 'not_found', message: 'gone' })

describe('makeQueryClient on a lost session', () => {
  it('signs a reader out when a query answers 401', async () => {
    const lost = vi.fn()
    const qc = makeQueryClient(lost)
    qc.setQueryData(qk.me(), { id: 'u1' })
    await expect(
      qc.fetchQuery({
        queryKey: ['x'],
        queryFn: () => Promise.reject(unauthorized()),
        retry: false,
      }),
    ).rejects.toThrow()
    expect(lost).toHaveBeenCalledOnce()
    expect(qc.getQueryData(qk.me())).toBeNull()
  })

  it('signs a reader out when a mutation answers 401', async () => {
    const lost = vi.fn()
    const qc = makeQueryClient(lost)
    qc.setQueryData(qk.me(), { id: 'u1' })
    const m = qc.getMutationCache().build(qc, { mutationFn: () => Promise.reject(unauthorized()) })
    await expect(m.execute(undefined)).rejects.toThrow()
    expect(lost).toHaveBeenCalledOnce()
  })

  it('leaves other errors, and a reader who is not signed in, alone', async () => {
    const lost = vi.fn()
    const qc = makeQueryClient(lost)
    qc.setQueryData(qk.me(), { id: 'u1' })
    await expect(
      qc.fetchQuery({ queryKey: ['a'], queryFn: () => Promise.reject(notFound()), retry: false }),
    ).rejects.toThrow()
    qc.setQueryData(qk.me(), null)
    await expect(
      qc.fetchQuery({
        queryKey: ['b'],
        queryFn: () => Promise.reject(unauthorized()),
        retry: false,
      }),
    ).rejects.toThrow()
    expect(lost).not.toHaveBeenCalled()
  })
})

describe('where a lost session goes', () => {
  const here = { pathname: '/inv/i/items', search: '?parent=root', hash: '' }

  it('is the sign-in page with ?next= off demo', () => {
    const qc = makeQueryClient(vi.fn())
    qc.setQueryData(qk.server(), { demo: null })
    expect(signInHref(qc, here)).toBe(
      `/signin?next=${encodeURIComponent('/inv/i/items?parent=root')}`,
    )
  })

  it('is the ended screen on a demo instance', () => {
    const qc = makeQueryClient(vi.fn())
    qc.setQueryData(qk.server(), { demo: { guest_minutes: 30, ai_actions: 3 } })
    expect(signInHref(qc, here)).toBe('/signin?ended=1')
  })

  it('hands the client to the handler, so it can read the cached server', async () => {
    const lost = vi.fn()
    const qc = makeQueryClient(lost)
    qc.setQueryData(qk.me(), { id: 'u1' })
    await expect(
      qc.fetchQuery({
        queryKey: ['y'],
        queryFn: () => Promise.reject(unauthorized()),
        retry: false,
      }),
    ).rejects.toThrow()
    expect(lost).toHaveBeenCalledWith(qc)
  })
})
