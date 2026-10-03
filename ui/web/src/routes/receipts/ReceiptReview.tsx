import {
  Alert,
  Button,
  Checkbox,
  Group,
  Paper,
  Radio,
  Stack,
  Switch,
  Text,
  TextInput,
  VisuallyHidden,
} from '@mantine/core'
import { useId } from 'react'

import { PlaceField } from '@/routes/items/PlaceField'
import type { Place } from '@/routes/items/place'

import { formatMoney, minorToText, textToMinor } from './money'
import {
  PURCHASE_WARRANTY_DEFAULT,
  PURCHASE_WARRANTY_DOCUMENT,
  RECEIPT_ASK_CURRENCY,
  RECEIPT_ASK_DATE,
  RECEIPT_CURRENCY,
  RECEIPT_DATE,
  RECEIPT_KEEP,
  RECEIPT_KEEP_HINT,
  RECEIPT_LIMIT,
  RECEIPT_LINES,
  RECEIPT_NAME,
  RECEIPT_NEW_ITEM,
  RECEIPT_QUANTITY,
  RECEIPT_RETRY,
  RECEIPT_SAVED,
  RECEIPT_SHOP,
  RECEIPT_TOTAL,
  RECEIPT_TOTALS,
  RECEIPT_UNIT_PRICE,
  purchaseWarranty,
  receiptAdd,
  receiptItIs,
  receiptMore,
  receiptNotAdded,
  receiptNotSaved,
} from './receiptCopy'
import { LIMIT, rowWarranty } from './receiptState'
import type { Header, Review, Row } from './receiptState'
import { formatDay } from './warranty'

/**
 * The review of one read receipt (#377): the header, where new items go, Keep, the offered
 * lines and the ones left out. Presentational -- every change goes back through `onChange` as a
 * whole new `Review`, and the page owns the saving.
 */
export function ReceiptReview({
  review,
  onChange,
  more,
  maxLines,
  totalsAgree,
  place,
  onPickPlace,
  showPlace,
  busy,
  onRetry,
}: {
  review: Review
  onChange: (r: Review) => void
  more: boolean
  maxLines: number
  totalsAgree: boolean
  place: Place
  onPickPlace: () => void
  showPlace: boolean
  busy: boolean
  onRetry: () => void
}) {
  const setHeader = (h: Partial<Header>) =>
    onChange({ ...review, header: { ...review.header, ...h } })
  const setRow = (i: number, row: Partial<Row>) =>
    onChange({ ...review, rows: review.rows.map((x, j) => (j === i ? { ...x, ...row } : x)) })
  const offered = review.rows.flatMap((row, i) => (row.line.offered ? [{ row, i }] : []))
  const left = review.rows.filter((row) => !row.line.offered)
  const limited = review.rows.some(
    (row) => typeof row.saved === 'object' && row.saved.error === LIMIT,
  )
  const h = review.header

  return (
    <Stack gap="md">
      <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
        <Stack gap="sm">
          <TextInput
            label={RECEIPT_SHOP}
            value={h.shop ?? ''}
            maxLength={120}
            disabled={busy}
            onChange={(e) => setHeader({ shop: e.target.value === '' ? null : e.target.value })}
          />
          <Group grow align="flex-start">
            <TextInput
              label={RECEIPT_DATE}
              type="date"
              value={h.purchasedOn ?? ''}
              disabled={busy}
              {...(h.purchasedOn === null ? { description: RECEIPT_ASK_DATE } : {})}
              onChange={(e) =>
                setHeader({ purchasedOn: e.target.value === '' ? null : e.target.value })
              }
            />
            <TextInput
              label={RECEIPT_CURRENCY}
              value={h.currency ?? ''}
              maxLength={3}
              disabled={busy}
              {...(h.currency === null ? { description: RECEIPT_ASK_CURRENCY } : {})}
              onChange={(e) => {
                const v = e.target.value.toUpperCase().replace(/[^A-Z]/g, '')
                setHeader({ currency: v === '' ? null : v })
              }}
            />
          </Group>
          {h.totalMinor === null ? null : (
            <Text>
              {RECEIPT_TOTAL}: {formatMoney(h.totalMinor, h.currency)}
            </Text>
          )}
          {totalsAgree ? null : (
            <Alert color="pending" variant="light" role="note">
              {RECEIPT_TOTALS}
            </Alert>
          )}
          {more ? <Text size="sm">{receiptMore(maxLines)}</Text> : null}
        </Stack>
      </Paper>

      {showPlace ? <PlaceField place={place} onChange={onPickPlace} disabled={busy} /> : null}

      <Switch
        label={RECEIPT_KEEP}
        description={RECEIPT_KEEP_HINT}
        checked={review.keep}
        // Once the receipt is up, switching Keep off cannot take it back down again.
        disabled={busy || review.receiptId !== null}
        onChange={(e) => onChange({ ...review, keep: e.currentTarget.checked })}
      />

      {limited ? (
        <Alert color="danger" variant="light" role="alert">
          {RECEIPT_LIMIT}
        </Alert>
      ) : null}

      <Stack
        component="ul"
        gap="sm"
        p={0}
        m={0}
        aria-label={RECEIPT_LINES}
        style={{ listStyle: 'none' }}
      >
        {offered.map(({ row, i }) => (
          <LineRow
            key={i}
            review={review}
            row={row}
            busy={busy}
            onChange={(next) => setRow(i, next)}
            onRetry={onRetry}
          />
        ))}
      </Stack>

      {left.length === 0 ? null : (
        <details>
          <summary>{receiptNotAdded(left.length)}</summary>
          <ul>
            {left.map((row, i) => (
              <li key={i}>
                {row.line.name}
                {row.line.line_total_minor == null
                  ? ''
                  : ` · ${formatMoney(row.line.line_total_minor, h.currency)}`}
              </li>
            ))}
          </ul>
        </details>
      )}
    </Stack>
  )
}

