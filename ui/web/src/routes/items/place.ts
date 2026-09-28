/**
 * Where a new item will be created, and whether anything may still change that (#374).
 *
 * Pure, so the two rules that matter are provable without a page: a place the form OPENED with
 * is never replaced, and a place the person PICKED is never replaced. Both are the one field
 * `pinned`; `applySuggestion` reads nothing else to decide.
 */
import type { ItemForm } from '@/api/patch'
import type { PathEntry, PlacementAnswer, PlacementRequest } from '@/api/types'

import { placeReason } from './placeCopy'

export interface Place {
  /** Where the item will be created. `null` is the top level. */
  parentId: string | null
  /** The box's name for the row; `null` draws Top level. */
  name: string | null
  /** The box's ancestors, root first; only a suggestion carries them. */
  path: readonly PathEntry[]
  /** Why this place, in words; only a suggestion has one. */
  reason: string | null
  /** Given when the form opened, or picked since: no answer replaces it. */
  pinned: boolean
  /** Given when the form opened: the row is not drawn (the title says "New item here"). */
  fixed: boolean
}

/** Fewer words than this and nothing is asked: two letters are not a kind of thing. */
export const MIN_CHARS = 3
/** One settled pause in typing. */
export const PLACEMENT_DEBOUNCE_MS = 500

/** `root` is the top-level list's own New item: the same open form as no parent at all. */
export function initialPlace(parent?: string): Place {
  const open = parent === undefined || parent === 'root'
  return {
    parentId: open ? null : parent,
    name: null,
    path: [],
    reason: null,
    pinned: !open,
    fixed: !open,
  }
}

export function applySuggestion(p: Place, answer: PlacementAnswer | undefined): Place {
  const s = answer?.suggestion
  if (p.pinned || s === undefined || s === null) return p
  const box = s.place ?? null
  return {
    ...p,
    parentId: box === null ? null : box.id,
    name: box === null ? null : box.name,
    path: box === null ? [] : box.path,
    reason: placeReason(s),
  }
}

/** The person's choice from the picker. `id` null is the top level. */
export function choose(p: Place, id: string | null, name: string | null): Place {
  return {
    ...p,
    parentId: id,
    name: id === null ? null : name,
    path: [],
    reason: null,
    pinned: true,
  }
}

export function placementBody(
  form: Pick<ItemForm, 'name' | 'description' | 'properties'>,
): PlacementRequest | null {
  const name = form.name.trim()
  const description = form.description.trim()
  if (`${name} ${description}`.trim().length < MIN_CHARS) return null
  return { name, description, properties: form.properties }
}
