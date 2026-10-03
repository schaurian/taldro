import type {
  PathEntry,
  Purchase,
  PurchaseWrite,
  ReceiptAnswer,
  ReceiptLine,
  ReceiptSource,
  Warranty,
} from '@/api/types'

import { defaultWarranty } from './warranty'

/**
 * The receipt review, as data (#377, Task 15). Pure, so the two rules that cost money or data
 * are provable without a page: Keep off uploads nothing (MW1), and a retry never writes a row
 * twice (MW2). The review lives in memory only -- never in page storage, never in the URL.
 */

/** An item a line can be attached to: the item the page was opened from, or a duplicate. */
export interface Match {
  id: string
  name: string
  path: readonly PathEntry[]
}

export type Saved = 'no' | 'yes' | { error: string }

export interface Row {
  line: ReceiptLine
  ticked: boolean
  name: string
  quantity: number
  unitPriceMinor: number | null
  /** The item this row attaches to; `null` creates a new item. */
  attachTo: string | null
  /** What `attachTo` can be set to: the target or the duplicate. `null`: only New item. */
  match: Match | null
  saved: Saved
}

export interface Header {
  shop: string | null
  purchasedOn: string | null
  currency: string | null
  totalMinor: number | null
}

export interface Review {
  header: Header
  parentId: string | null
  keep: boolean
  rows: Row[]
  receiptId: string | null
  source: ReceiptSource
  defaultWarrantyMonths: number
}

export interface ReviewOpts {
  /** The item the page was opened from (D5): its line attaches to it. */
  item?: Match
  parentId?: string | null
  defaultWarrantyMonths: number
}

/** Ticked as the answer says; the target attaches to its item, a duplicate when the API says so. */
export function initialReview(
  answer: ReceiptAnswer,
  source: ReceiptSource,
  opts: ReviewOpts,
): Review {
  const rows = answer.lines.map((line): Row => {
    const dup = line.duplicate ?? null
    const match: Match | null =
      line.target && opts.item !== undefined
        ? opts.item
        : dup === null
          ? null
          : { id: dup.id, name: dup.name, path: dup.path }
    const attach = (line.target && opts.item !== undefined) || (line.attach_default && dup !== null)
    return {
      line,
      ticked: line.offered && line.ticked,
      name: line.name,
      quantity: Math.max(1, line.quantity),
      unitPriceMinor: line.unit_price_minor ?? null,
      attachTo: attach && match !== null ? match.id : null,
      match,
      saved: 'no',
    }
  })
  return {
    header: {
      shop: answer.shop ?? null,
      purchasedOn: answer.purchased_on ?? null,
      currency: answer.currency ?? null,
      totalMinor: answer.total_minor ?? null,
    },
    parentId: opts.parentId ?? null,
    keep: true,
    rows,
    receiptId: null,
    source,
    defaultWarrantyMonths: opts.defaultWarrantyMonths,
  }
}

export type Step =
  | { kind: 'upload' }
  | { kind: 'create'; row: number }
  | { kind: 'attach'; row: number; itemId: string }

/** The rows still to write: ticked, not yet saved. */
function pending(r: Review): number[] {
  return r.rows.flatMap((row, i) => (row.ticked && row.saved !== 'yes' ? [i] : []))
}

/**
 * The writes a Save makes, in order. The receipt goes up first and once -- only when it is kept
 * and something is still to be written -- so every purchase can carry its id; then each ticked,
 * unsaved row top to bottom. A row already saved is never in the plan again, which is what makes
 * Retry a retry and not a second item.
 */
export function planSave(r: Review): Step[] {
  const rows = pending(r)
  const steps: Step[] = []
  if (r.keep && r.receiptId === null && rows.length > 0) steps.push({ kind: 'upload' })
  for (const i of rows) {
    const to = r.rows[i]?.attachTo ?? null
    steps.push(to === null ? { kind: 'create', row: i } : { kind: 'attach', row: i, itemId: to })
  }
  return steps
}

/**
 * The warranty a row's purchase carries: a term printed on the document as the server read it,
 * else the inventory's default from the header's date -- so changing the date moves it.
 */
export function rowWarranty(r: Review, row: Row): Warranty | null {
  const stated = row.line.warranty ?? null
  if (stated !== null && stated.source === 'document') return stated
  return defaultWarranty(r.header.purchasedOn, r.defaultWarrantyMonths)
}

/** The whole purchase for one row: the unit price, the header, the warranty, the kept receipt. */
export function purchaseFor(r: Review, row: Row, receiptId: string | null): PurchaseWrite {
  const w = rowWarranty(r, row)
  return {
    ...(row.unitPriceMinor === null ? {} : { price_minor: row.unitPriceMinor }),
    currency: r.header.currency,
    purchased_on: r.header.purchasedOn,
    shop: r.header.shop,
    warranty_until: w?.until ?? null,
    warranty_source: w?.source ?? null,
    receipt_id: r.keep ? receiptId : null,
  }
}

export type StepResult = { ok: true; id?: string } | { ok: false; error: string; stop: boolean }

/** `error: 'limit'` on a row: the item limit stopped the save before it was tried. */
export const LIMIT = 'limit'

/** One step's answer, folded in. A `stop` (the item limit) marks every row still pending. */
export function applyResult(r: Review, step: Step, result: StepResult): Review {
  if (step.kind === 'upload') {
    if (result.ok) return { ...r, receiptId: result.id ?? null }
    const failed = new Set(pending(r))
    return {
      ...r,
      rows: r.rows.map((row, i) =>
        failed.has(i) ? { ...row, saved: { error: result.error } } : row,
      ),
    }
  }
  const later = result.ok || !result.stop ? new Set<number>() : new Set(pending(r))
  return {
    ...r,
    rows: r.rows.map((row, i) => {
      if (i === step.row) return { ...row, saved: result.ok ? 'yes' : { error: result.error } }
      return later.has(i) ? { ...row, saved: { error: LIMIT } } : row
    }),
  }
}

/** Rows ticked and not yet written: what Save counts and what leaving would lose. */
export function unsavedCount(r: Review): number {
  return pending(r).length
}

/** A stored purchase as the whole write that keeps it: every field but the URL. */
export function purchaseWriteOf(p: Purchase | null | undefined): PurchaseWrite {
  if (p === null || p === undefined) return {}
  return {
    price_minor: p.price_minor ?? null,
    currency: p.currency ?? null,
    purchased_on: p.purchased_on ?? null,
    shop: p.shop ?? null,
    warranty_until: p.warranty_until ?? null,
    warranty_source: p.warranty_source ?? null,
    receipt_id: p.receipt_id ?? null,
  }
}
