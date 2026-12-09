import { describe, expect, it } from 'vitest'

import * as copy from '@/routes/receipts/receiptCopy'
import {
  RECEIPT_SPENDING_IDS,
  RECEIPT_WORDS,
  purchaseMonths,
  purchaseWarranty,
  receiptAdd,
  receiptItIs,
  receiptMore,
  receiptNotAdded,
  receiptNotSaved,
  receiptSave,
  warrantyTerm,
  words,
} from '@/routes/receipts/receiptCopy'

/**
 * The table of Decided question 3, verbatim. Android's `ReceiptCopyMappingTest` pins its words
 * against the same ids, so a string changed here goes red there rather than drifting.
 * Mutation: change any text in `RECEIPT_WORDS` -> the equality below fails naming the id.
 */
const TABLE: Record<string, string> = {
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
  'receipt.unavailable': "Receipts aren't available on this server.",
  'receipt.kindUnavailable': "This server doesn't read this kind of receipt.",
  'receipt.tooLarge': 'This file is too large to read.',
  'receipt.tooLong': 'This text is too long to read.',
  'receipt.wrongFile': 'Only a photo, a PDF or text can be read as a receipt.',
  'receipt.noInventory': 'There is no inventory you can add to.',
}

describe('the receipt wording table', () => {
  it('has every id with its exact text, and nothing else', () => {
    expect(Object.keys(RECEIPT_WORDS).sort()).toEqual(Object.keys(TABLE).sort())
    for (const [id, text] of Object.entries(TABLE)) {
      expect(RECEIPT_WORDS[id], id).toBe(text)
    }
  })

  /** The constants are the table, not a second copy of the words. */
  it('is what the constants and functions render', () => {
    expect(copy.RECEIPT_ENTRY).toBe(TABLE['receipt.entry'])
    expect(copy.RECEIPT_READ).toBe(TABLE['receipt.read'])
    expect(copy.RECEIPT_KEEP).toBe(TABLE['receipt.keep'])
    expect(copy.PURCHASE_ADD).toBe(TABLE['purchase.add'])
    expect(receiptNotAdded(3)).toBe('Not added (3)')
    expect(receiptMore(40)).toBe('Only the first 40 lines were read.')
    expect(receiptSave(2)).toBe('Save 2')
    expect(receiptNotSaved('No network')).toBe('Not saved: No network')
    expect(receiptAdd('Bohrmaschine')).toBe('Add Bohrmaschine')
    expect(purchaseWarranty('4 Mar 2028')).toBe('Warranty until 4 Mar 2028')
    expect(purchaseMonths(24)).toBe('24 months')
  })

  /**
   * Review r1, #20: the default warranty read "120 months". Whole years are years; a term that
   * is not one (6, 18) stays in months, and 0 is None.
   * Mutation: return `purchaseMonths(months)` for every term -> 24 reads "24 months".
   */
  it('words a warranty term in years when it is whole years', () => {
    expect(warrantyTerm(0)).toBe('None')
    expect(warrantyTerm(6)).toBe('6 months')
    expect(warrantyTerm(12)).toBe('1 year')
    expect(warrantyTerm(18)).toBe('18 months')
    expect(warrantyTerm(24)).toBe('2 years')
    expect(warrantyTerm(120)).toBe('10 years')
  })

  /** With an empty path the sentence ends at the name: "in " with nothing after it says nothing. */
  it('names where an item is, and only when it is in something', () => {
    expect(receiptItIs('Bohrmaschine', [])).toBe('It is: Bohrmaschine')
    expect(
      receiptItIs('Bohrmaschine', [
        { id: 'a', name: 'Garage' },
        { id: 'b', name: 'Regal A' },
      ]),
    ).toBe('It is: Bohrmaschine, in Garage › Regal A')
  })

  it('refuses an id the table does not have', () => {
    expect(() => words('receipt.nope')).toThrow('no receipt wording for receipt.nope')
  })

  /** Every control that spends says AI; the seven are the ones `ai/copy.ts` joins. */
  it('marks the seven spending controls and each says AI', () => {
    expect(RECEIPT_SPENDING_IDS).toHaveLength(7)
    for (const id of RECEIPT_SPENDING_IDS) expect(RECEIPT_WORDS[id], id).toMatch(/\bAI\b/)
  })
})
