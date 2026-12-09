import type { PathEntry } from '@/api/types'
import { placePath } from '@/routes/items/placeCopy'

/**
 * THE wording table for receipt intake (#377), for BOTH clients.
 *
 * Plan `2026-10-02-receipt-intake.md`, Decided question 3: Android's `ReceiptCopy` maps onto
 * these ids one by one and writes no wording of its own; `ReceiptCopyMappingTest.kt` pins it.
 * `RECEIPT_WORDS` is the table as data -- the id, and the text with its `{placeholders}` -- so
 * the other client can be checked against it without reading a component. The constants and
 * functions below are what the components render, and `receiptCopy.test.ts` proves they are the
 * table and not a second copy of it.
 *
 * Every control that spends an AI action contains "AI" (owner rule, 2026-09-22); those seven
 * are also in `AI_SPENDING_CONTROLS` in `ai/copy.ts`.
 */
export const RECEIPT_WORDS: Readonly<Record<string, string>> = Object.freeze({
  // --- the spec's rows ---
  'receipt.entry': 'AI read a receipt',
  'receipt.entryItem': 'AI add receipt',
  'receipt.entryHere': 'AI add from receipt here',
  'receipt.mode': 'Receipt (AI)',
  'receipt.share': 'Read receipt (AI)',
  'receipt.read': 'Read with AI',
  'receipt.tryAgain': 'Try again (AI)',
  'receipt.privacy':
    "The whole receipt is sent to the AI provider, including what is printed on it, such as your card's last digits.",
  'receipt.long': 'Fit the shop, the date and the lines you want.',
  'receipt.pick': 'Choose a photo or PDF',
  'receipt.paste': 'Paste the text',
  'receipt.pasteHint': 'An order confirmation, copied from the email.',
  'receipt.waiting': 'Reading the receipt… up to a minute.',
  'receipt.stopped': 'Stopped. If the receipt had already reached the AI, the action is used.',
  'receipt.shop': 'Shop',
  'receipt.date': 'Date',
  'receipt.currency': 'Currency',
  'receipt.total': 'Total',
  'receipt.askDate': 'When was this bought?',
  'receipt.askCurrency': 'Which currency?',
  'receipt.goesIn': 'Goes in',
  'receipt.notAdded': 'Not added ({n})',
  'receipt.itIs': 'It is: {name}, in {path}',
  'receipt.itIsTop': 'It is: {name}',
  'receipt.newItem': 'New item',
  'receipt.keep': 'Keep the receipt',
  'receipt.keepHint': 'Editors and owners of this inventory can open it.',
  'receipt.totals': "The lines don't add up to the total — check the prices.",
  'receipt.more': 'Only the first {n} lines were read.',
  'receipt.nothing': 'Nothing here to add: food, deposits and services are left out.',
  'receipt.notReceipt': 'This does not look like a receipt or an order confirmation.',
  'receipt.attachAnyway': 'Attach as receipt anyway',
  'receipt.headerOnly': 'Shop, date and total were read. Lines are not read from photos yet.',
  'receipt.failed': 'No receipt read this time.',
  'receipt.byHand': 'Add by hand',
  'receipt.noText': 'This PDF is a scan. Photograph the receipt instead.',
  'receipt.save': 'Save {n}',
  'receipt.saved': 'Saved',
  'receipt.notSaved': 'Not saved: {reason}',
  'receipt.retry': 'Retry',
  'receipt.limit': 'The item limit is reached. The rest were not saved.',
  'receipt.discard': 'Discard this receipt? The AI action is already used.',
  'receipt.discardYes': 'Discard',
  'receipt.keepEditing': 'Keep editing',
  'receipt.whichInventory': 'Which inventory?',
  'purchase.title': 'Purchase',
  'purchase.add': 'Add purchase details',
  'purchase.price': 'Price',
  'purchase.date': 'Purchase date',
  'purchase.shop': 'Shop',
  'purchase.warrantyUntil': 'Warranty until',
  'purchase.warranty': 'Warranty until {date}',
  'purchase.warrantyDefault': 'default',
  'purchase.warrantyDocument': 'from the receipt',
  'purchase.receipt': 'Receipt',
  'purchase.attach': 'Attach receipt',
  'purchase.deleteReceipt': 'Delete receipt',
  'purchase.deleteConfirm': 'Delete the receipt? The purchase details stay.',
  'purchase.defaultWarranty': 'Default warranty',
  'purchase.months': '{n} months',
  'purchase.year': '1 year',
  'purchase.years': '{n} years',
  'purchase.none': 'None',
  'purchase.defaultHint': 'Used when a receipt states no warranty.',
  // --- the strings the flow needs that the spec's table does not name ---
  'receipt.title': 'Receipt',
  'receipt.back': 'Back',
  'receipt.name': 'Name',
  'receipt.quantity': 'Quantity',
  'receipt.unitPrice': 'Unit price',
  'receipt.add': 'Add {name}',
  'receipt.lines': 'Lines on the receipt',
  'receipt.importMissed': '{n} receipts could not be attached.',
  'purchase.currency': 'Currency',
  'purchase.edit': 'Edit purchase',
  'purchase.save': 'Save purchase',
  'purchase.cancel': 'Cancel',
  'purchase.remove': 'Remove purchase details',
  'purchase.receiptFile': 'Receipt file',
  'purchase.saveDefault': 'Save default warranty',
  // --- why a receipt shared from another app is refused before anything is sent (Android) ---
  'receipt.unavailable': "Receipts aren't available on this server.",
  'receipt.kindUnavailable': "This server doesn't read this kind of receipt.",
  'receipt.tooLarge': 'This file is too large to read.',
  'receipt.tooLong': 'This text is too long to read.',
  'receipt.wrongFile': 'Only a photo, a PDF or text can be read as a receipt.',
  'receipt.noInventory': 'There is no inventory you can add to.',
})

