# Task 5: Item list — tree navigation, search, keyset pagination

**Operation 12:** `list_items`.

One endpoint, four query parameters, and the three ways people actually look for things: walk the
tree, search, or scroll. Everything about this screen is in the URL, so a filtered view three
levels down is a bookmark that restores exactly.

**Files:**
- Create: `ui/web/src/lib/useInfiniteItems.ts`, `useDebounced.ts`
- Create: `ui/web/src/components/Breadcrumbs.tsx`, `ItemCard.tsx`, `SearchBox.tsx` (global classes in `src/styles/reset.css`, as tasks 1-4 established — there are no `.module.css` files in this codebase, and steps 5 and 6 below already use bare class names)
- Create: `ui/web/src/routes/items/ListPage.tsx`
- Create: `ui/web/src/lib/useInfiniteItems.test.tsx`, `src/routes/items/ListPage.test.tsx`
- Modify: `ui/web/src/router.tsx` (the `/inv/$inv/items` route and its typed search), `test/handlers.ts`, `test/fixtures.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 4): `api`, `unwrap`, `toApiError`, `ApiError`, `qk`, `useInventory`, `ErrorBanner`, `EmptyState`; `ItemDto`, `ItemDetail`, `ItemsPage`, `PathEntry` from `types.ts`. (`AppShell` is the layout route's component, composed by `inventoryRoute`, not by any page here; the query shape goes through `api.GET`'s generated `params.query`, never through the `ListItemsQuery` alias.)
- Produces:
  ```ts
  // lib/useDebounced.ts
  export function useDebounced<T>(value: T, ms?: number): T

  // lib/useInfiniteItems.ts
  export const PAGE_SIZE = 100
  export interface InfiniteItems {
    items: ItemDto[]
    hasNextPage: boolean
    isFetchingNextPage: boolean
    fetchNextPage: () => void
    status: 'pending' | 'error' | 'success'
    error: ApiError | null
    refetch: () => void
  }
  export function useInfiniteItems(inv: string, parent: string | undefined, q: string): InfiniteItems

  // components
  export function Breadcrumbs(p: { inv: string; path: PathEntry[]; currentName?: string }): JSX.Element
  export function ItemCard(p: { inv: string; item: ItemDto }): JSX.Element
  export function SearchBox(p: { value: string; onChange: (v: string) => void; label?: string }): JSX.Element

  // routes/items/ListPage.tsx
  export type SortKey = 'server' | 'name' | 'quantity' | 'updated'
  export interface ItemsSearch { parent?: string; q?: string; sort?: SortKey }
  export function ListPage(): JSX.Element
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-05-item-list -b ui-05-item-list origin/main
cd .claude/worktrees/ui-05-item-list/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Fixtures and a paging handler**

Add to `ui/web/test/fixtures.ts`:

```ts
import type { ItemDto, ItemsPage } from '@/api/types'

export function item(n: number, over: Partial<ItemDto> = {}): ItemDto {
  const id = `33333333-3333-7333-8333-${String(n).padStart(12, '0')}`
  return {
    id,
    inventory_id: inventory.id,
    name: `Item ${n}`,
    description: '',
    quantity: 1,
    tags: [],
    properties: {},
    child_count: 0,
    parent_id: null,
    image: null,
    created_at: '2026-01-01T00:00:00Z',
    updated_at: '2026-01-01T00:00:00Z',
    ...over,
  }
}

/** The API's keyset: ascending by id, `next_cursor` is the last id of the page. */
export function page(all: ItemDto[], cursor: string | null, limit: number): ItemsPage {
  const from = cursor === null ? 0 : all.findIndex((i) => i.id === cursor) + 1
  const slice = all.slice(from, from + limit)
  const last = slice.at(-1)
  const more = from + limit < all.length
  return { items: slice, next_cursor: more && last !== undefined ? last.id : null }
}
```

Add to `ui/web/test/handlers.ts`:

