import { Button, Checkbox, Group, NumberInput, Stack, Text, Title } from '@mantine/core'
import { useEffect, useRef, useState } from 'react'

import { useInventory } from '@/api/roles'
import { ErrorBanner } from '@/components/ErrorBanner'
import { EmptyState } from '@/components/EmptyState'
import { QrCode } from '@/components/QrCode'
import { BrandMark } from '@/components/BrandMark'
import { useItemQuery } from '@/routes/items/useItem'
import { SendToPanel } from '@/routes/printers/SendToPanel'

import { DEFAULT_SHEET, LABEL_MM, MAX_LABELS, clampSpec, pageCount, place } from './layout'
import type { SheetSpec } from './layout'
import { useGenerateTag } from './useLabels'

/**
 * The printable sheet (spec "Printing"). Its twin is `LabelsScreen.kt`; both read the same millimetre
 * geometry, so the 25 mm square on screen is the square that comes out of the printer.
 *
 * `@media print` hides everything but the sheet, and the sheet itself is absolutely positioned in
 * millimetres — the browser's own units, which is what lets a stylesheet be measured against a real sheet of
 * blank labels at all.
 */
/**
 * The press that mints the tags and draws the sheet, before **Print** (design review r2). It said
 * "Create the tag" on a page titled "1 label": the reader came to make labels, and the tag is the
 * label's inside. Not "Print": this press prints nothing yet, and a "Print" that did not would be
 * followed by a second Print. `LabelsScreen.kt::makeLabels` says the same.
 */
export function makeLabels(n: number): string {
  return n === 1 ? 'Make 1 label' : `Make ${n} labels`
}

/**
 * The page's early answers, under the page's own `h1` (web audit 2026-12-25, #14): an empty state
 * alone left `/labels` with no level-one heading at all, and the route's focus target missing.
 */
function LabelsEmpty({ title, body }: { title: string; body: string }) {
  return (
    <Stack gap="md" w="100%">
      <Title order={1} tabIndex={-1}>
        Print labels
      </Title>
      <EmptyState title={title} body={body} />
    </Stack>
  )
}

