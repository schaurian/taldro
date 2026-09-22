// Every user-visible string of the import, in one place, so the Android lane has one file to
// diff against and the two products cannot drift into saying different things about the same
// failure. The "Exact copy" table of `docs/superpowers/plans/2026-09-18-import.md` is this file
// in Markdown; a change here is a change to that table and to `ImportCopy.kt` with it.

import { retryAfterSeconds } from '@/auth/copy'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import { planRefusalLine } from '@/plan/copy'

export const TITLE = 'Import'
export const ACTION = 'Import an inventory'
export const HELPER =
  'Restore a zip made by Export inventory, from this server or another one. It becomes a new inventory that only you are in.'
export const MEMBERS_NOTE = 'Other members are not brought across; you become the owner.'
export const PICK = 'Choose a file'
export const BUSY = 'Importing…'
export const WORKING = 'Reading the file and building the inventory. This can take a few minutes.'
export const CANCELLED = 'No file chosen.'
export const NOTHING_KEPT = 'Nothing was created — an import is all or nothing.'
export const TOO_LARGE =
  'That file is larger than this server accepts for an import. The limit is 100 MB.'
export const NOT_A_ZIP = 'That file is not a zip archive.'
export const NOT_AN_EXPORT = 'That zip is not a taldro export.'
export const TOO_NEW = 'That export was made by a newer version of taldro than this server runs.'
export const SERVER_BUSY = 'Another import is running on this server. Try again in a moment.'
export const TOO_MANY_ITEMS = 'That export has more items than this server allows in one inventory.'
export const FAILED = 'The import did not finish.'

export function damaged(detail: string): string {
  return `That export file is damaged: ${detail}`
}

export function done(name: string, items: number, photos: number): string {
  return `Imported ${name}: ${items} items, ${photos} photos.`
}

/**
 * `null`, or a number the server did not send, is "shortly": a countdown from nothing is worse
 * than no countdown, and so is a countdown from zero -- the value is whole seconds and a limiter
 * that has just elapsed reports 0, which reads "try again in 0 seconds".
 *
 * Character for character `AuthCopy.whenAgain` on Android, singular at one included: the copy
 * table names that function as the mapping, so "in 1 seconds" would be a drift, not a shortcut.
 */
export function whenAgain(seconds: number | null): string {
  if (seconds === null || seconds <= 0) return 'shortly'
  return seconds === 1 ? 'in 1 second' : `in ${seconds} seconds`
}

export function onceAMinute(seconds: number | null): string {
  return `You can import once a minute. Try again ${whenAgain(seconds)}.`
}

/**
 * One API failure, one sentence, plus the promise a person actually wants after a failure.
 *
 * It branches on the error `code` and, for a 422, on the `field` -- `format` and `version` are
 * the two the API guarantees, and every other field is an archive entry name worth showing. It
 * never renders the API's own message: this panel's whole point is the sentence above, and
 * "entry 12: invalid utf-8 in name" is not one.
 */
export function importFailure(error: unknown): string {
  const e: ApiError = toApiError(error)
  const first = e.fieldErrors()[0]
  let sentence: string
  switch (e.code) {
    case 'payload_too_large':
      sentence = TOO_LARGE
      break
    case 'unsupported_media_type':
      sentence = NOT_A_ZIP
      break
    case 'validation_failed':
      if (first?.field === 'format') sentence = NOT_AN_EXPORT
      else if (first?.field === 'version') sentence = TOO_NEW
      else if (first !== undefined) sentence = damaged(`${first.field}: ${first.message}`)
      else sentence = NOT_AN_EXPORT
      break
    case 'rate_limited':
      sentence = onceAMinute(retryAfterSeconds(e))
      break
    case 'unavailable':
      sentence = SERVER_BUSY
      break
    case 'forbidden':
      // `plan_item_limit` is this SERVER's cap on one import, worded as it always was.
      // `plan_items_exceeded` is the PLAN's limit, refused for what the archive would add
      // (#186); its sentence says how much that is and how much room there is. Anything else --
      // a read-only token -- is `FAILED`, which does not claim the file is at fault.
      sentence =
        e.objectDetail()?.['reason'] === 'plan_item_limit'
          ? TOO_MANY_ITEMS
          : (planRefusalLine(e) ?? FAILED)
      break
    default:
      sentence = FAILED
  }
  return `${sentence} ${NOTHING_KEPT}`
}
