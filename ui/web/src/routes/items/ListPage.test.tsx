import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import { ItemsView } from '@/routes/items/ListPage'
import type { ItemsSearch, SortKey } from '@/routes/items/ListPage'
import { envelope, inventory, item, page } from '../../../test/fixtures'
import { base, manyItems } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/**
 * `ItemsView` takes its state as props, so every state on this screen is reachable without a
 * router -- but it always composes `Breadcrumbs`, which renders a `Link`, and a `Link` reads the
 * router out of React context. `renderWithRouter` is the project's helper for exactly that; the
 * inventory scope goes inside the node it mounts, because context flows down.
 */
function view(search: ItemsSearch, onSearchChange: (next: ItemsSearch) => void = noop) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory, caps: caps('owner') }}>
      <ItemsView search={search} onSearchChange={onSearchChange} />
    </InventoryContext.Provider>,
  )
}

const noop = vi.fn()

/**
 * The screen with its search state held above it, and a control that replaces that state the way
 * a navigation does — a breadcrumb, or the shell's Items link, both of which pass a whole new
 * search object rather than editing the current one. `ItemsView` takes `search` as a prop, so
 * this is the faithful shape; `rerender` is not, because `renderWithRouter` mounts the node
 * inside a stub route whose component closes over it.
 */
function Navigable({
  from,
  to,
  onChange,
}: {
  from: ItemsSearch
  to: ItemsSearch
  onChange: (next: ItemsSearch) => void
}) {
  const [search, setSearch] = useState<ItemsSearch>(from)
  const apply = (next: ItemsSearch) => {
    onChange(next)
    setSearch(next)
  }
  return (
    <InventoryContext.Provider value={{ inventory, caps: caps('owner') }}>
      <button type="button" onClick={() => apply(to)}>
        Navigate
      </button>
      <ItemsView search={search} onSearchChange={apply} />
    </InventoryContext.Provider>
  )
}

