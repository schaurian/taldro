/**
 * THE wording table of "where does this belong?" (#374), for BOTH clients. Android's `PlaceCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt`) maps onto these ids one to
 * one and writes nothing of its own; `PlaceCopyMappingTest.kt` asserts it.
 *
 * Nothing here says "AI": a placement calls no provider and spends nothing, and the naming rule
 * of 2026-09-22 keeps "AI" for the controls that do.
 */
import type { PathEntry, Placement } from '@/api/types'

/** `place.label` — the row's name. */
export const PLACE_LABEL = 'Goes in'
/** `place.top` — the place that is no box. The same words as the picker's own row. */
export const PLACE_TOP = 'Top level'
/** `place.change` */
export const PLACE_CHANGE = 'Change'
/** `place.newest` — the reason under a place chosen by rule 3. */
export const PLACE_NEWEST = 'The newest box in this inventory'
/** `place.pickTitle` */
export const PLACE_PICK_TITLE = 'Where does it go?'
/** `place.pickSearch` — the literal `ItemPicker` already renders, recorded so Android says it too. */
export const PLACE_PICK_SEARCH = 'Search for the destination'
/** `place.pickConfirm` — `ItemPicker` appends ` — <name>` once something is picked. */
export const PLACE_PICK_CONFIRM = 'Put it here'

/** `place.likes` */
export function placeLikes(likes: number, of: number): string {
  return likes === of
    ? `All ${of} things most like this are in it`
    : `${likes} of the ${of} things most like this are in it`
}

/** `place.topLikes` */
export function placeTopLikes(likes: number, of: number): string {
  return likes === of
    ? `All ${of} things most like this are not in a box`
    : `${likes} of the ${of} things most like this are not in a box`
}

/** `place.path` — the box's ancestors, root first. */
export function placePath(path: readonly PathEntry[]): string {
  return path.map((p) => p.name).join(' › ')
}

/** The one line under the place: which rule chose it. */
export function placeReason(s: Placement): string {
  switch (s.rule) {
    case 'likes':
      return placeLikes(s.likes, s.of)
    case 'top':
      return placeTopLikes(s.likes, s.of)
    case 'newest':
      return PLACE_NEWEST
  }
}

/** Every sentence this feature can put on screen, for the naming test. */
export const PLACE_WORDS: readonly string[] = [
  PLACE_LABEL,
  PLACE_TOP,
  PLACE_CHANGE,
  PLACE_NEWEST,
  PLACE_PICK_TITLE,
  PLACE_PICK_SEARCH,
  PLACE_PICK_CONFIRM,
  placeLikes(2, 3),
  placeLikes(3, 3),
  placeTopLikes(2, 3),
  placeTopLikes(3, 3),
]