```ts
import { item, page } from './fixtures'

export const manyItems = Array.from({ length: 250 }, (_, i) => item(i))

// appended to `handlers`
  http.get(`${base}/inventories/:inv/items`, ({ request }) => {
    const url = new URL(request.url)
    const q = url.searchParams.get('q')
    const parent = url.searchParams.get('parent')
    const limit = Number(url.searchParams.get('limit') ?? '100')
    let all = manyItems
    if (parent === 'root') all = all.filter((i) => i.parent_id === null)
    else if (parent !== null) all = all.filter((i) => i.parent_id === parent)
    if (q !== null && q !== '') {
      const needle = q.toLowerCase()
      all = all.filter(
        (i) => i.name.toLowerCase().includes(needle) || i.description.toLowerCase().includes(needle),
      )
    }
    return HttpResponse.json(page(all, url.searchParams.get('cursor'), limit))
  }),
  http.get(`${base}/inventories/:inv/items/:id`, ({ params }) => {
    const found = manyItems.find((i) => i.id === params.id)
    return found === undefined
      ? HttpResponse.json(
          { error: { code: 'not_found', message: 'no such item', details: { resource: 'item' }, request_id: 'r' } },
          { status: 404 },
        )
      : HttpResponse.json({ ...found, path: [] })
  }),
```

- [ ] **Step 3: Failing tests**

Create `ui/web/src/lib/useInfiniteItems.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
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

  it('follows next_cursor and concatenates without duplicating the boundary item', async () => {
    const { result } = renderHook(() => useInfiniteItems(inv, undefined, ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(result.current.items).toHaveLength(PAGE_SIZE)
    expect(result.current.hasNextPage).toBe(true)

    result.current.fetchNextPage()
    await waitFor(() => expect(result.current.items).toHaveLength(PAGE_SIZE * 2))

    result.current.fetchNextPage()
    await waitFor(() => expect(result.current.items).toHaveLength(250))
    expect(result.current.hasNextPage).toBe(false)
    // The cursor is the last id of the previous page and the API returns items *after* it.
    const ids = result.current.items.map((i) => i.id)
    expect(new Set(ids).size).toBe(ids.length)
  })

  it('stops when next_cursor is null even if the page was full', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: Array.from({ length: PAGE_SIZE }, (_, i) => ({ ...manyItemStub(i) })), next_cursor: null }),
      ),
    )
    const { result } = renderHook(() => useInfiniteItems(inv, undefined, ''), { wrapper })
    await waitFor(() => expect(result.current.status).toBe('success'))
    expect(result.current.hasNextPage).toBe(false)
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
```

Create `ui/web/src/routes/items/ListPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InventoryContext, caps } from '@/api/roles'
import { ItemsView } from '@/routes/items/ListPage'
import { inventory } from '../../../test/fixtures'

/**
 * A router as well as the context and the QueryClient: `ItemsView` always composes
 * `Breadcrumbs`, which renders a `Link`, and a `Link` reads the router out of React context.
 * `router.load()` before `render` so the first match is resolved. Task 3's pattern, from
 * `src/auth/InvitePage.test.tsx`.
 */
async function wrap(node: ReactNode) {
  const rootRoute = createRootRoute()
  const router = createRouter({
    routeTree: rootRoute.addChildren([
      createRoute({ getParentRoute: () => rootRoute, path: '/', component: () => node }),
      createRoute({ getParentRoute: () => rootRoute, path: '/inv/$inv/items', component: () => null }),
    ]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  })
  await router.load()
  return render(
    <QueryClientProvider client={makeQueryClient()}>
      <InventoryContext.Provider value={{ inventory, caps: caps('owner') }}>
        <RouterProvider router={router} />
      </InventoryContext.Provider>
    </QueryClientProvider>,
  )
}

const noop = vi.fn()

describe('ItemsView', () => {
  it('renders the first page and a Load more control that is a real button', async () => {
    // An IntersectionObserver sentinel is unreachable without a pointer. The button is the
    // keyboard path and is always rendered beside it, never instead of it.
    await wrap(<ItemsView search={{ parent: 'root' }} onSearchChange={noop} />)
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /load more/i })).toBeEnabled()
  })

  it('loads the next page when Load more is pressed', async () => {
    await wrap(<ItemsView search={{}} onSearchChange={noop} />)
    await screen.findByText('Item 0')
    expect(screen.queryByText('Item 100')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /load more/i }))
    expect(await screen.findByText('Item 100')).toBeInTheDocument()
  })

  it('writes the search term into the URL rather than into state', async () => {
    // Everything on this screen is a bookmark. A term held in component state would be lost on
    // reload and invisible to a shared link.
    const onSearchChange = vi.fn()
    await wrap(<ItemsView search={{ parent: 'root' }} onSearchChange={onSearchChange} />)
    await screen.findByText('Item 0')
    await userEvent.type(screen.getByLabelText(/search/i), 'Item 4')
    await vi.waitFor(() => expect(onSearchChange).toHaveBeenCalled())
    expect(onSearchChange).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'Item 4' }))
  })

  it('says that sorting covers the loaded pages only', async () => {
    // The keyset orders by id and the API offers no sort key, so sorting more than what has
    // been fetched would be a lie. Say so rather than implying a full sort.
    await wrap(<ItemsView search={{}} onSearchChange={noop} />)
    await screen.findByText('Item 0')
    expect(screen.getByText(/loaded pages/i)).toBeInTheDocument()
  })

  it('sorts the loaded pages by name when asked', async () => {
    await wrap(<ItemsView search={{ sort: 'name' }} onSearchChange={noop} />)
    const list = await screen.findByRole('list', { name: /items/i })
    const names = within(list)
      .getAllByRole('link')
      .map((a) => a.textContent ?? '')
    expect(names).toEqual([...names].sort((a, b) => a.localeCompare(b)))
  })

  it('shows an empty state for a search that matches nothing', async () => {
    await wrap(<ItemsView search={{ q: 'zzzz-no-such-thing' }} onSearchChange={noop} />)
    expect(await screen.findByText(/nothing matches/i)).toBeInTheDocument()
  })

  it('shows the breadcrumb trail from the level item path', async () => {
    await wrap(<ItemsView search={{ parent: '33333333-3333-7333-8333-000000000005' }} onSearchChange={noop} />)
    expect(await screen.findByRole('navigation', { name: /breadcrumb/i })).toBeInTheDocument()
    expect(screen.getByText('Item 5')).toBeInTheDocument()
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -10
```