function LineRow({
  review,
  row,
  busy,
  onChange,
  onRetry,
}: {
  review: Review
  row: Row
  busy: boolean
  onChange: (row: Partial<Row>) => void
  onRetry: () => void
}) {
  const id = useId()
  const done = row.saved === 'yes'
  const locked = busy || done
  const w = rowWarranty(review, row)
  const currency = review.header.currency
  const failed = typeof row.saved === 'object' ? row.saved.error : null
  return (
    <Paper component="li" withBorder radius="md" p="sm" bg="var(--taldro-surface)">
      <Stack gap="xs">
        <Checkbox
          label={receiptAdd(row.name)}
          checked={row.ticked}
          disabled={locked}
          onChange={(e) => onChange({ ticked: e.currentTarget.checked })}
        />
        <Group grow align="flex-start">
          <TextInput
            label={RECEIPT_NAME}
            value={row.name}
            maxLength={200}
            disabled={locked || !row.ticked}
            onChange={(e) => onChange({ name: e.target.value })}
          />
          <TextInput
            label={RECEIPT_QUANTITY}
            type="number"
            min={1}
            max={1000000}
            value={row.quantity}
            disabled={locked || !row.ticked || row.attachTo !== null}
            onChange={(e) => onChange({ quantity: Math.max(1, Number(e.target.value) || 1) })}
          />
          <PriceInput
            value={row.unitPriceMinor}
            currency={currency}
            disabled={locked || !row.ticked}
            onChange={(unitPriceMinor) => onChange({ unitPriceMinor })}
          />
        </Group>
        {w === null ? null : (
          <Text size="sm">
            {purchaseWarranty(formatDay(w.until))} (
            {w.source === 'document' ? PURCHASE_WARRANTY_DOCUMENT : PURCHASE_WARRANTY_DEFAULT})
          </Text>
        )}
        {row.match === null ? null : (
          <Radio.Group
            value={row.attachTo === null ? 'new' : 'attach'}
            onChange={(v) =>
              onChange({ attachTo: v === 'attach' ? (row.match?.id ?? null) : null })
            }
            aria-labelledby={`${id}-what`}
          >
            <VisuallyHidden id={`${id}-what`}>{row.name}</VisuallyHidden>
            <Group gap="md">
              <Radio
                value="attach"
                label={receiptItIs(row.match.name, row.match.path)}
                disabled={locked}
              />
              <Radio value="new" label={RECEIPT_NEW_ITEM} disabled={locked} />
            </Group>
          </Radio.Group>
        )}
        <Group gap="sm" role="status">
          {done ? <Text fw={600}>{RECEIPT_SAVED}</Text> : null}
          {failed === null || failed === LIMIT ? null : (
            <>
              <Text c="danger">{receiptNotSaved(failed)}</Text>
              <Button size="compact-sm" variant="default" onClick={onRetry} disabled={busy}>
                {RECEIPT_RETRY}
              </Button>
            </>
          )}
        </Group>
      </Stack>
    </Paper>
  )
}

/** A price typed as text, kept as text while it is being typed, read into minor units. */
function PriceInput({
  value,
  currency,
  disabled,
  onChange,
}: {
  value: number | null
  currency: string | null
  disabled: boolean
  onChange: (minor: number | null) => void
}) {
  const shown = minorToText(value, currency)
  return (
    <TextInput
      label={RECEIPT_UNIT_PRICE}
      inputMode="decimal"
      defaultValue={shown}
      key={shown}
      disabled={disabled}
      onBlur={(e) => {
        const v = textToMinor(e.target.value, currency)
        if (v !== undefined) onChange(v)
        else e.target.value = shown
      }}
    />
  )
}
