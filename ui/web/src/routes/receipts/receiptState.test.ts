import { describe, expect, it } from 'vitest'

import type { ReceiptSource } from '@/api/types'
import {
  LIMIT,
  applyResult,
  initialReview,
  planSave,
  purchaseFor,
  unsavedCount,
} from '@/routes/receipts/receiptState'
import type { Review } from '@/routes/receipts/receiptState'

import { dupMatch, receiptAnswer, receiptLine } from '../../../test/fixtures'

const TEXT: ReceiptSource = { kind: 'text', text: 'Baumarkt Süd …' }

function review(over: Partial<Review> = {}): Review {
  return { ...initialReview(receiptAnswer(), TEXT, { defaultWarrantyMonths: 24 }), ...over }
}

/** The three ticked rows of the fixture, made explicit: rows 0, 1 and 2 (the consumable ticked). */
function threeTicked(over: Partial<Review> = {}): Review {
  const r = review(over)
  return { ...r, rows: r.rows.map((row, i) => (i <= 2 ? { ...row, ticked: true } : row)) }
}

describe('initialReview', () => {
  /**
   * The answer decides the defaults: item lines ticked, the consumable offered but not ticked,
   * food and deposit not offered and never ticked; the drill the API matched attaches to it.
   */
  it('defaults follow the answer', () => {
    const r = review()
    expect(r.rows.map((x) => x.ticked)).toEqual([true, true, false, false, false])
    expect(r.rows[1]?.attachTo).toBe(dupMatch('name').id)
    expect(r.rows[0]?.attachTo).toBeNull()
    expect(r.keep).toBe(true)
    expect(r.header).toEqual({
      shop: 'Baumarkt Süd',
      purchasedOn: '2026-09-30',
      currency: 'EUR',
      totalMinor: 15847,
    })
    expect(unsavedCount(r)).toBe(2)
  })

  it('attach uses the duplicate when the default says so', () => {
    const dup = dupMatch('name')
    const answer = receiptAnswer({
      lines: [
        receiptLine({ duplicate: dup, attach_default: true }),
        receiptLine({ duplicate: dup, attach_default: false }),
      ],
    })
    const r = initialReview(answer, TEXT, { defaultWarrantyMonths: 24 })
    expect(r.rows[0]?.attachTo).toBe(dup.id)
    // Not by default, but it can be: the match is there for the switch.
    expect(r.rows[1]?.attachTo).toBeNull()
    expect(r.rows[1]?.match?.id).toBe(dup.id)
  })

  /** D5: opened from an item, the target line is that item, whatever the duplicate says. */
  it('the target attaches to the item the page was opened from', () => {
    const answer = receiptAnswer({
      lines: [receiptLine({ target: true, attach_default: true, ticked: true })],
    })
    const item = { id: 'item-7', name: 'Drill', path: [] }
    const r = initialReview(answer, TEXT, { item, defaultWarrantyMonths: 24 })
    expect(r.rows[0]?.attachTo).toBe('item-7')
    expect(r.rows[0]?.match).toEqual(item)
  })
})

describe('planSave', () => {
  /**
   * MW1, privacy: with **Keep the receipt** off the document is never uploaded. Decisive: the
   * `upload` step is emitted in one place, under that switch.
   * Mutation (MW1): the upload condition becomes `true` -> the first assertion fails.
   */
  it('keep off uploads nothing', () => {
    const steps = planSave(review({ keep: false }))
    expect(steps.some((s) => s.kind === 'upload')).toBe(false)
    expect(steps).toEqual([
      { kind: 'create', row: 0 },
      { kind: 'attach', row: 1, itemId: dupMatch('name').id },
    ])
    // And no purchase carries a receipt it would point at.
    const r = review({ keep: false })
    expect(purchaseFor(r, r.rows[0]!, 'some-id').receipt_id).toBeNull()
  })

  it('keep on uploads first, and once', () => {
    expect(planSave(review())[0]).toEqual({ kind: 'upload' })
  })

  it('upload happens once', () => {
    const steps = planSave(review({ receiptId: 'rcpt-1' }))
    expect(steps.some((s) => s.kind === 'upload')).toBe(false)
  })

  it('uploads nothing when nothing is ticked', () => {
    const r = review()
    expect(planSave({ ...r, rows: r.rows.map((x) => ({ ...x, ticked: false })) })).toEqual([])
  })

  /**
   * MW2, data: after rows 0 and 1 were written and row 2 failed, a retry writes row 2 and only
   * row 2. Decisive: the filter on `saved` is the only thing that drops rows 0 and 1.
   * Mutation (MW2): `pending` ignores `saved` -> the plan holds all three rows.
   */
  it('retry skips written rows', () => {
    let r = threeTicked({ keep: false })
    r = applyResult(r, { kind: 'create', row: 0 }, { ok: true, id: 'a' })
    r = applyResult(r, { kind: 'attach', row: 1, itemId: 'x' }, { ok: true })
    r = applyResult(r, { kind: 'create', row: 2 }, { ok: false, error: 'No network', stop: false })
    expect(r.rows[2]?.saved).toEqual({ error: 'No network' })
    expect(planSave(r)).toEqual([{ kind: 'create', row: 2 }])
  })
})

describe('applyResult', () => {
  it('a stop marks every row still pending with the limit', () => {
    let r = threeTicked({ keep: false })
    r = applyResult(r, { kind: 'create', row: 0 }, { ok: false, error: 'full', stop: true })
    expect(r.rows.map((x) => x.saved)).toEqual([
      { error: 'full' },
      { error: LIMIT },
      { error: LIMIT },
      'no',
      'no',
    ])
  })

  it('a kept receipt id reaches every purchase after the upload', () => {
    let r = review()
    r = applyResult(r, { kind: 'upload' }, { ok: true, id: 'rcpt-9' })
    expect(r.receiptId).toBe('rcpt-9')
    expect(purchaseFor(r, r.rows[0]!, r.receiptId).receipt_id).toBe('rcpt-9')
  })
})

describe('purchaseFor', () => {
  /** The unit price, the header, and a stated warranty kept as the document said it. */
  it('carries the header and the stated warranty', () => {
    const r = review()
    expect(purchaseFor(r, r.rows[0]!, null)).toEqual({
      price_minor: 8999,
      currency: 'EUR',
      purchased_on: '2026-09-30',
      shop: 'Baumarkt Süd',
      warranty_until: '2029-09-30',
      warranty_source: 'document',
      receipt_id: null,
    })
  })

  /** The default warranty follows the header's date; a stated one does not move. */
  it('a header date change recomputes default warranties', () => {
    const r = review()
    const moved = { ...r, header: { ...r.header, purchasedOn: '2026-01-31' } }
    expect(purchaseFor(moved, moved.rows[1]!, null)).toMatchObject({
      warranty_until: '2028-01-31',
      warranty_source: 'default',
    })
    expect(purchaseFor(moved, moved.rows[0]!, null).warranty_until).toBe('2029-09-30')
    const none = { ...r, header: { ...r.header, purchasedOn: null } }
    expect(purchaseFor(none, none.rows[1]!, null).warranty_until).toBeNull()
  })
})