Expected: unresolved imports for `@/lib/useInfiniteItems` and `@/routes/items/ListPage`.

- [ ] **Step 4: `useDebounced` and `useInfiniteItems`**

```ts
// lib/useDebounced.ts
import { useEffect, useState } from 'react'

/** The search box types a request per keystroke without this. 250 ms is one word's worth. */
export function useDebounced<T>(value: T, ms = 250): T {
  const [settled, setSettled] = useState(value)
  useEffect(() => {
    const id = window.setTimeout(() => setSettled(value), ms)
    return () => window.clearTimeout(id)
  }, [value, ms])
  return settled
}
```

```ts
// lib/useInfiniteItems.ts
import { useInfiniteQuery } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { ItemDto, ItemsPage } from '@/api/types'

/** The API's default and a sensible grid page. Its maximum is 1000. */
export const PAGE_SIZE = 100

export interface InfiniteItems {
  items: ItemDto[]
  hasNextPage: boolean
  isFetchingNextPage: boolean
  fetchNextPage: () => void
  status: 'pending' | 'error' | 'success'
  error: ApiError | null
  refetch: () => void
}

/**
 * `parent` follows the API exactly (spec section 9):
 *   undefined -> the parameter is omitted, and the API returns every live item, flat
 *   'root'    -> items with no parent
 *   a uuid    -> that item's direct live children
 *
 * Pagination is keyset: `cursor` is the id of the last item of the previous page, and the page
 * carries `next_cursor` when more exist. There is no offset and no total.
 */
export function useInfiniteItems(
  inv: string,
  parent: string | undefined,
  q: string,
): InfiniteItems {
  const query = useInfiniteQuery<ItemsPage, ApiError, ItemsPage[], readonly unknown[], string | null>({
    queryKey: qk.items(inv, parent ?? '', q),
    initialPageParam: null,
    queryFn: ({ pageParam }) =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/items', {
          params: {
            path: { inv },
            query: {
              limit: PAGE_SIZE,
              // Omit, never send an empty value: `parent=` and `q=` are different requests
              // from an absent parameter, and the API validates both.
              ...(parent === undefined ? {} : { parent }),
              ...(q === '' ? {} : { q }),
              ...(pageParam === null ? {} : { cursor: pageParam }),
            },
          },
        }),
      ),
    // `next_cursor` null means the end, whatever the page length was. A full page with a null
    // cursor is the last page, and inferring "more" from the length would loop for ever.
    getNextPageParam: (last) => last.next_cursor ?? undefined,
    select: (d) => d.pages,
  })

  return {
    items: (query.data ?? []).flatMap((p) => p.items),
    hasNextPage: query.hasNextPage,
    isFetchingNextPage: query.isFetchingNextPage,
    fetchNextPage: () => {
      void query.fetchNextPage()
    },
    status: query.status,
    error: query.error === null ? null : toApiError(query.error),
    refetch: () => {
      void query.refetch()
    },
  }
}
```

