import {
  Button,
  Fieldset,
  Group,
  NativeSelect,
  Radio,
  SimpleGrid,
  Stack,
  Text,
  Title,
} from '@mantine/core'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'

import { api, unwrap } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { useInventory } from '@/api/roles'
import type { ItemDetail, ItemDto } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemCard } from '@/components/ItemCard'
import { tabularNums } from '@/components/ItemNumber'
import { SearchBox } from '@/components/SearchBox'
import { AnchorLink, ButtonLink } from '@/components/links'
import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

export type SortKey = 'server' | 'name' | 'number' | 'quantity' | 'updated'

/**
 * A type alias rather than an interface, deliberately: the route's component re-validates the
 * search it is handed, and only an anonymous object type gets the implicit index signature that
 * makes it assignable to the validator's `Record<string, unknown>`.
 */
export type ItemsSearch = {
  /** 'root', an item uuid, or absent for the API's flat listing of every live item. */
  parent?: string
  q?: string
  sort?: SortKey
}

/**
 * `exactOptionalPropertyTypes` is on (tsconfig.json), so an absent key and an explicit
 * `undefined` are different values and `q?: string` will not take the latter: a term that has
 * been cleared has to be *removed* from the search rather than written as undefined. Do not
 * "simplify" a call to this into `{ ...search, q: undefined }`.
 */
function without<K extends keyof ItemsSearch>(search: ItemsSearch, key: K): ItemsSearch {
  const next = { ...search }
  delete next[key]
  return next
}

function sorted(items: ItemDto[], key: SortKey): ItemDto[] {
  if (key === 'server') return items
  const copy = [...items]
  switch (key) {
    case 'name':
      return copy.sort((a, b) => a.name.localeCompare(b.name))
    case 'number':
      // Unnumbered last, never first: an item with no number is not "before `000-000`", and a
      // block of blanks at the top of a list sorted by number is the opposite of what was asked
      // for. Counter numbers are zero-padded, so comparing them as text is comparing them as
      // numbers -- and a custom number is text that was never a number to begin with.
      return copy.sort((a, b) => {
        const an = a.number ?? ''
        const bn = b.number ?? ''
        if (an === bn) return 0
        if (an === '') return 1
        if (bn === '') return -1
        return an.localeCompare(bn)
      })
    case 'quantity':
      return copy.sort((a, b) => b.quantity - a.quantity)
    case 'updated':
      return copy.sort((a, b) => b.updated_at.localeCompare(a.updated_at))
    // The route re-validates its search, but `ItemsView` is exported and is what every test and
    // every future caller mounts directly, so the route is not a guard on this function. Falling
    // off the end returns undefined and the caller's `.map` throws, a long way from here.
    default:
      return items
  }
}