export function LabelsPage({ items }: { items: string[] }) {
  const { inventory, caps } = useInventory()
  const [spec, setSpec] = useState<SheetSpec>(DEFAULT_SHEET)
  const [showLogo, setShowLogo] = useState(false)
  // Opening the link mints nothing: a `?items=` URL can be sent to anyone, or prefetched, and every label is
  // a tag written onto an item. The tags are generated only once the reader presses the button, which is the
  // confirmation.
  const [started, setStarted] = useState(false)

  if (!caps.write) {
    return (
      <LabelsEmpty
        title="Viewer in this inventory"
        body="Printing a label mints a tag on the item, which only an editor may do."
      />
    )
  }
  if (items.length === 0) {
    return (
      <LabelsEmpty
        title="Nothing to print"
        body="Pick the things you want labels for, then come back."
      />
    )
  }

  if (items.length > MAX_LABELS) {
    return (
      <LabelsEmpty
        title="Too many labels"
        body={`One sheet holds at most ${MAX_LABELS} labels, and this link asks for ${items.length}. Pick fewer things and print them in batches.`}
      />
    )
  }

  const placed = place(items.length, spec)
  const pages = pageCount(items.length, spec)

  return (
    <Stack gap="md" w="100%">
      {/* Send to a label printer, beside the A4 sheet (#420, plan decided question 23). */}
      <SendToPanel inv={inventory.id} items={items} />
      <div className="taldro-print-hidden">
        <Title order={1} tabIndex={-1}>
          {items.length === 1 ? '1 label' : `${items.length} labels`}
        </Title>
        <Text c="dimmed" size="sm">
          {pages === 1 ? 'One A4 sheet' : `${pages} A4 sheets`} of 25 mm labels, {spec.columns}{' '}
          across and {spec.rows} down.
        </Text>
        <Group gap="sm" align="flex-end" wrap="wrap" mt="sm">
          <NumberInput
            label="Columns"
            min={1}
            value={spec.columns}
            onChange={(v) => setSpec(clampSpec({ ...spec, columns: Number(v) }))}
            w={110}
          />
          <NumberInput
            label="Rows"
            min={1}
            value={spec.rows}
            onChange={(v) => setSpec(clampSpec({ ...spec, rows: Number(v) }))}
            w={110}
          />
          <NumberInput
            label="Left margin (mm)"
            min={0}
            step={0.5}
            value={spec.marginLeftMm}
            onChange={(v) => setSpec(clampSpec({ ...spec, marginLeftMm: Number(v) }))}
            w={150}
          />
          <NumberInput
            label="Top margin (mm)"
            min={0}
            step={0.5}
            value={spec.marginTopMm}
            onChange={(v) => setSpec(clampSpec({ ...spec, marginTopMm: Number(v) }))}
            w={150}
          />
          {/* A part-used sheet is the normal case after the first print: the labels already peeled off
              are cells this one has to skip, or every label lands on a hole. */}
          <NumberInput
            label="Start at label"
            min={1}
            value={spec.startAt}
            onChange={(v) => setSpec(clampSpec({ ...spec, startAt: Number(v) }))}
            w={140}
          />
          <Checkbox
            label="Show logo"
            checked={showLogo}
            onChange={(event) => setShowLogo(event.currentTarget.checked)}
          />
          {started ? (
            <Button type="button" onClick={() => window.print()}>
              Print
            </Button>
          ) : (
            <Button type="button" onClick={() => setStarted(true)}>
              {makeLabels(items.length)}
            </Button>
          )}
        </Group>
      </div>

      {Array.from({ length: pages }, (_, page) => (
        <div key={page} className="taldro-labels" aria-label={`Sheet ${page + 1}`}>
          {placed
            .filter((p) => p.page === page)
            .map((p) => (
              <LabelBox
                key={items[p.index]}
                inv={inventory.id}
                id={items[p.index] as string}
                xMm={p.xMm}
                yMm={p.yMm}
                showLogo={showLogo}
                started={started}
              />
            ))}
        </div>
      ))}
    </Stack>
  )
}

/**
 * One 25 mm square: the item's own `tags/generate` call, its QR, its number and its name.
 *
 * The generate runs once per item, and only after `started` — `useRef` and not the mutation's own `isIdle`, which resets on every
 * re-render of a component that has just been remounted by a spec change. The endpoint is idempotent, so a
 * repeat would mint nothing new; it would still be a round trip and an inventory lock per label.
 */
function LabelBox({
  inv,
  id,
  xMm,
  yMm,
  showLogo,
  started,
}: {
  inv: string
  id: string
  xMm: number
  yMm: number
  showLogo: boolean
  started: boolean
}) {
  const item = useItemQuery(inv, id)
  const generate = useGenerateTag(inv)
  const asked = useRef(false)
  const mutate = generate.mutate

  useEffect(() => {
    if (!started || asked.current) return
    asked.current = true
    mutate(id)
  }, [mutate, id, started])

  // The link when the server has a public UI URL, else the bare tag: a label with the bare tag still scans
  // in the apps and opens nothing in a phone's camera, which is better than a label with nothing on it.
  const payload = generate.data === undefined ? null : (generate.data.url ?? generate.data.tag)
  const number = item.data?.number ?? ''
  const name = item.data?.name ?? ''

  return (
    <div
      className="taldro-label"
      data-testid={`label-${id}`}
      style={{ left: `${xMm}mm`, top: `${yMm}mm`, width: `${LABEL_MM}mm`, height: `${LABEL_MM}mm` }}
    >
      <ErrorBanner error={generate.error} />
      {payload === null ? null : <QrCode text={payload} label={payload} />}
      {/* The number, or the name on the line the number would have had: an inventory that numbers `off`
          must not print a label with a blank first line and its name squeezed underneath. */}
      <span className="taldro-label-identity">
        {showLogo ? <BrandMark print /> : null}
        <span className="taldro-label-number">{number === '' ? name : number}</span>
      </span>
      {number === '' ? null : <span className="taldro-label-name">{name}</span>}
    </div>
  )
}