- [ ] **Step 5: `Breadcrumbs`, `ItemCard`, `SearchBox`**

```tsx
// components/Breadcrumbs.tsx
import { Link } from '@tanstack/react-router'

import type { PathEntry } from '@/api/types'

/**
 * `path` comes from `GET /items/{id}`, which carries the full ancestor chain root-first. That
 * is what makes a deep link render a complete trail without walking parents one request at a
 * time — and it is the only reason the list screen fetches the level item at all.
 */
export function Breadcrumbs({
  inv,
  path,
  currentName,
}: {
  inv: string
  path: PathEntry[]
  currentName?: string
}) {
  return (
    <nav aria-label="Breadcrumb">
      <ol className="crumbs">
        <li>
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
            Top level
          </Link>
        </li>
        {path.map((p) => (
          <li key={p.id}>
            <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: p.id }}>
              {p.name}
            </Link>
          </li>
        ))}
        {currentName === undefined ? null : (
          <li aria-current="page">
            <span>{currentName}</span>
          </li>
        )}
      </ol>
    </nav>
  )
}
```

```tsx
// components/ItemCard.tsx
import { Link } from '@tanstack/react-router'

import type { ItemDto } from '@/api/types'

export function ItemCard({ inv, item }: { inv: string; item: ItemDto }) {
  return (
    <li className="card">
      {/* Task 7 replaces this block with <Photo>. Until then the box is reserved so the grid
          does not shift when photos arrive. */}
      <div className="thumb" aria-hidden="true" />
      {/* A plain anchor, like the "New item" control below: `/items/$id` is registered by
          task 6, and `Link`'s `to` is typed against the registered tree, so a `Link` to it
          fails `npm run typecheck` today. Task 6 turns both into typed `Link`s. */}
      <a href={`/inv/${inv}/items/${item.id}`}>{item.name}</a>
      <p className="muted">
        {item.quantity === 1 ? null : <span>{item.quantity}× </span>}
        {item.child_count === 0 ? null : (
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: item.id }}>
            {item.child_count} inside
          </Link>
        )}
      </p>
      {item.tags.length === 0 ? null : (
        <ul className="tagList">
          {item.tags.slice(0, 2).map((t) => (
            <li key={t}>
              <code>{t}</code>
            </li>
          ))}
          {item.tags.length > 2 ? <li className="muted">+{item.tags.length - 2}</li> : null}
        </ul>
      )}
    </li>
  )
}
```

```tsx
// components/SearchBox.tsx
export function SearchBox({
  value,
  onChange,
  label = 'Search this inventory',
}: {
  value: string
  onChange: (v: string) => void
  label?: string
}) {
  return (
    <>
      <label htmlFor="itemSearch">{label}</label>
      <input
        id="itemSearch"
        type="search"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder="name or description"
      />
    </>
  )
}
```

- [ ] **Step 6: `ListPage.tsx`**

The component is split in two: `ItemsView` takes its state as props and is what the tests render;
`ListPage` binds it to the router's typed search params. That split is what lets the tests exercise
every state without a router.