/**
 * The item list, with its state as props rather than out of the router.
 *
 * The router-bound half is the route's own component in `routes/items/routes.tsx`; this half is
 * what the tests render, which is what lets every state on the screen — a level, a search that
 * matches nothing, a second page, a sort — be exercised without a router.
 */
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
      onSearchChange(debounced === '' ? without(search, 'q') : { ...search, q: debounced })
    }
  }, [debounced]) // eslint-disable-line react-hooks/exhaustive-deps

  /**
   * …and the other direction, which is the half that is easy to forget. The header's Items link
   * and every breadcrumb navigate with a whole new search object, so `q` simply disappears from
   * the URL without this route remounting; Back and Forward across entries that differ in `q` do
   * the same. The effect above cannot notice — `debounced` has not changed — so without this the
   * box keeps a term the list is no longer filtered by, which is exactly the desync this screen's
   * "every state is the URL" premise forbids.
   *
   * Adjusted during render against the previous `q` rather than in an effect: React re-runs the
   * body before committing anything, so the box never paints the stale term, and
   * `react-hooks/set-state-in-effect` is right that the effect version is a wasted commit.
   *
   * The `!== debounced` guard is what keeps this from fighting the effect above. A `q` equal to
   * the settled term is this component's own request coming back, and by then the user may be
   * three letters further on; only a `q` that is neither the settled term nor the current one
   * came from somewhere else, and only that re-seeds the box.
   */
  const [seenQ, setSeenQ] = useState(search.q)
  if (search.q !== seenQ) {
    setSeenQ(search.q)
    if ((search.q ?? '') !== debounced) setTyped(search.q ?? '')
  }

  const parent = search.parent
  const list = useInfiniteItems(inv, parent, search.q ?? '')

  // The level item, for the breadcrumb trail only. `root` and the flat listing have no trail.
  const levelId = parent === undefined || parent === 'root' ? null : parent
  const level = useQuery<ItemDetail>({
    queryKey: qk.item(inv, levelId ?? ''),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/items/{id}', {
          params: { path: { inv, id: levelId as string } },
        }),
      ),
    enabled: levelId !== null,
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
  const term = search.q ?? ''
  const searching = term !== ''
  /**
   * `GET /items?q=` reads the name and the description and NOTHING else — not the tags, and not
   * the number. So the one search a numbered inventory invites, typing `000-042` off a label
   * into the box on the item screen, matches nothing and says "no item's name or description
   * contains 000-042", which is true and useless.
   *
   * The screen that answers that question is the lookup, which finds an item by its number
   * exactly as it finds one by a tag. So a number-shaped term is offered the lookup rather than
   * left at a dead end. Offered, not followed: the term settles on a debounce, and a box that
   * navigated away the moment three digits, a dash and three digits had been typed would take
   * the screen out from under somebody halfway through typing something else.
   *
   * Client-side matching on `number` was the alternative and cannot work here: the server has
   * already filtered the page down to name and description matches, so there are no loaded rows
   * left for a number to match against.
   */
  const numberShaped = /^\d{3}-\d{3}$/.test(term)

  return (
    <Stack gap="md">
      <Title order={1} tabIndex={-1}>
        {inventory.name}
      </Title>

      {levelId !== null && level.isSuccess ? (
        <Breadcrumbs inv={inv} path={level.data.path} currentName={level.data.name} />
      ) : (
        <Breadcrumbs inv={inv} path={[]} />
      )}

      <Group align="flex-end" gap="md" wrap="wrap">
        <SearchBox value={typed} onChange={setTyped} />

        <Fieldset legend="Show" radius="md" p="xs" pt={4}>
          <Group gap="md" wrap="nowrap">
            <Radio
              name="scope"
              label="This level"
              checked={parent !== undefined}
              onChange={() => onSearchChange({ ...search, parent: 'root' })}
            />
            <Radio
              name="scope"
              label="Everything"
              checked={parent === undefined}
              onChange={() => {
                onSearchChange(without(search, 'parent'))
              }}
            />
          </Group>
        </Fieldset>

        <NativeSelect
          id="sort"
          label="Sort"
          value={search.sort ?? 'server'}
          onChange={(e) => onSearchChange({ ...search, sort: e.target.value as SortKey })}
          data={[
            { value: 'server', label: 'Oldest first (as stored)' },
            { value: 'name', label: 'Name' },
            { value: 'number', label: 'Number' },
            { value: 'quantity', label: 'Quantity' },
            { value: 'updated', label: 'Recently changed' },
          ]}
        />

        {caps.write ? (
          // A typed `Link` now that task 6 has registered the route: the plain anchor it
          // replaces was a full page load in an SPA, and nothing type-checked its href.
          <ButtonLink
            to="/inv/$inv/items/new"
            params={{ inv }}
            search={levelId === null ? {} : { parent: levelId }}
          >
            New item
          </ButtonLink>
        ) : null}
      </Group>

      {/* The API's keyset orders by id and offers no sort key (spec section 9), so anything
          other than 'server' can only reorder what has been fetched. Say so plainly rather
          than implying a full sort that is not happening. */}
      <Text size="sm" c="dimmed">
        Sorting applies to the loaded pages only.
      </Text>

      {numberShaped ? (
        <Text size="sm">
          <Text span ff="monospace" fz="sm" style={tabularNums}>
            {term}
          </Text>{' '}
          looks like an item number, and this box reads names and descriptions only —{' '}
          <AnchorLink to="/inv/$inv/lookup" params={{ inv }} search={{ tag: term }} size="sm">
            look the number up
          </AnchorLink>
          .
        </Text>
      ) : null}

      <ErrorBanner error={list.error} onRetry={list.refetch} />

      {list.status === 'success' && items.length === 0 ? (
        <EmptyState
          title={searching ? 'Nothing matches' : 'Nothing here yet'}
          body={
            searching
              ? `No item's name or description contains “${term}”.`
              : 'Add an item, or switch to Everything to see items filed elsewhere.'
          }
        />
      ) : null}

      {/* Denser than the inventory grid: an item tile is a thumbnail, a name and a line of
          metadata, and two fit across a 400px phone comfortably. The old `.itemGrid` class that
          overrode `.cardGrid`'s track sizing is this `cols` prop now. */}
      <SimpleGrid
        component="ul"
        aria-label="Items"
        cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}
        spacing="sm"
        p={0}
        style={{ listStyle: 'none' }}
      >
        {items.map((i) => (
          <ItemCard key={i.id} inv={inv} item={i} />
        ))}
      </SimpleGrid>

      <div ref={sentinel} />
      {/* Three states, never two. An infinite query with no data has `hasNextPage === false`,
          so a footer guarded on that alone claims "0 items loaded. That is all of them." while
          the first page is still in flight -- on the first paint of the screen and again on
          every settled search term, because a new query key starts empty -- and underneath the
          ErrorBanner when the list failed outright. The count is a statement about a list we
          have, so it waits for one. */}
      {list.status === 'pending' ? (
        <Text c="dimmed">Loading items…</Text>
      ) : list.hasNextPage ? (
        <Group>
          <Button
            type="button"
            variant="default"
            onClick={list.fetchNextPage}
            disabled={list.isFetchingNextPage}
          >
            {list.isFetchingNextPage ? 'Loading…' : 'Load more'}
          </Button>
        </Group>
      ) : list.status === 'success' ? (
        <Text c="dimmed">
          {items.length} item{items.length === 1 ? '' : 's'} loaded. That is all of them.
        </Text>
      ) : null}
    </Stack>
  )
}