/** The table's text for `id`, with each `{key}` replaced. Throws on an id the table lacks. */
export function words(id: string, values: Readonly<Record<string, string | number>> = {}): string {
  const text = RECEIPT_WORDS[id]
  if (text === undefined) throw new Error(`no receipt wording for ${id}`)
  return text.replace(/\{(\w+)\}/g, (m, k: string) => (k in values ? String(values[k]) : m))
}

const w = (id: string): string => words(id)

export const RECEIPT_ENTRY = w('receipt.entry')
export const RECEIPT_ENTRY_ITEM = w('receipt.entryItem')
export const RECEIPT_ENTRY_HERE = w('receipt.entryHere')
export const RECEIPT_MODE = w('receipt.mode')
export const RECEIPT_SHARE = w('receipt.share')
export const RECEIPT_READ = w('receipt.read')
export const RECEIPT_TRY_AGAIN = w('receipt.tryAgain')
export const RECEIPT_PRIVACY = w('receipt.privacy')
export const RECEIPT_LONG = w('receipt.long')
export const RECEIPT_PICK = w('receipt.pick')
export const RECEIPT_PASTE = w('receipt.paste')
export const RECEIPT_PASTE_HINT = w('receipt.pasteHint')
export const RECEIPT_WAITING = w('receipt.waiting')
export const RECEIPT_STOPPED = w('receipt.stopped')
export const RECEIPT_SHOP = w('receipt.shop')
export const RECEIPT_DATE = w('receipt.date')
export const RECEIPT_CURRENCY = w('receipt.currency')
export const RECEIPT_TOTAL = w('receipt.total')
export const RECEIPT_ASK_DATE = w('receipt.askDate')
export const RECEIPT_ASK_CURRENCY = w('receipt.askCurrency')
export const RECEIPT_GOES_IN = w('receipt.goesIn')
export const RECEIPT_NEW_ITEM = w('receipt.newItem')
export const RECEIPT_KEEP = w('receipt.keep')
export const RECEIPT_KEEP_HINT = w('receipt.keepHint')
export const RECEIPT_TOTALS = w('receipt.totals')
export const RECEIPT_NOTHING = w('receipt.nothing')
export const RECEIPT_NOT_RECEIPT = w('receipt.notReceipt')
export const RECEIPT_ATTACH_ANYWAY = w('receipt.attachAnyway')
export const RECEIPT_HEADER_ONLY = w('receipt.headerOnly')
export const RECEIPT_FAILED = w('receipt.failed')
export const RECEIPT_BY_HAND = w('receipt.byHand')
export const RECEIPT_NO_TEXT = w('receipt.noText')
export const RECEIPT_SAVED = w('receipt.saved')
export const RECEIPT_RETRY = w('receipt.retry')
export const RECEIPT_LIMIT = w('receipt.limit')
export const RECEIPT_DISCARD = w('receipt.discard')
export const RECEIPT_DISCARD_YES = w('receipt.discardYes')
export const RECEIPT_KEEP_EDITING = w('receipt.keepEditing')
export const RECEIPT_WHICH_INVENTORY = w('receipt.whichInventory')
export const RECEIPT_TITLE = w('receipt.title')
export const RECEIPT_BACK = w('receipt.back')
export const RECEIPT_NAME = w('receipt.name')
export const RECEIPT_QUANTITY = w('receipt.quantity')
export const RECEIPT_UNIT_PRICE = w('receipt.unitPrice')
export const RECEIPT_LINES = w('receipt.lines')