```tsx
import { useEffect, useRef, useState } from 'react'
import { useNavigate } from '@tanstack/react-router'

import { api, unwrap } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { useInventory } from '@/api/roles'
import type { ItemDetail, ItemDto } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemCard } from '@/components/ItemCard'
import { SearchBox } from '@/components/SearchBox'
import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'
// `itemsRoute` is declared in router.tsx (step 6). The cycle is safe because it is only
// dereferenced inside the component body, which runs after both modules have evaluated.
import { itemsRoute } from '@/router'
import { useQuery } from '@tanstack/react-query'

export type SortKey = 'server' | 'name' | 'quantity' | 'updated'

export interface ItemsSearch {
  /** 'root', an item uuid, or absent for the API's flat listing of every live item. */
  parent?: string
  q?: string
  sort?: SortKey
}

function sorted(items: ItemDto[], key: SortKey): ItemDto[] {
  if (key === 'server') return items
  const copy = [...items]
  switch (key) {
    case 'name':
      return copy.sort((a, b) => a.name.localeCompare(b.name))
    case 'quantity':
      return copy.sort((a, b) => b.quantity - a.quantity)
    case 'updated':
      return copy.sort((a, b) => b.updated_at.localeCompare(a.updated_at))
  }
}

export function ItemsView({
  search,
  onSearchChange,
}: {
  search: ItemsSearch
  onSearchChange: (next: ItemsSearch) => void
}) {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const [typed, setTyped] = useState(search.q ?? '')
  const debounced = useDebounced(typed)

  // The term lives in the URL; the input holds only what has been typed since the last settle.
  useEffect(() => {
    if (debounced !== (search.q ?? '')) {
      // `exactOptionalPropertyTypes` is on (tsconfig.json), so `q?: string` will not take
      // `undefined`: omit the key instead of writing it. Do not "simplify" this back.
      const { q: _dropQ, ...rest } = search
      onSearchChange(debounced === '' ? rest : { ...rest, q: debounced })
    }
  }, [debounced]) // eslint-disable-line react-hooks/exhaustive-deps

  const parent = search.parent
  const list = useInfiniteItems(inv, parent, search.q ?? '')

  // The level item, for the breadcrumb trail only. `root` and the flat listing have no trail.
  const level = useQuery<ItemDetail>({
    queryKey: qk.item(inv, parent ?? ''),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/items/{id}', { params: { path: { inv, id: parent as string } } }),
      ),
    enabled: parent !== undefined && parent !== 'root',
  })

  const sentinel = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const el = sentinel.current
    if (el === null || !list.hasNextPage) return
    const io = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) list.fetchNextPage()
      },
      { rootMargin: '400px' },
    )
    io.observe(el)
    return () => io.disconnect()
  }, [list.hasNextPage, list.fetchNextPage]) // eslint-disable-line react-hooks/exhaustive-deps

  const items = sorted(list.items, search.sort ?? 'server')

  return (
    <>
      <h1 tabIndex={-1}>{inventory.name}</h1>

      {parent !== undefined && parent !== 'root' && level.isSuccess ? (
        <Breadcrumbs inv={inv} path={level.data.path} currentName={level.data.name} />
      ) : (
        <Breadcrumbs inv={inv} path={[]} />
      )}

      <div className="listControls">
        <SearchBox value={typed} onChange={setTyped} />

        <fieldset>
          <legend>Show</legend>
          <label>
            <input
              type="radio"
              name="scope"
              checked={parent !== undefined}
              onChange={() => onSearchChange({ ...search, parent: 'root' })}
            />
            This level
          </label>
          <label>
            <input
              type="radio"
              name="scope"
              checked={parent === undefined}
              onChange={() => {
                const { parent: _dropParent, ...rest } = search
                onSearchChange(rest)
              }}
            />
            Everything
          </label>
        </fieldset>

        <label htmlFor="sort">Sort</label>
        <select
          id="sort"
          value={search.sort ?? 'server'}
          onChange={(e) => onSearchChange({ ...search, sort: e.target.value as SortKey })}
        >
          <option value="server">Oldest first (as stored)</option>
          <option value="name">Name</option>
          <option value="quantity">Quantity</option>
          <option value="updated">Recently changed</option>
        </select>
        {/* The API's keyset orders by id and offers no sort key (spec section 9), so anything
            other than 'server' can only reorder what has been fetched. Say so plainly rather
            than implying a full sort that is not happening. */}
        <p className="hint">Sorting applies to the loaded pages only.</p>

        {caps.write ? (
          <a
            href={`/inv/${inv}/items/new${parent === undefined || parent === 'root' ? '' : `?parent=${parent}`}`}
          >
            New item
          </a>
        ) : null}
      </div>

      <ErrorBanner error={list.error} onRetry={list.refetch} />

      {list.status === 'success' && items.length === 0 ? (
        <EmptyState
          title={search.q === undefined || search.q === '' ? 'Nothing here yet' : 'Nothing matches'}
          body={
            search.q === undefined || search.q === ''
              ? 'Add an item, or switch to Everything to see items filed elsewhere.'
              : `No item's name or description contains “${search.q}”.`
          }
        />
      ) : null}

      <ul className="cardGrid" aria-label="Items">
        {items.map((i) => (
          <ItemCard key={i.id} inv={inv} item={i} />
        ))}
      </ul>

      <div ref={sentinel} />
      {list.hasNextPage ? (
        <button type="button" onClick={list.fetchNextPage} disabled={list.isFetchingNextPage}>
          {list.isFetchingNextPage ? 'Loading…' : 'Load more'}
        </button>
      ) : (
        <p className="muted">
          {items.length} item{items.length === 1 ? '' : 's'} loaded. That is all of them.
        </p>
      )}
    </>
  )
}

