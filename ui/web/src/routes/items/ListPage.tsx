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
import { SearchBox } from '@/components/SearchBox'
import { ButtonLink } from '@/components/links'
import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

export type SortKey = 'server' | 'name' | 'quantity' | 'updated'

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
  const searching = search.q !== undefined && search.q !== ''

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

      <ErrorBanner error={list.error} onRetry={list.refetch} />

      {list.status === 'success' && items.length === 0 ? (
        <EmptyState
          title={searching ? 'Nothing matches' : 'Nothing here yet'}
          body={
            searching
              ? `No item's name or description contains “${search.q ?? ''}”.`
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
