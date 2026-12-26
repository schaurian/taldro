import { Stack, SimpleGrid } from '@mantine/core'
import { useMediaQuery } from '@mantine/hooks'
import { useWindowVirtualizer } from '@tanstack/react-virtual'
import type { VirtualItem } from '@tanstack/react-virtual'
import { useCallback, useLayoutEffect, useRef, useState } from 'react'
import type { ReactElement, Ref } from 'react'

import type { ItemDto } from '@/api/types'

import type { VirtualPosition } from './virtualPosition'

/**
 * From how many items the list renders only what is on screen (web audit 2026-12-25, #2).
 *
 * Below it every row is in the DOM, as before: Ctrl+F finds them all, and a list that short
 * renders in a frame anyway. Above it, 490 rows were 7 000 DOM nodes, and a sort took 1.8 s and
 * the switch to cards 1.7 s on a 4x-throttled phone CPU.
 */
export const VIRTUAL_FROM = 200

/** Measured off the seeded 490-item inventory at 390 px and 1280 px; see `estimate` below. */
const ROW_ESTIMATE = 73
const CARD_ESTIMATE = 290

export type RenderItem = (
  item: ItemDto,
  extra: { position: VirtualPosition; liRef?: Ref<HTMLLIElement> } | Record<string, never>,
) => ReactElement

/**
 * What the virtualizer measured, per list, kept across a visit to an item and back. The router
 * restores the window's scroll offset on Back (`scrollRestoration` in `router.tsx`); for that
 * offset to land on the same row, the list has to be exactly as tall as it was when the reader
 * left it, which estimates alone would not make it. Module scope, a per-tab convenience: a reload
 * measures again.
 */
const measured = new Map<string, VirtualItem[]>()

/** Mantine's `SimpleGrid` columns on the list (`cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}`). */
function useColumns(): number {
  const opts = { getInitialValueInEffect: false } as const
  const xs = useMediaQuery('(min-width: 36em)', false, opts) === true
  const sm = useMediaQuery('(min-width: 48em)', false, opts) === true
  const lg = useMediaQuery('(min-width: 75em)', false, opts) === true
  return lg ? 5 : sm ? 4 : xs ? 3 : 2
}

/**
 * The item list's `<ul aria-label="Items">`, rendering only the rows near the viewport.
 *
 * The list semantics stay whole: the `<ul>` holds `<li>`s directly (a grid of cards included --
 * no wrapper rows), each says where it is in the whole list (`aria-posinset` of `aria-setsize`),
 * and the space of the rows not rendered is the `<ul>`'s own padding above and below, so the page
 * is as tall as the full list and the scrollbar tells the truth. Keyboard: Tab moves focus to the
 * next rendered row, the browser scrolls it into view, and the rows past it are rendered by the
 * time focus gets there (`overscan`).
 */
export function VirtualItems({
  items,
  layout,
  cacheKey,
  renderItem,
}: {
  items: ItemDto[]
  layout: 'rows' | 'cards'
  /** Names this list (inventory, level, term, sort): what was measured is kept per list. */
  cacheKey: string
  renderItem: RenderItem
}) {
  const gridCols = useColumns()
  const cols = layout === 'rows' ? 1 : gridCols
  const key = `${cacheKey}|${layout}|${cols}`
  // Typed as Mantine types a polymorphic `Stack`'s ref; the element is the `<ul>`.
  const list = useRef<HTMLDivElement>(null)
  const [margin, setMargin] = useState(0)
  const [gap, setGap] = useState(0)

  // Where the list starts on the page, and the grid's row gap. Measured after every commit
  // rather than once: the verification banner and the AI box above the list arrive late and move
  // it, and a stale margin renders the wrong rows. setState with an unchanged number is a no-op.
  // eslint-disable-next-line react-hooks/exhaustive-deps -- every commit, on purpose (above)
  useLayoutEffect(() => {
    const el = list.current
    if (el === null) return
    setMargin(Math.round(el.getBoundingClientRect().top + window.scrollY))
    setGap(layout === 'rows' ? 0 : parseFloat(getComputedStyle(el).rowGap) || 0)
  })

  /**
   * Below `VIRTUAL_FROM` every row is rendered, in the SAME `<ul>`: the list crosses the
   * threshold when a page lands (100 -> 200), and a different element there would remount every
   * `<li>` and drop the focus of somebody tabbing down the rows onto `<body>`.
   */
  const virtual = items.length >= VIRTUAL_FROM
  const count = virtual ? Math.ceil(items.length / cols) : 0
  const estimate = layout === 'rows' ? ROW_ESTIMATE : CARD_ESTIMATE
  const virtualizer = useWindowVirtualizer({
    count,
    estimateSize: () => estimate + gap,
    overscan: layout === 'rows' ? 12 : 3,
    scrollMargin: margin,
    initialMeasurementsCache: measured.get(key) ?? [],
    getItemKey: (i) => (layout === 'rows' ? (items[i]?.id ?? i) : i),
    // jsdom and a not-yet-laid-out row report 0; an estimate is truer than "no height at all",
    // which would put every row in view at once.
    measureElement: (el) => (el.getBoundingClientRect().height || estimate) + gap,
    useFlushSync: false,
  })

  const rows = virtualizer.getVirtualItems()
  const first = rows[0]
  const last = rows[rows.length - 1]
  const top = first === undefined ? 0 : first.start - margin
  // Before the virtualizer has read the window (the first render, which is the one the router
  // restores the scroll offset onto on Back) it has no rows to show: the list still has to be as
  // tall as all of them, or the restore is clamped to a short page and lands at the top.
  // `getTotalSize()` is 0 until the virtualizer has a scroll element, so the first render takes
  // the height from what was measured on the last visit, or from the estimate.
  const cached = measured.get(key)
  const firstHeight =
    cached !== undefined && cached.length === count && count > 0
      ? cached[count - 1]!.end - cached[0]!.start
      : count * (estimate + gap)
  const bottom =
    last === undefined
      ? virtualizer.getTotalSize() || firstHeight
      : virtualizer.getTotalSize() - (last.end - margin)
  const pad = virtual
    ? { paddingTop: top, paddingBottom: Math.max(0, bottom) }
    : { paddingTop: 0, paddingBottom: 0 }
  // Kept for the way back (see `measured`), once the virtualizer has measured anything at all.
  if (virtual && virtualizer.measurementsCache.length > 0) {
    measured.set(key, virtualizer.measurementsCache)
  }

  const measure = useCallback(
    (el: HTMLLIElement | null) => {
      if (el !== null) virtualizer.measureElement(el)
    },
    [virtualizer],
  )

  const children = !virtual
    ? items.map((item) => renderItem(item, {}))
    : rows.flatMap((row) => {
        const from = row.index * cols
        return items.slice(from, from + cols).map((item, k) =>
          renderItem(item, {
            position: { index: from + k, size: items.length, row: row.index },
            // One element per virtual row is measured: the row's own `<li>`, or a grid row's first.
            ...(k === 0 ? { liRef: measure } : {}),
          }),
        )
      })

  return layout === 'rows' ? (
    <Stack
      component="ul"
      ref={list}
      aria-label="Items"
      gap={0}
      m={0}
      style={{ listStyle: 'none', paddingLeft: 0, paddingRight: 0, ...pad }}
    >
      {children}
    </Stack>
  ) : (
    <SimpleGrid
      component="ul"
      ref={list}
      aria-label="Items"
      cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}
      spacing="sm"
      style={{ listStyle: 'none', paddingLeft: 0, paddingRight: 0, ...pad }}
    >
      {children}
    </SimpleGrid>
  )
}
