/**
 * Duplicate detection on the New item form (#378): what to ask, which answer may show, and what
 * **Add** would add. Pure, so each rule is one function with its own test.
 */
import type { ItemForm } from '@/api/patch'
import type { DuplicateMatch, DuplicateProbe } from '@/api/types'

/** The words settle for this long before the form asks; a tag asks at once. */
export const DUPLICATE_DEBOUNCE_MS = 500
/** Below this many characters a name alone asks nothing: "Bo" is half the inventory. */
export const MIN_NAME_CHARS = 3

/**
 * **Add** hands the count to the item's screen in the router's own `state`, which shows the
 * added line with **Undo** (Decided question 11). Declared here so both ends compile against
 * one name.
 */
declare module '@tanstack/react-router' {
  interface HistoryState {
    added?: number
  }
}

/** One answer, tagged with the probe it answers (`probeKey`). */
export type DuplicateHint = { for: string; matches: DuplicateMatch[] }

/**
 * What the form asks about, or `null` for nothing worth asking. A probe's tags are the form's
 * tags plus its custom number when one is typed (Decided question 6: numbers and tags share one
 * namespace, so a typed number held elsewhere is a tag match).
 */
export function duplicateProbe(
  form: Pick<ItemForm, 'name' | 'description' | 'properties' | 'tags' | 'number'>,
): DuplicateProbe | null {
  const name = form.name.trim()
  const number = form.number.trim()
  const tags =
    number !== '' && !form.tags.includes(number) ? [...form.tags, number] : [...form.tags]
  if (name.length < MIN_NAME_CHARS && tags.length === 0) return null
  return { name, description: form.description.trim(), properties: form.properties, tags }
}

/**
 * The identity of a probe, field order fixed: the request an answer was asked for and the form's
 * current probe are compared by this, never by object identity.
 */
export function probeKey(p: DuplicateProbe): string {
  return JSON.stringify([p.name, p.description ?? '', p.properties ?? {}, p.tags ?? []])
}

/**
 * The rows to draw: none unless the answer is to exactly what the form holds now (Decided
 * question 10 -- a hint for words the form no longer holds would point at the wrong thing), and
 * never one the person said is not the same.
 */
export function visibleMatches(
  answer: DuplicateHint | undefined,
  current: string,
  dismissed: ReadonlySet<string>,
): DuplicateMatch[] {
  if (answer === undefined || answer.for !== current) return []
  return answer.matches.filter((m) => !dismissed.has(m.id))
}

/** What **Add** would add, or `null` for no **Add**: the API offers it and the form has some. */
export function addCount(m: DuplicateMatch, quantity: number): number | null {
  return m.add_offer && quantity >= 1 ? quantity : null
}
