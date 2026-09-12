import { QueryClientProvider } from '@tanstack/react-query'
import { act, renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { PAGE_SIZE, useInfiniteItems } from '@/lib/useInfiniteItems'
import { envelope, inventory } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

const inv = inventory.id

describe('useInfiniteItems', () => {
  it('asks for limit and no cursor on the first page', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ items: [], next_cursor: null })
      }),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, 'root', ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    const u = new URL(urls[0]!)
    expect(u.searchParams.get('limit')).toBe(String(PAGE_SIZE))
    expect(u.searchParams.get('cursor')).toBeNull()
    expect(u.searchParams.get('parent')).toBe('root')
  })

  it('omits parent entirely when it is undefined, which is the API flat listing', async () => {
    // `parent` absent means "every live item, flat" (API spec section 9). Sending `parent=`
    // or `parent=all` would be a different, wrong request.
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ items: [], next_cursor: null })
      }),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, undefined, ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(new URL(urls[0]!).searchParams.has('parent')).toBe(false)
  })

  it('omits q entirely when it is empty', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ items: [], next_cursor: null })
      }),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, 'root', ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(new URL(urls[0]!).searchParams.has('q')).toBe(false)
  })

  it('follows next_cursor and concatenates without duplicating the boundary item', async () => {
    const { result } = renderHook(() => useInfiniteItems(inv, undefined, ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(result.current.items).toHaveLength(PAGE_SIZE)
    expect(result.current.hasNextPage).toBe(true)

    act(() => {
      result.current.fetchNextPage()
    })
    await waitFor(() => expect(result.current.items).toHaveLength(PAGE_SIZE * 2))

    act(() => {
      result.current.fetchNextPage()
    })
    await waitFor(() => expect(result.current.items).toHaveLength(250))
    expect(result.current.hasNextPage).toBe(false)
    // The cursor is the last id of the previous page and the API returns items *after* it.
    const ids = result.current.items.map((i) => i.id)
    expect(new Set(ids).size).toBe(ids.length)
  })

  it('stops when next_cursor is null even if the page was full', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({
          items: Array.from({ length: PAGE_SIZE }, (_, i) => manyItemStub(i)),
          next_cursor: null,
        }),
      ),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, undefined, ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(result.current.hasNextPage).toBe(false)
  })

  it('hands back the same fetchNextPage on every render', async () => {
    // The list screen's IntersectionObserver effect depends on this function. A fresh closure
    // per render rebuilds the observer per render, and a new observer reports an in-view target
    // at once -- so the page is asked for twice. See the comment on the callbacks.
    const { result, rerender } = renderHook(() => useInfiniteItems(inv, 'root', ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    const fetchNextPage = result.current.fetchNextPage
    const refetch = result.current.refetch
    rerender()
    expect(result.current.fetchNextPage).toBe(fetchNextPage)
    expect(result.current.refetch).toBe(refetch)
  })

  it('surfaces an ApiError rather than throwing', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('not_found', 'no such inventory', { resource: 'inventory' }), {
          status: 404,
        }),
      ),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, 'root', ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('error'))
    expect(result.current.error?.code).toBe('not_found')
  })
})

function manyItemStub(n: number) {
  return {
    id: `44444444-4444-7444-8444-${String(n).padStart(12, '0')}`,
    inventory_id: inv,
    name: `Full ${n}`,
    description: '',
    quantity: 1,
    tags: [],
    properties: {},
    child_count: 0,
    parent_id: null,
    image: null,
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-01-01T00:00:00Z',
  }
}
