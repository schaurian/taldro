// Every user-visible string of the Homebox / spreadsheet import, in one place
// (spec docs/superpowers/specs/2026-12-25-homebox-csv-import.md).

import { retryAfterSeconds } from '@/auth/copy'
import { toApiError } from '@/api/errors'
import type { components } from '@/api/schema'

import { onceAMinute } from './importCopy'

type Target = components['schemas']['CsvTarget']

export const TITLE = 'From Homebox or a spreadsheet'
export const HELPER =
  'Choose a Homebox CSV export, or any spreadsheet saved as CSV. Locations become places you can open, and nothing is written until you confirm.'
export const PICK = 'Choose a CSV file'
export const NAME = 'Name of the new inventory'
export const CURRENCY = 'Currency of the prices'
export const PREVIEW = 'Preview'
export const PREVIEW_AGAIN = 'Preview again'
export const PREVIEWING = 'Reading the file…'
export const STALE = 'Settings changed since the preview: preview again before importing.'
export const COLUMNS = 'Columns'
export const SKIP = 'Skip the rows with problems'
export const IMPORTING = 'Importing…'
export const NOT_CSV = 'That file is not a CSV file.'
export const TOO_LARGE = 'That file is larger than this server takes in one import (8 MB).'
export const TOO_MANY = 'That file makes more items than this server allows in one import.'
export const SERVER_BUSY = 'Another import is running on this server. Try again in a moment.'
export const FAILED = 'The import did not finish. Nothing was created.'
export const UNREADABLE = 'That file could not be read.'

export const TARGETS: { value: Target; label: string }[] = [
  { value: 'name', label: 'Name' },
  { value: 'location', label: 'Place (Garage > Shelf > Box)' },
  { value: 'description', label: 'Description' },
  { value: 'notes', label: 'Notes' },
  { value: 'quantity', label: 'Quantity' },
  { value: 'number', label: 'Number' },
  { value: 'labels', label: 'Labels' },
  { value: 'tags', label: 'Scannable tags (NFC/QR)' },
  { value: 'price', label: 'Price' },
  { value: 'currency', label: 'Currency' },
  { value: 'purchased_on', label: 'Purchase date' },
  { value: 'shop', label: 'Shop' },
  { value: 'warranty_until', label: 'Warranty until' },
  { value: 'property', label: 'Property' },
  { value: 'flag', label: 'Yes/no property' },
  { value: 'import_ref', label: 'Row id' },
  { value: 'parent_ref', label: 'Inside the row with id' },
  { value: 'ignore', label: 'Do not import' },
]

function plural(n: number, one: string, many: string): string {
  return `${n} ${n === 1 ? one : many}`
}

/** "Homebox export: 6 items in 6 places." */
export function summary(format: 'homebox' | 'generic', items: number, places: number): string {
  const what = format === 'homebox' ? 'Homebox export' : 'Spreadsheet'
  const made = plural(items, 'item', 'items')
  return places === 0
    ? `${what}: ${made}.`
    : `${what}: ${made} in ${plural(places, 'place', 'places')}.`
}

export function problems(n: number): string {
  return `${plural(n, 'row has a problem', 'rows have a problem')}. Fix the file, or skip ${n === 1 ? 'it' : 'them'}.`
}

export function rowProblem(
  row: number,
  column: string | null | undefined,
  message: string,
): string {
  return column ? `Row ${row}, ${column}: ${message}` : `Row ${row}: ${message}`
}

export function more(n: number): string {
  return `…and ${n} more.`
}

export function importAction(items: number): string {
  return `Import ${plural(items, 'item', 'items')}`
}

export function imported(name: string, items: number, places: number): string {
  return `Imported ${name}: ${plural(items, 'item', 'items')}${places > 0 ? ` in ${plural(places, 'place', 'places')}` : ''}.`
}

export function inside(name: string): string {
  return `inside ${name}`
}

/** The one sentence a refusal earns. A field error is shown as the server worded it. */
export function failure(error: unknown): string {
  const e = toApiError(error)
  switch (e.code) {
    case 'payload_too_large':
      return TOO_LARGE
    case 'unsupported_media_type':
      return NOT_CSV
    case 'validation_failed': {
      const first = e.fieldErrors()[0]
      return first === undefined ? UNREADABLE : `${first.field}: ${first.message}`
    }
    case 'rate_limited':
      return onceAMinute(retryAfterSeconds(e))
    case 'unavailable':
      return SERVER_BUSY
    case 'forbidden':
      return e.objectDetail()?.['reason'] === 'plan_item_limit' ? TOO_MANY : FAILED
    default:
      return FAILED
  }
}
