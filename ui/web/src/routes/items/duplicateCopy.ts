/**
 * THE wording table of duplicate detection (#378), for BOTH clients. Android's `DuplicateCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/Duplicates.kt`) maps onto these ids one to
 * one and writes no wording of its own; `DuplicateCopyMappingTest.kt` pins it.
 *
 * Nothing here says "AI": asking whether something is already here calls no provider and spends
 * nothing, and the naming rule of 2026-09-22 keeps "AI" for the controls that do.
 */
import type { DuplicateSignal, PathEntry } from '@/api/types'

/** `dup.same` — the lead for a `tag` or `serial` match: it IS that thing. */
export const DUP_SAME = 'You already have this:'
/** `dup.product` — the lead for a `barcode` match: the same product, maybe another one of it. */
export const DUP_PRODUCT = 'You already have one of these:'
/** `dup.maybe` — the lead for a `name` or `meaning` match. */
export const DUP_MAYBE = 'You may already have this:'
/** `dup.open` */
export const DUP_OPEN = 'Open'
/** `dup.dismiss` — the ✕'s accessible label. */
export const DUP_DISMISS = 'Not the same'
/** `dup.undo` */
export const DUP_UNDO = 'Undo'

/** The path separator is placement's (`placePath`, `PlaceCopy.path`). */
const SEPARATOR = ' › '

/** `dup.where` — `Bohrmaschine, in Garage › Regal A`; at the top level just the name. */
export function dupWhere(name: string, path: readonly PathEntry[]): string {
  return path.length === 0 ? name : `${name}, in ${path.map((p) => p.name).join(SEPARATOR)}`
}

/** `dup.add` — `Add 1 to it`, `Add 12 to it`. */
export function dupAdd(n: number): string {
  return `Add ${n} to it`
}

/** `dup.added` — the line on the item's screen after **Add**. */
export function dupAdded(name: string): string {
  return `Added to ${name}`
}

/** `dup.undone` */
export function dupUndone(name: string): string {
  return `${name} is back as it was`
}

/** `dup.addFailed` — under the row; the form is untouched. */
export function dupAddFailed(name: string): string {
  return `Could not add to ${name}. Nothing was changed.`
}

/** `dup.undoFailed` */
export function dupUndoFailed(name: string): string {
  return `Could not undo. ${name} keeps the new quantity.`
}

/** The lead, by signal: `tag`, `serial` → same; `barcode` → product; `name`, `meaning` → maybe. */
export function dupLead(signal: DuplicateSignal): string {
  switch (signal) {
    case 'tag':
    case 'serial':
      return DUP_SAME
    case 'barcode':
      return DUP_PRODUCT
    case 'name':
    case 'meaning':
      return DUP_MAYBE
  }
}

/** Every sentence this feature can put on screen, for the naming test. */
export const DUP_WORDS: readonly string[] = [
  DUP_SAME,
  DUP_PRODUCT,
  DUP_MAYBE,
  DUP_OPEN,
  DUP_DISMISS,
  DUP_UNDO,
  dupWhere('Bohrmaschine', [
    { id: '1', name: 'Garage' },
    { id: '2', name: 'Regal A' },
  ]),
  dupWhere('Bohrmaschine', []),
  dupAdd(1),
  dupAdd(12),
  dupAdded('Bohrmaschine'),
  dupUndone('Bohrmaschine'),
  dupAddFailed('Bohrmaschine'),
  dupUndoFailed('Bohrmaschine'),
  ...(['tag', 'serial', 'barcode', 'name', 'meaning'] as const).map(dupLead),
]