describe('ItemsView', () => {
  it('renders the first page and a Load more control that is a real button', async () => {
    // An IntersectionObserver sentinel is unreachable without a pointer. The button is the
    // keyboard path and is always rendered beside it, never instead of it.
    await view({ parent: 'root' })
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /load more/i })).toBeEnabled()
  })

  it('loads the next page when Load more is pressed', async () => {
    await view({})
    await screen.findByText('Item 0')
    expect(screen.queryByText('Item 100')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /load more/i }))
    expect(await screen.findByText('Item 100')).toBeInTheDocument()
  })

  it('writes the search term into the URL rather than into state', async () => {
    // Everything on this screen is a bookmark. A term held in component state would be lost on
    // reload and invisible to a shared link.
    const onSearchChange = vi.fn()
    await view({ parent: 'root' }, onSearchChange)
    await screen.findByText('Item 0')
    // One change event rather than six keystrokes. What is under test is where a settled term
    // goes, not anything per-keystroke, and every keystroke re-renders a hundred-tile grid --
    // six of them put this test within a rerun of vitest's 5 s default on a loaded runner.
    fireEvent.change(screen.getByLabelText(/search/i), { target: { value: 'Item 4' } })
    // `waitFor` from testing-library, not `vi.waitFor`: the debounce settles on a timer rather
    // than on an event, and only this one wraps the polling in `act` -- otherwise the state
    // update it is waiting for lands outside one and React says so on stderr.
    await waitFor(() => expect(onSearchChange).toHaveBeenCalled())
    expect(onSearchChange).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'Item 4' }))
  })

  it('says that sorting covers the loaded pages only', async () => {
    // The keyset orders by id and the API offers no sort key, so sorting more than what has
    // been fetched would be a lie. Say so rather than implying a full sort.
    await view({})
    await screen.findByText('Item 0')
    expect(screen.getByText(/loaded pages/i)).toBeInTheDocument()
  })

  it('sorts the loaded pages by name when asked', async () => {
    await view({ sort: 'name' })
    // The grid renders empty while the first page is in flight, so wait for a row rather than
    // for the list: `findByRole('list')` resolves against the empty `<ul>` immediately.
    await screen.findByText('Item 0')
    const list = screen.getByRole('list', { name: /items/i })
    const names = within(list)
      .getAllByRole('link')
      .map((a) => a.textContent ?? '')
    expect(names).toEqual([...names].sort((a, b) => a.localeCompare(b)))
  })

  /**
   * Four tiles with numbers out of order and one without, so that "sorted" is a claim the data
   * can refute: the fixture order is not the sorted order, and the unnumbered item is last only
   * if the comparator says so rather than by luck.
   */
  function numbered() {
    return [
      item(1, { name: 'Skis', number: '000-009' }),
      item(2, { name: 'Drill', number: '000-100' }),
      item(3, { name: 'Tent', number: null }),
      item(4, { name: 'Stove', number: '000-011' }),
    ]
  }

  it('shows the number on every tile that has one, and none on one that has not', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(page(numbered(), null, 100)),
      ),
    )
    await view({ parent: 'root' })

    expect(await screen.findByText('№ 000-009')).toBeInTheDocument()
    expect(screen.getByText('№ 000-100')).toBeInTheDocument()
    // The tile whose item has no number carries no line at all: four tiles, three numbers.
    expect(screen.getAllByText(/^№ /)).toHaveLength(3)
  })

  it('sorts by number, with the unnumbered item last', async () => {
    // Counter numbers are zero-padded, so text order IS numeric order -- `000-009` before
    // `000-011` before `000-100`, which a naive numeric parse of "000-100" would get wrong and
    // an unpadded sort would put `000-100` first. An item with no number is not "before
    // 000-000", so it goes to the end rather than to the top.
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(page(numbered(), null, 100)),
      ),
    )
    await view({ parent: 'root', sort: 'number' })
    await screen.findByText('Skis')

    const list = screen.getByRole('list', { name: /items/i })
    const names = within(list)
      .getAllByRole('link')
      .map((a) => a.textContent ?? '')
    expect(names).toEqual(['Skis', 'Stove', 'Drill', 'Tent'])
  })

  it('sends a number typed into the search box to the lookup, which is what can find it', async () => {
    // `GET /items?q=` reads the name and the description and nothing else, so typing a number
    // off a label into this box matches nothing and reports it as an absence. The lookup finds
    // an item by its number exactly as it finds one by a tag, and that is where the offer goes.
    await view({ parent: 'root', q: '000-042' })

    const link = await screen.findByRole('link', { name: /look the number up/i })
    expect(
      new URL(link.getAttribute('href') ?? '', 'http://localhost').searchParams.get('tag'),
    ).toBe('000-042')
    expect(link.getAttribute('href')).toContain(`/inv/${inventory.id}/lookup`)
  })

  it('offers no lookup for a search term that is not number-shaped', async () => {
    // A word is a word. The offer is for the one term this box cannot answer, not a permanent
    // apology under the search field.
    await view({ parent: 'root', q: 'Item 4' })
    await screen.findByText('Item 4')
    expect(screen.queryByRole('link', { name: /look the number up/i })).not.toBeInTheDocument()
  })

  it('renders rather than crashing on a sort key it has no case for', async () => {
    // The route component re-validates and would rewrite `?sort=bogus` away, but `ItemsView` is
    // exported and is what every test here mounts, so the route is not a guard on it. Without a
    // default in the switch, `sorted` falls off the end, returns undefined, and `items.map`
    // throws -- a crash one careless caller away from a function that looks total.
    await view({ parent: 'root', sort: 'bogus' as SortKey })
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
  })

  it('shows an empty state for a search that matches nothing', async () => {
    await view({ q: 'zzzz-no-such-thing' })
    expect(await screen.findByText(/nothing matches/i)).toBeInTheDocument()
  })

  it('shows the breadcrumb trail from the level item path', async () => {
    await view({ parent: '33333333-3333-7333-8333-000000000005' })
    // The trail is a second request — only `GET /items/{id}` carries the ancestor path — so the
    // nav renders with "Top level" alone first and the level's name arrives after it.
    expect(await screen.findByText('Item 5')).toBeInTheDocument()
    const nav = screen.getByRole('navigation', { name: /breadcrumb/i })
    expect(within(nav).getByRole('link', { name: /top level/i })).toBeInTheDocument()
    expect(within(nav).getByText('Item 5')).toBeInTheDocument()
  })

  it('never asks for the same page twice while the sentinel stays in view', async () => {
    /**
     * The default stub observer never fires, which is right for every other test here and
     * wrong for this one. A real `IntersectionObserver` reports a target that is already in
     * view the moment it is observed, so an effect that rebuilds the observer on every render
     * asks for the same cursor again on the render the first request itself caused -- and
     * `fetchNextPage` defaults to `cancelRefetch: true`, so the in-flight request is aborted
     * and reissued. Found in a browser against staging: one press of Load more, two identical
     * requests, every page. This stub is the smallest thing that reproduces it.
     */
    const cursors: (string | null)[] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        cursors.push(url.searchParams.get('cursor'))
        return HttpResponse.json(page(manyItems, url.searchParams.get('cursor'), 100))
      }),
    )
    const real = globalThis.IntersectionObserver
    class EagerObserver {
      constructor(private readonly cb: IntersectionObserverCallback) {}
      observe() {
        queueMicrotask(() =>
          this.cb(
            [{ isIntersecting: true } as IntersectionObserverEntry],
            this as unknown as IntersectionObserver,
          ),
        )
      }
      unobserve() {}
      disconnect() {}
    }
    vi.stubGlobal('IntersectionObserver', EagerObserver)
    try {
      await view({})
      await screen.findByText('Item 100')
      await waitFor(() => expect(cursors.length).toBeGreaterThan(1))
      expect(new Set(cursors).size).toBe(cursors.length)
    } finally {
      // `restoreMocks` does not undo `stubGlobal`, and `unstubAllGlobals` would take the
      // suite's own no-op observer away with it. Put that one back by hand.
      vi.stubGlobal('IntersectionObserver', real)
    }
  })

  it('hides the New item control from a viewer', async () => {
    await renderWithRouter(
      <InventoryContext.Provider
        value={{ inventory: { ...inventory, role: 'viewer' }, caps: caps('viewer') }}
      >
        <ItemsView search={{ parent: 'root' }} onSearchChange={noop} />
      </InventoryContext.Provider>,
    )
    await screen.findByText('Item 0')
    expect(screen.queryByRole('link', { name: /new item/i })).not.toBeInTheDocument()
  })

  it('lays the items out as a grid rather than as a plain list', async () => {
    // This used to assert the two hand-written classes `cardGrid itemGrid`, whose rules lived in
    // `styles/items.css`. The column sizing is a `SimpleGrid` prop now -- `cols={{ base: 2, ... }}`,
    // denser than the inventories screen's, which is what the old override existed to say -- and
    // jsdom evaluates no CSS either way. So what is still pinnable is that the list named "Items"
    // IS the grid component and still holds one `<li>` per tile.
    await view({ parent: 'root' })
    await screen.findByText('Item 0')
    const grid = screen.getByRole('list', { name: /items/i })
    expect(grid.className).toMatch(/SimpleGrid/)
    expect(within(grid).getAllByRole('listitem').length).toBeGreaterThan(0)
  })

  it('says nothing about the count while the first page is still in flight', async () => {
    // An infinite query with no data has `hasNextPage === false`, so a footer guarded on that
    // alone reads "0 items loaded. That is all of them." on the first paint of the screen --
    // and again for every settled search term, because a new query key starts empty.
    let release = () => {}
    const held = new Promise<void>((resolve) => {
      release = () => resolve()
    })
    server.use(
      http.get(`${base}/inventories/:inv/items`, async ({ request }) => {
        await held
        const url = new URL(request.url)
        return HttpResponse.json(page(manyItems, url.searchParams.get('cursor'), 100))
      }),
    )
    await view({ parent: 'root' })
    expect(screen.getByText(/loading items/i)).toBeInTheDocument()
    expect(screen.queryByText(/that is all of them/i)).not.toBeInTheDocument()

    release()
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    expect(screen.queryByText(/loading items/i)).not.toBeInTheDocument()
  })

  it('does not claim a complete list when the first page failed', async () => {
    // The contradiction this prevents: the ErrorBanner saying the list could not be fetched and,
    // directly beneath it, "0 items loaded. That is all of them." One of the two is actionable.
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    await view({ parent: 'root' })
    // `internal` is retryable (`api/errors.ts`), so the real client tries three times with its
    // own backoff before the query settles. A generous ceiling, never a lower bound: the same
    // shape as `useSession.test.tsx`.
    const banner = await screen.findByRole('alert', undefined, { timeout: 10_000 })
    expect(banner).toHaveTextContent(/boom/i)
    expect(screen.queryByText(/that is all of them/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/loading items/i)).not.toBeInTheDocument()
  }, 15_000)

  it('clears the search box when a navigation drops the term from the search', async () => {
    // A breadcrumb or the shell's Items link replaces the whole search object, so `q` vanishes
    // without this route remounting and without `debounced` changing. The box is the one piece
    // of state that could stop being a function of the URL; it must not.
    const changes: ItemsSearch[] = []
    await renderWithRouter(
      <Navigable
        from={{ parent: 'root', q: 'Item 4' }}
        to={{ parent: 'root' }}
        onChange={(next) => changes.push(next)}
      />,
    )
    const box = screen.getByLabelText<HTMLInputElement>(/search/i)
    expect(box.value).toBe('Item 4')

    await userEvent.click(screen.getByRole('button', { name: 'Navigate' }))
    expect(box.value).toBe('')

    // And the box holds the URL's term from here on rather than a leftover: the next keystroke
    // pushes exactly what was typed, not "Item 4x" -- and the cleared box pushes nothing of its
    // own in between, because it already agrees with the URL.
    await userEvent.type(box, 'x')
    await waitFor(() => expect(changes).toHaveLength(2), { timeout: 5_000 })
    expect(changes[1]).toEqual({ parent: 'root', q: 'x' })
  })
})
