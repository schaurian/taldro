import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import { ItemsView } from '@/routes/items/ListPage'
import type { ItemsSearch, SortKey } from '@/routes/items/ListPage'
import {
  envelope,
  inventory,
  item,
  page,
  searchResults,
  serverWithAi,
} from '../../../test/fixtures'
import { base, manyItems } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/**
 * `ItemsView` takes its state as props, so every state on this screen is reachable without a
 * router -- but it composes `Breadcrumbs` and `ButtonLink`, which render a `Link`, and a `Link` reads the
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
  /**
   * Release polish: what you can do here (New item, Print labels) sits beside the name, not as
   * two more full-width rows between the filters and the grid.
   * Mutation (L1): put the action group back after the filters -> the order assertion fails.
   */
  it('puts New item and Print labels beside the name, above the search', async () => {
    await view({ parent: 'root' })
    const add = await screen.findByRole('link', { name: 'New item here' })
    const search = screen.getByRole('searchbox', { name: 'Search' })
    expect(add.compareDocumentPosition(search)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    expect(
      screen.getByRole('button', { name: 'Print labels' }).compareDocumentPosition(search),
    ).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })

  /**
   * The whole tile opens the item (`.taldro-tile` stretches the name's link over it), and the
   * "n inside" link stays its own target above that.
   * Mutation (IC1): drop `className="taldro-stretch"` from the name -> fails.
   * Mutation (IC2): drop `className="taldro-above"` from "n inside" -> fails.
   */
  it('makes the whole tile the item and keeps "inside" its own target', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(page([item(0, { child_count: 3 })], null, 1)),
      ),
    )
    await view({ parent: 'root' })
    const name = await screen.findByRole('link', { name: 'Item 0' })
    expect(name).toHaveClass('taldro-stretch')
    expect(name.closest('li')).toHaveClass('taldro-tile')
    expect(screen.getByRole('link', { name: '3 inside' })).toHaveClass('taldro-above')
  })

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
    // Two hundred loaded is a virtual list (`VIRTUAL_FROM`): Item 100 is off screen and not in
    // the DOM, and every row says how long the whole list now is.
    await waitFor(() =>
      expect(
        screen.getByRole('list', { name: 'Items' }).querySelector('li[aria-setsize]'),
      ).toHaveAttribute('aria-setsize', '200'),
    )
  })

  /**
   * Web audit 2026-12-25, #2: 490 rows were 7 000 DOM nodes; a sort took 1.8 s and the switch to
   * cards 1.7 s on a 4x-throttled CPU. A long list renders only the rows near the viewport, keeps
   * `ul > li` and says where each row sits, and pads the `<ul>` to the full list's height.
   * Mutation: `VIRTUAL_FROM = Infinity` -> all 400 rows render and the count assertion fails.
   */
  it('renders only the rows near the screen of a long list, in both layouts', async () => {
    const many = Array.from({ length: 400 }, (_, i) => item(i))
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: many, next_cursor: null }),
      ),
    )
    await view({})
    await screen.findByText('Item 0')
    const list = screen.getByRole('list', { name: 'Items' })
    const rows = list.querySelectorAll(':scope > li')
    expect(rows.length).toBeGreaterThan(5)
    expect(rows.length).toBeLessThan(60)
    expect(rows[0]).toHaveAttribute('aria-posinset', '1')
    expect(rows[0]).toHaveAttribute('aria-setsize', '400')
    expect(parseFloat(list.style.paddingBottom)).toBeGreaterThan(10_000)
    expect(screen.getByText("400 items. That's all of them.")).toBeInTheDocument()

    await userEvent.click(screen.getByTestId('items.layout'))
    const grid = screen.getByRole('list', { name: 'Items' })
    const cards = grid.querySelectorAll(':scope > li')
    expect(cards.length).toBeGreaterThan(1)
    expect(cards.length).toBeLessThan(60)
    expect(cards[0]).toHaveAttribute('aria-setsize', '400')
  })

  /**
   * The list crosses `VIRTUAL_FROM` when a page lands, under a reader who may be tabbing down the
   * rows; the `<ul>` and its `<li>`s stay the same elements, so focus stays where it was.
   * Mutation: render a separate `<ul>` below the threshold again (the old ternary in ListPage)
   * -> every row remounts and focus falls to the body.
   */
  it('keeps focus on a row when the list turns virtual under it', async () => {
    await view({})
    const row = await screen.findByRole('link', { name: 'Item 3' })
    row.focus()
    fireEvent.click(screen.getByRole('button', { name: /load more/i }))
    await waitFor(() =>
      expect(
        screen.getByRole('list', { name: 'Items' }).querySelector('li[aria-setsize]'),
      ).toHaveAttribute('aria-setsize', '200'),
    )
    expect(row).toHaveFocus()
  })

  /**
   * Web audit #10: below `sm` the three control labels are read, not shown (components.css).
   * jsdom applies no media query, so what is pinned is the hook the stylesheet keys on.
   * Mutation: drop `labelProps={{ className: 'taldro-label-wide' }}` from Sort -> it fails.
   */
  it('marks the list control labels as hidden on a phone', async () => {
    await view({})
    await screen.findByText('Item 0')
    for (const label of ['Search', 'Sort']) {
      expect(screen.getByText(label, { selector: 'label' })).toHaveClass('taldro-label-wide')
    }
    expect(document.getElementById('scope-label')).toHaveClass('taldro-label-wide')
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

  /** The loaded tiles' names, top to bottom. */
  function tileNames() {
    const list = screen.getByRole('list', { name: /items/i })
    return within(list)
      .getAllByRole('link')
      .map((a) => a.textContent ?? '')
  }

  it('sorts custom numbers by their digits, not as text (#366)', async () => {
    // As text "10" sorts before "9"; a person matching a shelf against a printed run would not.
    // Equal numbers ("7" and "007" are the same number) fall back to the name.
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          page(
            [
              item(1, { name: 'Ten', number: '10' }),
              item(2, { name: 'Nine', number: '9' }),
              item(3, { name: 'Zed seven', number: '007' }),
              item(4, { name: 'Blank', number: null }),
              item(5, { name: 'Seven', number: '7' }),
            ],
            null,
            100,
          ),
        ),
      ),
    )
    await view({ parent: 'root', sort: 'number' })
    await screen.findByText('Ten')
    expect(tileNames()).toEqual(['Seven', 'Zed seven', 'Nine', 'Ten', 'Blank'])
  })

  it('sorts by quantity, most first, ties by name (#366)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          page(
            [
              item(1, { name: 'pegs', quantity: 1 }),
              item(2, { name: 'Bolts', quantity: 40 }),
              item(3, { name: 'Anchor', quantity: 1 }),
              item(4, { name: 'nails', quantity: 40 }),
            ],
            null,
            100,
          ),
        ),
      ),
    )
    await view({ parent: 'root', sort: 'quantity' })
    await screen.findByText('Bolts')
    expect(tileNames()).toEqual(['Bolts', 'nails', 'Anchor', 'pegs'])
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
    expect(await screen.findByText(/no items match “zzzz-no-such-thing”/i)).toBeInTheDocument()
  })

  it('shows the breadcrumb trail from the level item path', async () => {
    await view({ parent: '33333333-3333-7333-8333-000000000005' })
    // The trail is a second request — only `GET /items/{id}` carries the ancestor path — so the
    // nav renders with the inventory's crumb alone first and the level's name arrives after it.
    // Scoped to the nav: the level's name is the screen's `<h1>` too now (row B2), so a bare
    // `findByText('Item 5')` matches two nodes.
    expect(await screen.findByRole('heading', { level: 1, name: 'Item 5' })).toBeInTheDocument()
    const nav = screen.getByRole('navigation', { name: /breadcrumb/i })
    // The root crumb is the INVENTORY, not the concept "Top level": `BrowseScreen.kt::BackBar`
    // names the place the trail starts in, which is what a reader recognises (row B1).
    expect(within(nav).getByRole('link', { name: inventory.name })).toBeInTheDocument()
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
      // Item 100 itself may be off screen: from 200 loaded the list is virtual (`VIRTUAL_FROM`).
      await screen.findByText('Item 0')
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
    expect(screen.queryByText(/all of them/i)).not.toBeInTheDocument()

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
    expect(screen.queryByText(/all of them/i)).not.toBeInTheDocument()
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

  // --- AI slice 2: search by meaning ---

  const NOTHING_CLOSE = 'Nothing in here is close in meaning either.'

  /**
   * **MUST-RUN mutation MW2.** A server that does not compute embeddings gets no "by meaning"
   * section, no mark, and -- the part that matters -- no request. Not "asked and ignored": the
   * round trip itself is what must not happen, and a client that made it would also be drawing
   * a section the moment somebody flipped a flag it never read.
   * Mutation: drop `ai.smart_search &&` from the `enabled` expression in `ListPage` -> `calls`
   * is 1 and this fails on `expect(calls).toBe(0)`.
   */
  it('draws no by-meaning section and makes no search request on a server without it', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/search`, () => {
        calls += 1
        return HttpResponse.json(searchResults())
      }),
    )
    answers([item(0)])
    await view({ parent: 'root', q: 'drill' })
    await screen.findByRole('list', { name: 'Items' })
    await new Promise((r) => setTimeout(r, 300))
    expect(calls).toBe(0)
    expect(screen.queryByText('Close in meaning')).not.toBeInTheDocument()
    expect(screen.queryByText('matched by meaning')).not.toBeInTheDocument()
  })

  /**
   * With the capability, the section appears BENEATH the word matches and the word list is
   * untouched: same call, same pagination, same level filter. The two are separate queries on
   * purpose -- `GET /search` has no cursor, no parent and no sort, and trading working
   * pagination for a ranked top-20 is not a trade this feature is worth.
   * Mutation: replace `useInfiniteItems` with the search hits -> the word list disappears and
   * this fails on the `getByRole('list', { name: 'Items' })`.
   */
  it('puts the meaning matches under the word matches, and leaves the word list alone', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
    )
    // One word match, so there IS a word list to leave alone (an empty one is not drawn).
    answers([item(0)])
    await view({ parent: 'root', q: 'hole maker' })
    expect(await screen.findByRole('heading', { name: 'Close in meaning' })).toBeInTheDocument()
    expect(screen.getByText('matched by meaning')).toBeInTheDocument()
    // The word list above still came from `GET /items`, not from the search route.
    expect(screen.getByRole('list', { name: 'Items' })).toBeInTheDocument()
  })

  /**
   * Review r2: over a meaning section the "no items match" is ONE line, not the dashed empty
   * panel, and no empty word grid sits between it and the guesses.
   * Mutation: render the `EmptyState` panel there again -> its "Search looks at…"/offer panel
   * (a Paper with a dashed border) is found, and `queryByRole('list', { name: 'Items' })` too
   * when the grid is drawn empty.
   */
  it('puts one line, not a panel, above the meaning section', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: [], next_cursor: null }),
      ),
    )
    await view({ q: 'hole maker' })
    await screen.findByRole('heading', { name: 'Close in meaning' })
    const line = await screen.findByRole('heading', { name: 'No items match “hole maker”' })
    expect(line).toHaveAttribute('data-testid', 'search.no-word-match')
    expect(screen.queryByRole('list', { name: 'Items' })).not.toBeInTheDocument()
  })

  /**
   * Review r1, P1 #3: a gibberish term showed five cards under the meaning heading and no word
   * that nothing matched, so the screen read as though the term had matched them. "No items
   * match" now stands whenever the WORD list is empty -- over the meaning section too, as its
   * title, with no body under it -- and when both are empty its body says nothing is close in
   * meaning either (the old "not tags, and not property values" is false on such a server).
   * Mutation: restore `meaning.length > 0 ? null : <EmptyState …>` -> the first `findByRole`
   * heading "No items match" times out.
   */
  it('says no items match over the meaning section, and says so plainly when both are empty', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: [], next_cursor: null }),
      ),
    )
    const first = await view({ parent: 'root', q: 'hole maker' })
    await screen.findByRole('heading', { name: 'Close in meaning' })
    expect(
      await screen.findByRole('heading', { name: 'No items match “hole maker”' }),
    ).toBeInTheDocument()
    expect(screen.queryByText(NOTHING_CLOSE)).not.toBeInTheDocument()
    first.unmount()

    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: [], next_cursor: null }),
      ),
      http.get(`${base}/inventories/:inv/search`, () => HttpResponse.json({ hits: [] })),
    )
    await view({ parent: 'root', q: 'zzzz' })
    expect(
      await screen.findByRole('heading', { name: 'No items match “zzzz”' }),
    ).toBeInTheDocument()
    expect(screen.getByText(NOTHING_CLOSE)).toBeInTheDocument()
    expect(screen.queryByText(/not tags, and not property values/)).not.toBeInTheDocument()
  })
})

/**
 * Rows H1, H6-H8, H10, H13-H18 and B1, B2, B8-B11 of
 * `docs/superpowers/specs/web-parity-checklist.md`: one `it` per wording, state or order rule,
 * asserting the EXACT string, so deleting the rule fails the named test rather than degrading
 * quietly into a sentence nobody compared against the app.
 *
 * `answers(items, more)` replaces the default handler with one page of exactly these rows --
 * the shared one serves 250 and is what every test above needs; these ones are about what the
 * screen says about a list it has finished loading.
 */
function answers(rows: ReturnType<typeof item>[], more = false) {
  server.use(
    http.get(`${base}/inventories/:inv/items`, () =>
      HttpResponse.json({ items: rows, next_cursor: more ? (rows.at(-1)?.id ?? null) : null }),
    ),
  )
}

describe('parity with the Android Home and Place screens', () => {
  /**
   * Review r2, P1-5: the apps switch the list between Rows and Cards and the web could not. Home
   * opens on rows and a level on cards (`HomeLayout`, `BrowseView`), the button names what it
   * switches TO, and the choice is remembered by this browser.
   * Mutation: always draw cards -> no `data-layout="row"` item on the flat list; label the
   * button with the CURRENT layout -> it reads "Rows" over rows; drop `writeLayout` -> the
   * remounted list is back on rows.
   */
  it('switches between rows and cards the way the apps do, and remembers it', async () => {
    window.localStorage.removeItem('taldro.itemsLayout')
    try {
      answers([item(0), item(1)])
      const first = await view({})
      const list = await screen.findByRole('list', { name: 'Items' })
      await within(list).findAllByRole('listitem')
      expect(list.querySelector('[data-layout="row"]')).not.toBeNull()
      const toggle = screen.getByTestId('items.layout')
      expect(toggle).toHaveTextContent('Cards')
      await userEvent.click(toggle)
      expect(screen.getByTestId('items.layout')).toHaveTextContent('Rows')
      expect(
        screen.getByRole('list', { name: 'Items' }).querySelector('[data-layout="row"]'),
      ).toBeNull()
      first.unmount()

      answers([item(0), item(1)])
      await view({})
      await screen.findAllByRole('listitem')
      expect(screen.getByTestId('items.layout')).toHaveTextContent('Rows')
    } finally {
      window.localStorage.removeItem('taldro.itemsLayout')
    }
  })

  /**
   * A level opens on cards, and its control names what it SHOWS, as the Place screen's view chip
   * does ("Cards" over cards); Home's names what it switches to.
   * Mutation: name the target in a level too -> it reads "Rows" over cards.
   */
  it("opens a level on cards and names the view it shows, as the apps' Place screen does", async () => {
    window.localStorage.removeItem('taldro.itemsLayout')
    answers([item(0)])
    await view({ parent: 'root' })
    await screen.findAllByRole('listitem')
    expect(screen.getByTestId('items.layout')).toHaveTextContent('Cards')
    expect(screen.getByTestId('items.layout')).toHaveAccessibleName('Show as rows')
  })

  /**
   * The "Close in meaning" guesses are drawn the way the word list above them is.
   * Mutation: drop `rows={layout === 'rows'}` -> the meaning list holds cards under rows.
   */
  it('draws the meaning guesses as rows under a list of rows', async () => {
    window.localStorage.removeItem('taldro.itemsLayout')
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
    )
    answers([item(0)])
    await view({ q: 'hole maker' })
    const guesses = await screen.findByRole('list', { name: 'Close in meaning' })
    expect(guesses.querySelector('[data-layout="row"]')).not.toBeNull()
  })

  it('names the role and the item count under the inventory name (row H1)', async () => {
    await view({})
    expect(await screen.findByText('Owner · 3 items')).toBeInTheDocument()
  })

  it('offers Everything before This level (row H7)', async () => {
    await view({})
    const radios = screen.getAllByRole<HTMLInputElement>('radio')
    expect(radios.map((r) => r.labels?.[0]?.textContent ?? '')).toEqual([
      'Everything',
      'This level',
    ])
  })

  it('labels the sort options in the app’s words (row H8)', async () => {
    await view({})
    const sort = screen.getByLabelText('Sort')
    expect([...sort.querySelectorAll('option')].map((o) => o.textContent)).toEqual([
      'As added',
      'Name A–Z',
      'Recently changed',
      'Number',
      'Quantity',
    ])
  })

  it('says how many loaded items a client-side sort covers, and only then (row H10)', async () => {
    await view({ sort: 'name' })
    expect(await screen.findByText('Sorting applies to the 100 items loaded.')).toBeInTheDocument()
  })

  it('says nothing about sorting under the server order (row H10)', async () => {
    await view({})
    await screen.findByText('Item 0')
    expect(screen.queryByText(/Sorting applies/)).not.toBeInTheDocument()
  })

  it('says nothing about sorting once the whole list is loaded (row H10)', async () => {
    // The caveat is about a PARTIAL set. With every page in, a client-side sort covers the
    // whole listing and there is nothing left to apologise for.
    answers([item(0), item(1)])
    await view({ sort: 'name' })
    await screen.findByText('Item 0')
    expect(screen.queryByText(/Sorting applies/)).not.toBeInTheDocument()
  })

  it('ends a finished flat listing the way the app does (row H13)', async () => {
    answers([item(0)])
    await view({})
    expect(await screen.findByText("1 item. That's all of them.")).toBeInTheDocument()
  })

  it('counts things, not items, inside a level (row B10)', async () => {
    answers([item(0), item(1)])
    await view({ parent: 'root' })
    expect(await screen.findByText("2 things. That's all of them.")).toBeInTheDocument()
  })

  /**
   * The flat search counts items, as Home does on both apps; only a level counts matches.
   * Mutation: count matches whenever a term is typed -> "1 match." on the flat search.
   */
  it('counts items on the flat search, as Home does (row H13)', async () => {
    answers([item(0)])
    await view({ q: 'bolt' })
    expect(await screen.findByText("1 item. That's all of them.")).toBeInTheDocument()
  })

  it('counts matches while searching inside a level (row B10)', async () => {
    answers([item(0)])
    await view({ parent: 'root', q: 'bolt' })
    expect(await screen.findByText("1 match. That's all of them.")).toBeInTheDocument()
  })

  it('says the listing failed rather than inviting a first item (row H14)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    await view({})
    // `internal` is retryable, so the client tries three times with its own backoff before the
    // query settles into the error state this arm renders. A ceiling, never a lower bound.
    expect(
      await screen.findByText("Couldn't load your things", undefined, { timeout: 10_000 }),
    ).toBeInTheDocument()
    expect(
      screen.getByText('The listing above says why. Try again when you have a connection.'),
    ).toBeInTheDocument()
    expect(screen.queryByText('Nothing here yet')).not.toBeInTheDocument()
  }, 15_000)

  it('quotes the term and names what search reads (row H15)', async () => {
    answers([])
    await view({ q: 'bolt' })
    expect(await screen.findByText('No items match “bolt”')).toBeInTheDocument()
    expect(
      screen.getByText(
        'Search looks at names and descriptions — not tags, and not property values.',
      ),
    ).toBeInTheDocument()
  })

  it('names what a level-scoped search reads (row B9)', async () => {
    answers([])
    await view({ parent: 'root', q: 'bolt' })
    expect(
      await screen.findByText(
        'Search looks at names and descriptions — not tags, and not the details in a property.',
      ),
    ).toBeInTheDocument()
  })

  it('offers the look-up as the empty panel’s action for a number (row H16)', async () => {
    answers([])
    await view({ q: '000-042' })
    expect(await screen.findByRole('link', { name: 'Look the number up' })).toBeInTheDocument()
  })

  it('offers the look-up for a tag-shaped term (row H16)', async () => {
    answers([])
    await view({ q: 'abc123' })
    expect(
      await screen.findByRole('link', { name: 'Look up “abc123” as a code' }),
    ).toBeInTheDocument()
  })

  it('offers nothing for a term that is plainly a name (row H16)', async () => {
    answers([])
    await view({ q: 'red bolt' })
    await screen.findByText('No items match “red bolt”')
    expect(screen.queryByRole('link', { name: /Look/ })).not.toBeInTheDocument()
  })

  it('has its own words for an empty top level (row H17)', async () => {
    answers([])
    await view({ parent: 'root' })
    expect(await screen.findByText('Nothing at the top level')).toBeInTheDocument()
    expect(
      screen.getByText(
        'Everything you own is inside something. Switch to Everything to see all of it.',
      ),
    ).toBeInTheDocument()
  })

  it('invites the first thing at the flat scope, in the web’s own words (row H18)', async () => {
    answers([])
    await view({})
    expect(await screen.findByText('Nothing here yet')).toBeInTheDocument()
    expect(
      screen.getByText('Add the first thing with New item, or look a tag up.'),
    ).toBeInTheDocument()
  })

  it('offers a door into an empty level (row B8)', async () => {
    answers([])
    await view({ parent: '33333333-3333-7333-8333-000000000005' })
    expect(await screen.findByText('Nothing is in here yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Put something in' })).toBeInTheDocument()
  })

  it('names what the search box reads (row H6)', async () => {
    await view({})
    expect(screen.getByLabelText('Search')).toHaveAttribute(
      'placeholder',
      'Search names and descriptions',
    )
  })

  it('scopes the search box to the level it is standing in (row B3)', async () => {
    await view({ parent: '33333333-3333-7333-8333-000000000005' })
    await waitFor(() =>
      expect(screen.getByLabelText('Search')).toHaveAttribute(
        'placeholder',
        'Search inside Item 5',
      ),
    )
  })

  it('names the level rather than the inventory at its head (row B2)', async () => {
    await view({ parent: '33333333-3333-7333-8333-000000000005' })
    expect(await screen.findByRole('heading', { level: 1, name: 'Item 5' })).toBeInTheDocument()
  })

  it('counts a level and its boxes above the grid (row B2)', async () => {
    answers([item(0, { child_count: 2 }), item(1)])
    await view({ parent: 'root' })
    expect(await screen.findByText('2 things · 1 of them is a box')).toBeInTheDocument()
  })

  it('says so far while a page is still out (row B2)', async () => {
    answers([item(0), item(1)], true)
    await view({ parent: 'root' })
    expect(await screen.findByText('2 things so far · none of them are boxes')).toBeInTheDocument()
  })

  it('says nothing about contents while searching (row B2)', async () => {
    // A query does not move you, so "1 thing" over a place holding four of them is a lie.
    answers([item(0)])
    await view({ parent: 'root', q: 'bolt' })
    await screen.findByText('Item 0')
    expect(screen.queryByText(/thing ·|things ·/)).not.toBeInTheDocument()
  })

  it('roots the trail in the inventory rather than in a concept (row B1)', async () => {
    await view({ parent: 'root' })
    const nav = await screen.findByRole('navigation', { name: /breadcrumb/i })
    expect(within(nav).getByRole('link', { name: 'Kitchen' })).toBeInTheDocument()
    expect(within(nav).queryByRole('link', { name: 'Top level' })).not.toBeInTheDocument()
  })

  it('offers New item here inside a level (row B11)', async () => {
    await view({ parent: 'root' })
    expect(await screen.findByRole('link', { name: 'New item here' })).toBeInTheDocument()
  })

  it('offers plain New item over the flat listing (row B11)', async () => {
    await view({})
    expect(await screen.findByRole('link', { name: 'New item' })).toBeInTheDocument()
  })
})

/**
 * Spec "Printing": the list's own entry point. A MODE rather than a print, because what to print is a
 * choice and this list is where it is made.
 *
 * Mutation: render the **Print labels (N)** link unconditionally and the first assertion fails — the
 * control appears with nothing selected and would print an empty sheet.
 */
describe('printing labels', () => {
  it('turns on a selection and carries both ids', async () => {
    await view({})
    await screen.findByRole('link', { name: manyItems[0]!.name })

    await userEvent.click(screen.getByRole('button', { name: 'Print labels' }))
    expect(screen.queryByRole('link', { name: /^Print labels \(/ })).toBeNull()

    await userEvent.click(screen.getByRole('checkbox', { name: `Select ${manyItems[0]!.name}` }))
    await userEvent.click(screen.getByRole('checkbox', { name: `Select ${manyItems[1]!.name}` }))

    const link = await screen.findByRole('link', { name: 'Print labels (2)' })
    expect(link).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/labels?items=${encodeURIComponent(`${manyItems[0]!.id},${manyItems[1]!.id}`)}`,
    )
  })

  it('has no selection for a viewer', async () => {
    await renderWithRouter(
      <InventoryContext.Provider
        value={{ inventory: { ...inventory, role: 'viewer' }, caps: caps('viewer') }}
      >
        <ItemsView search={{}} onSearchChange={noop} />
      </InventoryContext.Provider>,
    )
    await screen.findByRole('link', { name: manyItems[0]!.name })
    expect(screen.queryByRole('button', { name: 'Print labels' })).toBeNull()
  })
})