export function ListPage() {
  const navigate = useNavigate()
  const search = itemsRoute.useSearch()
  return (
    <ItemsView
      search={search}
      onSearchChange={(next) => {
        // `replace`, so typing a search term does not fill the Back stack with one entry per
        // settled keystroke.
        void navigate({ to: '.', search: next, replace: true })
      }}
    />
  )
}
```

Add the route to `ui/web/src/router.tsx`:

```tsx
import { ListPage } from '@/routes/items/ListPage'
import type { ItemsSearch, SortKey } from '@/routes/items/ListPage'

const SORTS: SortKey[] = ['server', 'name', 'quantity', 'updated']

export const itemsRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/items',
  // Typed and validated, so a hand-edited URL cannot put an arbitrary string into a query the
  // API answers 400 for, and so every screen state is a bookmark.
  validateSearch: (search: Record<string, unknown>): ItemsSearch => ({
    ...(typeof search.parent === 'string' && search.parent !== ''
      ? { parent: search.parent }
      : {}),
    ...(typeof search.q === 'string' && search.q !== '' ? { q: search.q } : {}),
    ...(typeof search.sort === 'string' && (SORTS as string[]).includes(search.sort)
      ? { sort: search.sort as SortKey }
      : {}),
  }),
  component: ListPage,
})
```

and add `itemsRoute` to `inventoryRoute.addChildren([...])`.

Add to `ui/web/src/styles/reset.css`:

```css
.cardGrid { list-style: none; margin: 0; padding: 0;
            display: grid; gap: var(--gap);
            grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)) }
@media (min-width: 40rem) { .cardGrid { grid-template-columns: repeat(auto-fill, minmax(180px, 1fr)) } }
.card { background: var(--surface); border: 1px solid var(--line);
        border-radius: var(--radius); padding: 0.5rem; display: grid; gap: 0.25rem }
/* Reserved before any image arrives, so the grid does not shift as photos load. */
.thumb { aspect-ratio: 1; max-width: 100%; background: color-mix(in srgb, var(--line) 50%, transparent);
         border-radius: var(--radius) }
.tagList { list-style: none; display: flex; flex-wrap: wrap; gap: 0.25rem; margin: 0; padding: 0 }
.crumbs { list-style: none; display: flex; flex-wrap: wrap; gap: 0.5rem; margin: 0; padding: 0 }
.crumbs li + li::before { content: "/"; margin-inline-end: 0.5rem; color: var(--muted) }
.listControls { display: flex; flex-wrap: wrap; gap: var(--gap); align-items: end;
                margin-block: var(--gap) }
.muted { color: var(--muted) }
```

- [ ] **Step 7: Green, lint, commit**

`IntersectionObserver` does not exist in jsdom; add a stub to `ui/web/test/setup.ts` rather than
mocking it per test, so the real code path runs unchanged. First widen that file's existing
vitest import to `import { afterAll, afterEach, beforeAll, vi } from 'vitest'` — `vi` is not in
scope there today, and `tsconfig.json` sets `"types": ["vite/client"]` with `include` covering
`test`, so `npm run typecheck` reports `Cannot find name 'vi'` even though `globals: true` makes
it work at runtime. (`restoreMocks: true` does not undo `stubGlobal`, so a module-scope stub
survives the whole run.)

```ts
// jsdom has no IntersectionObserver. A stub that never fires is exactly right: the tests drive
// pagination through the Load more button, which is the keyboard path and the one that matters.
class NoopObserver implements IntersectionObserver {
  readonly root = null
  readonly rootMargin = ''
  readonly thresholds: readonly number[] = []
  disconnect() {}
  observe() {}
  unobserve() {}
  takeRecords(): IntersectionObserverEntry[] {
    return []
  }
}
vi.stubGlobal('IntersectionObserver', NoopObserver)
```

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): item list with tree navigation, search and keyset pagination"
```

