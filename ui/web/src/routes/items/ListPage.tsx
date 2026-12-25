import {
  Button,
  Group,
  NativeSelect,
  SegmentedControl,
  SimpleGrid,
  Stack,
  Text,
  Title,
} from '@mantine/core'
import { useQuery } from '@tanstack/react-query'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'

import { api, unwrap } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { inventoryLine, useInventory } from '@/api/roles'
import type { ItemDetail, ItemDto } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { MeaningResults, meaningHits } from '@/ai/MeaningResults'
import { NOTHING_BY_MEANING, noItemsMatch } from '@/ai/copy'
import { useSmartSearch } from '@/ai/useAi'
import { useAi } from '@/api/useServerInfo'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemCard } from '@/components/ItemCard'
import { ItemRow } from '@/components/ItemRow'
import { VIRTUAL_FROM, VirtualItems } from '@/components/VirtualItems'
import type { RenderItem } from '@/components/VirtualItems'
import { SearchBox } from '@/components/SearchBox'
import { AnchorLink, ButtonLink } from '@/components/links'
import { RECEIPT_ENTRY_HERE } from '@/routes/receipts/receiptCopy'
import { compareNumbers } from '@/lib/itemNumber'
import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'
import { DemoLock } from '@/demo/DemoLock'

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

