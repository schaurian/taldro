// Every user-visible string of the import, in one place, so the Android lane has one file to
// diff against and the two products cannot drift into saying different things about the same
// failure. The "Exact copy" table of `docs/superpowers/plans/2026-09-21-import-manifest-then-photos.md`
// is this file in Markdown; a change here is a change to that table and to `ImportCopy.kt` with it.

import { retryAfterSeconds } from '@/auth/copy'
import type { ApiError } from '@/api/errors'
import { toApiError } from '@/api/errors'
import { planRefusalLine } from '@/plan/copy'

import { REASONS } from './photoLoop'
import type { Reason, Tally } from './photoLoop'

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
  'The items in that file come to more than this server takes in one import (12 MB).'
export const NOT_A_ZIP = 'That file is not a zip archive.'
export const NOT_AN_EXPORT = 'That zip is not a taldro export.'
export const TOO_NEW = 'That export was made by a newer version of taldro than this server runs.'
export const SERVER_BUSY = 'Another import is running on this server. Try again in a moment.'
export const TOO_MANY_ITEMS = 'That export has more items than this server allows in one inventory.'
export const FAILED = 'The import did not finish.'
export const STAY = 'Leaving pauses the upload; you can continue later with the same file.'
export const CONTINUE = 'Continue uploading photos'
export const FORGET = 'Stop uploading photos'

export function damaged(detail: string): string {
  return `That export file is damaged: ${detail}`
}

/** `1 item`, `3 items`: the one plural rule of this table, and Android's `ImportCopy.count`. */
export function count(n: number, one: string, many: string): string {
  return n === 1 ? `1 ${one}` : `${n} ${many}`
}

export function done(name: string, items: number, tally: Tally): string {
  const made = `Imported ${name}: ${count(items, 'item', 'items')}`
  if (tally.expected === 0) return `${made}.`
  return `${made}, ${tally.arrived} of ${count(tally.expected, 'photo', 'photos')}.`
}

export function missed(reason: Reason, n: number): string {
  const one = n === 1
  switch (reason) {
    case 'trashed':
      return one
        ? '1 photo belongs to an item in the trash and was not brought across.'
        : `${n} photos belong to items in the trash and were not brought across.`
    case 'tooLarge':
      return one
        ? '1 photo is larger than this server accepts.'
        : `${n} photos are larger than this server accepts.`
    case 'unsupported':
      return one
        ? '1 photo is in a format this server does not store.'
        : `${n} photos are in a format this server does not store.`
    case 'unreadable':
      return one
        ? '1 photo could not be read from the file.'
        : `${n} photos could not be read from the file.`
    case 'gone':
      return one
        ? '1 photo was not uploaded because its item was deleted in the meantime.'
        : `${n} photos were not uploaded because their items were deleted in the meantime.`
  }
}

/** What arrived, then why the rest did not, in the order `REASONS` gives -- only what happened. */
export function summary(name: string, items: number, tally: Tally): string {
  const why = REASONS.filter((r) => tally.missed[r] > 0).map((r) => missed(r, tally.missed[r]))
  return [done(name, items, tally), ...why].join(' ')
}

export function uploading(at: number, total: number): string {
  return `Uploading photos: ${at} of ${total}.`
}

export function paused(at: number, total: number): string {
  return `The photo upload paused at ${at} of ${total}: the connection dropped or the server was busy.`
}

export function pending(name: string): string {
  return `Photos for ${name} are not all uploaded yet. Choose the file it was imported from to continue.`
}

export function wrongFile(name: string): string {
  return `That is not the file ${name} was imported from.`
}

export function stoppedNoAccess(name: string): string {
  return `The photo upload stopped: you can no longer change ${name}.`
}

export function stoppedGone(name: string): string {
  return `The photo upload stopped: ${name} is gone, or you are no longer a member of it.`
}

/** Web only: Android closes onto the inventory itself when the run ends. */
export function openInventory(name: string): string {
  return `Open ${name}`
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
