/**
 * The resolve sheet's words, as pure functions.
 *
 * The mirror of `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SheetCopy.kt` and of
 * `ScanViewModel::stripAround`. No JSX on purpose, for the same reason the Kotlin original is
 * outside Compose: a unit test pins the copy the owner reads, instead of a screenshot doing it.
 *
 * Web parity checklist rows R1, R3, R7.
 */

import type { StatusIconName } from '@/components/StatusIcon'

/**
 * Which answer the screen is showing. `{ several: n }` rather than a bare `'several'` because
 * that sentence carries the count — `Resolution.Several` renders `r.matches.size`.
 */
export type LookupState =
  | 'here'
  | 'trashed'
  | 'elsewhere'
  | 'unknown'
  | 'retired'
  | 'failed'
  | { several: number }

/**
 * The state line above the answer (`SheetCopy.kt::resolutionLabel`). It says the state IN
 * ENGLISH: until redesign step 5 the app rendered `Resolution::simpleName`, so somebody looking
 * up a trashed tag read the word "TrashedHere".
 */
export function lookupStateLabel(s: LookupState): string {
  if (typeof s === 'object') return `Found in ${s.several} inventories`
  switch (s) {
    case 'here':
      return 'In this inventory'
    case 'trashed':
      return 'In the trash'
    case 'elsewhere':
      return 'In another inventory'
    case 'unknown':
      return 'This tag is not used yet'
    case 'retired':
      return 'That number is retired'
    case 'failed':
      return 'Could not read that tag'
  }
}

/**
 * The glyph beside the state line (spec section 5: every status carries an icon AND words). A
 * hit here is a success, a read that failed the one error, the trash a warning -- the item is
 * gone unless somebody restores it -- and every other answer plain information.
 */
export function lookupStateIcon(s: LookupState): StatusIconName {
  if (typeof s === 'object') return 'info'
  switch (s) {
    case 'here':
      return 'circle-check'
    case 'trashed':
      return 'triangle-alert'
    case 'failed':
      return 'circle-alert'
    case 'elsewhere':
    case 'unknown':
    case 'retired':
      return 'info'
  }
}

/**
 * The place block's one line when there is no chain to draw (`SheetCopy.kt::notRecordedCopy`).
 * Never a blank line: a headline that cannot be filled in has to say so, and a trashed item's
 * former location is gone for good — the API cannot answer it and deliberately does not.
 */
export function notRecordedCopy(trashed: boolean): string {
  return trashed ? 'Where it was is no longer recorded.' : 'Location not recorded'
}

/**
 * What the place strip is showing (`ScanViewModel::stripAround`). A box shows what is inside it;
 * anything else shows what shares its box, with the thing that was looked up first.
 *
 * Three arms, not the Kotlin four: the app's "Also in the same box" covers a parent its local
 * index has not got yet, and the web reads the parent's name off the item's own `path` in the
 * same response, so there is no state in which it has siblings and no name for where they are.
 */
export function stripHeading(childCount: number, parentName: string | null): string {
  if (childCount > 0) return `Inside this — ${childCount}`
  return parentName === null ? 'Also at the top level' : `Also in ${parentName}`
}