/** The app's tiebreak, `name.lowercase()` compared as text, so a tie orders the same on both. */
function byName(a: ItemDto, b: ItemDto): number {
  const an = a.name.toLowerCase()
  const bn = b.name.toLowerCase()
  return an < bn ? -1 : an > bn ? 1 : 0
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
      // for. The digits are compared as digits (`compareNumbers`), so a custom `9` comes before
      // a custom `10` (#366); equal numbers fall back to the name. The app's `sorted` in
      // `HomeViewModel.kt` is the same three keys in the same order.
      return copy.sort((a, b) => {
        const aBlank = (a.number ?? '').trim() === ''
        const bBlank = (b.number ?? '').trim() === ''
        if (aBlank !== bBlank) return aBlank ? 1 : -1
        return compareNumbers(a.number ?? '', b.number ?? '') || byName(a, b)
      })
    case 'quantity':
      // Most of a thing first, ties by name: forty items that all say 1 are otherwise in the
      // server's order, which has no reason to it on this sort (#366, as the app does).
      return copy.sort((a, b) => b.quantity - a.quantity || byName(a, b))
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
 * The sort cycle's words, from `app/shared/src/commonMain/kotlin/com/taldro/app/platform/HomePreference.kt`
 * (`HomeSort`). Number and Quantity have no counterpart in that cycle yet and are kept, recorded
 * in `docs/superpowers/specs/web-parity-checklist.md` row H8a as an Android issue rather than as
 * a web exception: deleting two working sorts to make the platforms equal makes the product worse
 * in the interval.
 */
const SORT_LABEL: Record<SortKey, string> = {
  server: 'As added',
  name: 'Name A–Z',
  updated: 'Recently changed',
  number: 'Number',
  quantity: 'Quantity',
}

/**
 * The order the options are offered in, which is the cycle's order with the two web-only sorts
 * after it. Exported because `routes/items/routes.tsx` validates `?sort=` against the same list,
 * and a select offering a value the validator throws away is a control that does nothing.
 */
export const SORTS: SortKey[] = ['server', 'name', 'updated', 'number', 'quantity']

/**
 * `BrowseUiState.contentsLine`, ported: a count of what is LOADED, never a total the screen
 * cannot know — "so far" while a page is still out — and "it" rather than "them" at one thing,
 * which is the bug `BrowseViewModel.kt:190` records ("1 thing · 1 of them is a box").
 */
export function contentsLine(loaded: number, boxes: number, more: boolean): string {
  const things = loaded === 1 ? '1 thing' : `${loaded} things`
  const head = more ? `${things} so far` : things
  const rest =
    loaded === 1
      ? boxes === 1
        ? 'it is a box'
        : 'it is not a box'
      : boxes === 0
        ? 'none of them are boxes'
        : boxes === 1
          ? '1 of them is a box'
          : `${boxes} of them are boxes`
  return `${head} · ${rest}`
}

/**
 * `HomeUiState.terminator` inside the flat listing, `BrowseUiState.terminator` inside a level:
 * the app counts items on Home, things in a Place and matches in a search, and the web's one
 * screen is all three. An honest count, never a dead-end "first 50 matches".
 */
export function terminatorLine(count: number, searching: boolean, level: boolean): string {
  // The app's two screens, exactly: Home (the flat listing) counts items whether or not a term is
  // typed (`HomeViewModel.terminator`), and only a level counts matches while searching
  // (`BrowseViewModel.terminator`). The web said "1 match" on the flat search where both apps
  // say "1 item" (review r2).
  const noun = level
    ? searching
      ? count === 1
        ? 'match'
        : 'matches'
      : count === 1
        ? 'thing'
        : 'things'
    : count === 1
      ? 'item'
      : 'items'
  return `${count} ${noun}. That's all of them.`
}

/** How long a term has to be before it is worth offering as a code. `HomeScreen.kt:933`. */
const MIN_TAG_LENGTH = 3

/**
 * `HomeScreen.kt::lookupOfferFor` — the empty panel's one action, or nothing to offer.
 *
 * `GET /items?q=` reads the name and the description and NOTHING else, so a number or a tag
 * typed off a label into the search box will never be answered there however long the reader
 * waits. The lookup screen finds an item by its number exactly as it finds one by a tag, and
 * that is where the offer goes. A counter-shaped term gets its own sentence, because calling
 * `000-042` "a code" when every other screen renders it as `№ 000-042` makes the reader guess
 * which of the two they are holding.
 */
export function lookupOfferFor(query: string): string | null {
  if (/^\d{3}-\d{3}$/.test(query)) return 'Look the number up'
  const tagShaped = query !== '' && !/\s/.test(query) && query.length >= MIN_TAG_LENGTH
  return tagShaped ? `Look up “${query}” as a code` : null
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
  /**
   * Selection mode (spec "Printing"): component state, not a URL key. A selection is a gesture in
   * progress, not a screen state somebody bookmarks, and putting it in the search would fill the Back
   * stack with one entry per tick.
   */
  const [picking, setPicking] = useState(false)
  const [picked, setPicked] = useState<string[]>([])
  // Stable, so a memoised row (`ItemRow`/`ItemCard` are `memo`) is not re-rendered by a new
  // closure on every render of the list.
  const toggle = useCallback(
    (id: string) =>
      setPicked((was) => (was.includes(id) ? was.filter((p) => p !== id) : [...was, id])),
    [],
  )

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

  const sortKey = search.sort ?? 'server'
  const items = useMemo(() => sorted(list.items, sortKey), [list.items, sortKey])
  const term = search.q ?? ''
  const searching = term !== ''
  const ai = useAi()
  // ONE request per settled term, and only where the server computes embeddings. `term` is the
  // settled one from the URL, not `typed`, so this rides the same 250 ms debounce the word list
  // already has and does not fire per keystroke.
  const smart = useSmartSearch(inv, term, ai.smart_search && term !== '')
  const meaning = meaningHits(
    smart.data,
    items.map((i) => i.id),
  )
  /**
   * The offer under an empty search, or nothing. Offered, not followed: the term settles on a
   * debounce, and a box that navigated away the moment three digits, a dash and three digits had
   * been typed would take the screen out from under somebody halfway through typing something
   * else. Client-side matching on `number` was the alternative and cannot work — the server has
   * already filtered the page down to name and description matches, so there are no loaded rows
   * left for a number to match against.
   */
  const offer = lookupOfferFor(term)
  /**
   * `?parent=` absent is the API's flat listing, which is Home on the phone; anything else is a
   * Place, which is `BrowseScreen`. The two screens count in different nouns and say different
   * things when they are empty, and this is the one bit that tells them apart.
   */
  const inLevel = parent !== undefined
  // Rows or Cards, as on the apps: Home opens on rows (a mixed-location list) and a level on
  // cards (`HomeLayout`, `BrowseView`); a choice made here is this browser's from then on.
  const [chosenLayout, setChosenLayout] = useState<Layout | null>(readLayout)
  const layout: Layout = chosenLayout ?? (inLevel ? 'cards' : 'rows')
  /** The level's own item, once it has landed. `root` and the flat listing have none. */
  const levelItem = levelId !== null && level.isSuccess ? level.data : null
  const boxes = items.filter((i) => i.child_count > 0).length
  /**
   * `HomeUiState.inventoryLine` above the flat listing; `BrowseUiState.contentsLine` inside a
   * level. Null while searching or while the level is empty: a query does not move you, so "1
   * thing" over a place holding four of them would be a lie, and "0 things · none of them are
   * boxes" above a panel that already says the level is empty is that fact said worse.
   */
  const identity = !inLevel
    ? inventoryLine(inventory)
    : searching || items.length === 0
      ? null
      : contentsLine(items.length, boxes, list.hasNextPage)

  const Tile = layout === 'rows' ? ItemRow : ItemCard
  const renderItem = (i: ItemDto, extra: Parameters<RenderItem>[1] | Record<string, never>) => (
    <Tile
      key={i.id}
      inv={inv}
      item={i}
      {...extra}
      {...(picking ? { selected: picked.includes(i.id), onToggle: toggle } : {})}
    />
  )

  return (
    <Stack gap="md">
      {/* The name and what is in it on the left, what you can DO here on the right: the
          apps' header and bottom actions, on one row of a wide screen. At 390px the actions wrap
          under the name rather than stacking one per row between the filters. */}
      <Group justify="space-between" align="flex-start" gap="sm" wrap="wrap">
        <Stack gap={4} style={{ minWidth: 0 }}>
          <Title order={1} tabIndex={-1}>
            {levelItem?.name ?? inventory.name}
          </Title>
          {identity === null ? null : <Text c="dimmed">{identity}</Text>}
        </Stack>
        {caps.write ? (
          <Group gap="sm" wrap="wrap">
            {caps.write ? (
              // A typed `Link` now that task 6 has registered the route: the plain anchor it
              // replaces was a full page load in an SPA, and nothing type-checked its href.
              <ButtonLink
                to="/inv/$inv/items/new"
                params={{ inv }}
                search={levelId === null ? {} : { parent: levelId }}
              >
                {inLevel ? 'New item here' : 'New item'}
              </ButtonLink>
            ) : null}
            {/* Inside a box only, and only where receipts are read (#377): the lines land here. */}
            {caps.write && inLevel && levelId !== null && ai.receipts === true ? (
              <DemoLock>
                <ButtonLink
                  to="/inv/$inv/receipts/new"
                  params={{ inv }}
                  search={{ parent: levelId }}
                  variant="default"
                >
                  {RECEIPT_ENTRY_HERE}
                </ButtonLink>
              </DemoLock>
            ) : null}

            {/* Demo plan Task 13: the demo prints nothing, so picking labels never starts there. */}
            <DemoLock>
              <Button
                type="button"
                variant="default"
                onClick={() => {
                  setPicking(!picking)
                  setPicked([])
                }}
              >
                {picking ? 'Cancel' : 'Print labels'}
              </Button>
            </DemoLock>
            {picking && picked.length > 0 ? (
              <ButtonLink
                to="/inv/$inv/labels"
                params={{ inv }}
                search={{ items: picked.join(',') }}
              >
                Print labels ({picked.length})
              </ButtonLink>
            ) : null}
          </Group>
        ) : null}
      </Group>

      {/* No trail over the flat listing: that screen is Home, which has a place bar and no
          back bar at all. Inside a level the trail's root crumb is the inventory's own name
          (row B1) rather than the concept "Top level", which nothing was ever filed in. */}
      {inLevel ? (
        levelItem === null ? (
          <Breadcrumbs inv={inv} path={[]} rootName={inventory.name} />
        ) : (
          <Breadcrumbs
            inv={inv}
            path={levelItem.path}
            currentName={levelItem.name}
            rootName={inventory.name}
          />
        )
      ) : null}

      <Group align="flex-end" gap="sm" wrap="wrap">
        <SearchBox
          value={typed}
          onChange={setTyped}
          placeholder={
            levelItem === null ? 'Search names and descriptions' : `Search inside ${levelItem.name}`
          }
        />

        {/* Everything first, then This level: `HomeScreen.kt::ScopeSortRow`. The wider of the two
            views is the one the app could not express at any tap count before, and it is the
            default -- so it is also the option that is offered first. A segmented pair, as on the
            apps, rather than a boxed fieldset of two radios. */}
        <Stack gap={4}>
          <Text component="span" fw={500} id="scope-label" className="taldro-label-wide">
            Show
          </Text>
          <SegmentedControl
            aria-labelledby="scope-label"
            radius="md"
            value={parent === undefined ? 'everything' : 'level'}
            onChange={(v) =>
              onSearchChange(
                v === 'everything' ? without(search, 'parent') : { ...search, parent: 'root' },
              )
            }
            data={[
              { value: 'everything', label: 'Everything' },
              { value: 'level', label: 'This level' },
            ]}
          />
        </Stack>

        <NativeSelect
          id="sort"
          label="Sort"
          labelProps={{ className: 'taldro-label-wide' }}
          value={search.sort ?? 'server'}
          onChange={(e) => onSearchChange({ ...search, sort: e.target.value as SortKey })}
          data={SORTS.map((value) => ({ value, label: SORT_LABEL[value] }))}
        />

        {/* The apps' two words, per screen: Home's button names what it switches TO
            (`HomeLayout.label`: "Cards" over rows), a level's chip names what it SHOWS
            (`BrowseScreen.kt`'s view chip: "Cards" over cards). The accessible name says the
            action either way. */}
        <Button
          type="button"
          variant="default"
          aria-label={layout === 'rows' ? 'Show as cards' : 'Show as rows'}
          data-testid="items.layout"
          onClick={() => {
            const next: Layout = layout === 'rows' ? 'cards' : 'rows'
            setChosenLayout(next)
            writeLayout(next)
          }}
        >
          {inLevel ? (layout === 'rows' ? 'Rows' : 'Cards') : layout === 'rows' ? 'Cards' : 'Rows'}
        </Button>
      </Group>

      {/* `HomeUiState.sortCaveat`, and NOT a permanent apology line: the API's keyset orders by
          id and offers no sort key (spec section 9), so a client-side sort misrepresents the
          list only while a PAGE IS STILL OUT. Under the server's own order there is nothing to
          apologise for, and the count is what makes the sentence checkable. */}
      {(search.sort ?? 'server') !== 'server' && list.hasNextPage ? (
        <Text size="sm" c="dimmed">
          Sorting applies to the {items.length} items loaded.
        </Text>
      ) : null}

      <ErrorBanner error={list.error} onRetry={list.refetch} />

      {/* Five arms, because a listing that FAILED is not an empty one: without the first, the
          screen invited the reader to add their first thing directly under a banner saying the
          listing had not loaded. `HomeScreen.kt::HomeEmpty` + `BrowseScreen.kt::BrowseEmpty`. */}
      {list.status === 'error' ? (
        <EmptyState
          title="Couldn't load your things"
          body="The listing above says why. Try again when you have a connection."
        />
      ) : list.status === 'success' && items.length === 0 ? (
        searching ? (
          // "No items match" stands whenever the WORD list is empty, even over a meaning section:
          // the section below is the server's nearest guesses above its floor, not matches, and a
          // screen that went straight to guesses read as though the term had matched them (design
          // review r1, P1 #3: "xyzzyqq" showed five cards and no word that nothing matched). Over
          // a meaning section it is ONE line, as on the apps, and the guesses follow right under
          // it: the dashed panel plus its margins pushed them below the fold (review r2). When the
          // section has nothing either, the panel says so -- the old "not tags, and not property
          // values" is false on a server that also looks at meaning.
          meaning.length > 0 ? (
            <Title order={2} fz="lg" data-testid="search.no-word-match">
              {noItemsMatch(term)}
            </Title>
          ) : (
            <EmptyState
              title={noItemsMatch(term)}
              body={
                ai.smart_search
                  ? NOTHING_BY_MEANING
                  : inLevel
                    ? 'Search looks at names and descriptions — not tags, and not the details in a property.'
                    : 'Search looks at names and descriptions — not tags, and not property values.'
              }
              action={
                offer === null ? null : (
                  <AnchorLink to="/inv/$inv/lookup" params={{ inv }} search={{ tag: term }}>
                    {offer}
                  </AnchorLink>
                )
              }
            />
          )
        ) : parent === 'root' ? (
          <EmptyState
            title="Nothing at the top level"
            body="Everything you own is inside something. Switch to Everything to see all of it."
          />
        ) : inLevel ? (
          <EmptyState
            title="Nothing is in here yet"
            body="Put something in."
            action={
              caps.write ? (
                <ButtonLink
                  to="/inv/$inv/items/new"
                  params={{ inv }}
                  search={levelId === null ? {} : { parent: levelId }}
                >
                  Put something in
                </ButtonLink>
              ) : null
            }
          />
        ) : (
          <EmptyState
            title="Nothing here yet"
            body="Add the first thing with New item, or look a tag up."
          />
        )
      ) : null}

      {/* Spec "Printing": the third entry point. It is a MODE rather than a print, because what to
          print is a choice and this list is where it is made. The bar appears with the mode and its
          primary stays out until something is on the sheet — a control that would print an empty sheet
          is a control that lies about what it does. */}

      {/* Denser than the inventory grid: an item tile is a thumbnail, a name and a line of
          metadata, and two fit across a 400px phone comfortably. The old `.itemGrid` class that
          overrode `.cardGrid`'s track sizing is this `cols` prop now. */}
      {items.length === 0 ? null : items.length >= VIRTUAL_FROM ? (
        // Long lists render only what is near the screen (web audit #2); see `VirtualItems`.
        <VirtualItems
          items={items}
          layout={layout}
          cacheKey={`${inv}|${parent ?? ''}|${term}|${sortKey}`}
          renderItem={renderItem}
        />
      ) : layout === 'rows' ? (
        <Stack component="ul" aria-label="Items" gap={0} p={0} m={0} style={{ listStyle: 'none' }}>
          {items.map((i) => renderItem(i, {}))}
        </Stack>
      ) : (
        <SimpleGrid
          component="ul"
          aria-label="Items"
          cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}
          spacing="sm"
          p={0}
          style={{ listStyle: 'none' }}
        >
          {items.map((i) => renderItem(i, {}))}
        </SimpleGrid>
      )}

      {searching ? (
        <MeaningResults inv={inv} hits={meaning} failed={smart.isError} rows={layout === 'rows'} />
      ) : null}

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
      ) : list.status === 'success' && items.length > 0 ? (
        // `HomeUiState.terminator` returns null over an empty list: the panel above already
        // says there is nothing here, and "0 items. That's all of them." under it is that
        // same fact said twice, the second time as a count.
        <Text c="dimmed">{terminatorLine(items.length, searching, inLevel)}</Text>
      ) : null}
    </Stack>
  )
}

type Layout = 'rows' | 'cards'
const LAYOUT_KEY = 'taldro.itemsLayout'

/** This browser's choice, or null for the screen's default. A per-viewer convenience only. */
function readLayout(): Layout | null {
  try {
    const raw = window.localStorage.getItem(LAYOUT_KEY)
    return raw === 'rows' || raw === 'cards' ? raw : null
  } catch {
    return null
  }
}

function writeLayout(layout: Layout): void {
  try {
    window.localStorage.setItem(LAYOUT_KEY, layout)
  } catch {
    // Not remembered; the screen still switches.
  }
}
