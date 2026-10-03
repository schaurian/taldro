import type { Purchase, PurchaseWrite, WarrantySource } from '@/api/types'
import { minorToText, textToMinor } from '@/routes/receipts/money'
import { defaultWarranty } from '@/routes/receipts/warranty'

/**
 * **Add by hand** after a failed read (#377) opens New item with the Purchase section open and
 * whatever is known prefilled -- in the router's `state`, like a find's draft, never the URL.
 */
declare module '@tanstack/react-router' {
  interface HistoryState {
    receiptPurchase?: PurchaseWrite
  }
}

/**
 * The Purchase section's form (#377, *Purchase fields, without AI*), as text the way it is
 * typed. Pure, so the money and the warranty rule are provable without a page.
 */
export interface PurchaseDraft {
  price: string
  currency: string
  date: string
  shop: string
  warrantyUntil: string
  /** Where `warrantyUntil` came from; `manual` once a person typed it. */
  warrantySource: WarrantySource | null
  receiptId: string | null
}

export function draftOf(
  p: Purchase | PurchaseWrite | null | undefined,
  currency = 'EUR',
): PurchaseDraft {
  const cur = p?.currency ?? currency
  return {
    price: minorToText(p?.price_minor ?? null, cur),
    currency: cur,
    date: p?.purchased_on ?? '',
    shop: p?.shop ?? '',
    warrantyUntil: p?.warranty_until ?? '',
    warrantySource: p?.warranty_source ?? null,
    receiptId: p?.receipt_id ?? null,
  }
}

/** A date entered with no warranty set: the inventory's default from it (Decided question 12). */
export function withDate(d: PurchaseDraft, date: string, months: number): PurchaseDraft {
  const next = { ...d, date }
  if (d.warrantyUntil !== '' && d.warrantySource !== 'default') return next
  const w = defaultWarranty(date === '' ? null : date, months)
  return { ...next, warrantyUntil: w?.until ?? '', warrantySource: w === null ? null : w.source }
}

/** The warranty typed by hand: its source is `manual`, and empty clears both. */
export function withWarranty(d: PurchaseDraft, until: string): PurchaseDraft {
  return { ...d, warrantyUntil: until, warrantySource: until === '' ? null : 'manual' }
}

/** The whole write, or `null` while the price is not an amount. */
export function writeOf(d: PurchaseDraft): PurchaseWrite | null {
  const price = textToMinor(d.price, d.currency)
  if (price === undefined) return null
  const shop = d.shop.trim()
  return {
    price_minor: price,
    currency: price === null ? null : d.currency,
    purchased_on: d.date === '' ? null : d.date,
    shop: shop === '' ? null : shop,
    warranty_until: d.warrantyUntil === '' ? null : d.warrantyUntil,
    warranty_source: d.warrantyUntil === '' ? null : (d.warrantySource ?? 'manual'),
    receipt_id: d.receiptId,
  }
}

/** Nothing typed: a New item form with an untouched section sends no purchase at all. */
export function isEmpty(d: PurchaseDraft): boolean {
  return d.price.trim() === '' && d.date === '' && d.shop.trim() === '' && d.warrantyUntil === ''
}