export const PURCHASE_TITLE = w('purchase.title')
export const PURCHASE_ADD = w('purchase.add')
export const PURCHASE_PRICE = w('purchase.price')
export const PURCHASE_DATE = w('purchase.date')
export const PURCHASE_SHOP = w('purchase.shop')
export const PURCHASE_WARRANTY_UNTIL = w('purchase.warrantyUntil')
export const PURCHASE_WARRANTY_DEFAULT = w('purchase.warrantyDefault')
export const PURCHASE_WARRANTY_DOCUMENT = w('purchase.warrantyDocument')
export const PURCHASE_RECEIPT = w('purchase.receipt')
export const PURCHASE_ATTACH = w('purchase.attach')
export const PURCHASE_DELETE_RECEIPT = w('purchase.deleteReceipt')
export const PURCHASE_DELETE_CONFIRM = w('purchase.deleteConfirm')
export const PURCHASE_DEFAULT_WARRANTY = w('purchase.defaultWarranty')
export const PURCHASE_NONE = w('purchase.none')
export const PURCHASE_DEFAULT_HINT = w('purchase.defaultHint')
export const PURCHASE_CURRENCY = w('purchase.currency')
export const PURCHASE_EDIT = w('purchase.edit')
export const PURCHASE_SAVE = w('purchase.save')
export const PURCHASE_CANCEL = w('purchase.cancel')
export const PURCHASE_REMOVE = w('purchase.remove')
export const PURCHASE_RECEIPT_FILE = w('purchase.receiptFile')
export const PURCHASE_SAVE_DEFAULT = w('purchase.saveDefault')
/**
 * The terms the settings offer, stored in months (the API's unit); 0 is **None**. Shown in years
 * from 12 on (design review r1, #20: "120 months"); 6 months stays, it is a real term for used
 * goods. A stored value that is not on the list (18) is still offered, as `warrantyTerm` words it.
 */
export const WARRANTY_TERMS = [0, 6, 12, 24, 36, 48, 60, 72, 84, 96, 108, 120] as const

export const receiptNotAdded = (n: number): string => words('receipt.notAdded', { n })
/** `receipt.itIs`: the item a line attaches to, with where it is; no path at the top level. */
export function receiptItIs(name: string, path: readonly PathEntry[]): string {
  const where = placePath(path)
  return where === ''
    ? words('receipt.itIsTop', { name })
    : words('receipt.itIs', { name, path: where })
}
/** `{n}` is `ai.receipt_inputs.max_lines`. */
export const receiptMore = (n: number): string => words('receipt.more', { n })
export const receiptSave = (n: number): string => words('receipt.save', { n })
export const receiptNotSaved = (reason: string): string => words('receipt.notSaved', { reason })
export const receiptAdd = (name: string): string => words('receipt.add', { name })
export const receiptImportMissed = (n: number): string => words('receipt.importMissed', { n })
export const purchaseWarranty = (date: string): string => words('purchase.warranty', { date })
export const purchaseMonths = (n: number): string => words('purchase.months', { n })
/** A warranty term in the unit people say it in: whole years as years, the rest as months. */
export function warrantyTerm(months: number): string {
  if (months === 0) return PURCHASE_NONE
  if (months % 12 !== 0) return purchaseMonths(months)
  return months === 12 ? words('purchase.year', {}) : words('purchase.years', { n: months / 12 })
}

/**
 * The receipt controls that spend an AI action, by table id. Joined into `AI_SPENDING_CONTROLS`
 * in `ai/copy.ts`, all on `ai/receipt`.
 */
export const RECEIPT_SPENDING_IDS = [
  'receipt.entry',
  'receipt.entryItem',
  'receipt.entryHere',
  'receipt.mode',
  'receipt.share',
  'receipt.read',
  'receipt.tryAgain',
] as const