- [ ] **Step 8: Gate — 200+ items on staging**

Seed an inventory past two page boundaries, three levels deep:

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…
INV="$(curl -sS -X POST "$API/inventories" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"name":"web-task5"}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"

mk() { # name [parent]
  local body
  if [ -n "${2:-}" ]; then body="$(printf '{"name":"%s","parent_id":"%s"}' "$1" "$2")"
  else body="$(printf '{"name":"%s"}' "$1")"; fi
  curl -sS -X POST "$API/inventories/$INV/items" -H "authorization: Bearer $TOKEN" \
    -H 'content-type: application/json' -d "$body" \
    | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])'
}

SHELF="$(mk 'Shelf A')"
BOX="$(mk 'Box 1' "$SHELF")"
BAG="$(mk 'Bag i' "$BOX")"
for n in $(seq 1 210); do mk "widget $n" "$BAG" >/dev/null; done
echo "https://staging.ui.taldro.com/inv/$INV/items?parent=$BAG"
```

In the browser:

1. Open `/inv/$INV/items` — "Top level" shows Shelf A with "1 inside".
2. Click through Shelf A → Box 1 → Bag i. The breadcrumb reads
   *Top level / Shelf A / Box 1 / Bag i* and every crumb navigates.
3. **Copy the URL, open it in a new tab.** The same level, the same trail, no click-through — this
   is what "every state is a bookmarkable URL" means and it is the point of the task.
4. Scroll to the bottom. Devtools → Network shows a second request carrying
   `cursor=<last id of page 1>` and then a third; after the third the footer reads
   "210 items loaded. That is all of them." and no further request is made.
5. Press **Load more** with the keyboard instead of scrolling (Tab to it, Enter). It works, which
   is the reason it exists.
6. Type `widget 15` in the search box. The URL gains `?q=widget+15`, exactly one request is sent
   after the typing settles (not one per keystroke), and the results are `widget 15`, `widget 150`
   … `widget 159`.
7. Clear the search box first (the URL loses `?q=`), then switch **Show** to *Everything*: the
   request has no `parent` parameter at all (check the network panel) and Shelf A, Box 1 and
   Bag i appear alongside the widgets. Leaving `widget 15` in the box would filter them out.
8. Switch sort to *Name*: the loaded items reorder and the line "Sorting applies to the loaded
   pages only." is visible. With only page 1 loaded, confirm that `widget 97` is present and
   `widget 200` is not — the honest behaviour the label describes. Flat, page 1 is the three
   containers plus `widget 1`–`widget 97`, because the API orders ascending by id, which is
   creation order (API spec section 9), and the default limit is 100.
9. Reload on a URL carrying all three of `parent`, `q` and `sort`. Everything restores.

Clean up:

```bash
curl -sS -X DELETE "$API/inventories/$INV" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```

Expected `204`. Paste steps 1–9 into the PR.

## Plan defects found

1. **`parent` absent and `parent=root` are different requests, and neither is `parent=""`.** API
   spec section 9: absent returns every live item flat, `root` returns items with no parent. The
   query builder therefore *omits* the key rather than sending an empty value, and
   `useInfiniteItems`'s second parameter is `string | undefined` rather than a string with `''` as
   a sentinel. The same applies to `q`.
2. **`next_cursor: null` is the only end condition.** Inferring "more pages" from a full page
   would loop for ever on an inventory whose item count is an exact multiple of the page size —
   the API answers a full page with a null cursor in exactly that case. `getNextPageParam` reads
   the cursor and nothing else.
3. **The sort control cannot be honest and complete at the same time.** The keyset orders by id
   (UUID v7, so creation order) and the API has no sort parameter, so any client sort covers the
   loaded pages only. This plan renders the label rather than hiding the limitation, and the test
   asserts the label is present — because the tempting fix (sorting silently) produces a list that
   is wrong in a way no one notices until an item is missing from the top.
4. **The breadcrumb needs `GET /items/{id}`, which is a second request per level.** `ItemsPage`
   carries no ancestor information, and only `ItemDetail` has `path`. That request is skipped
   entirely for `root` and for the flat listing, where there is no trail, so the common cases pay
   nothing.
