import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import { lazyPage } from '@/lib/lazyPage'

/** Its own chunk (web audit #13): the label sheet, its QR encoder and its number inputs. */
const LabelsPage = lazyPage(() => import('@/routes/labels/LabelsPage').then((m) => m.LabelsPage))

/**
 * `?items=<id>,<id>` — a comma-separated list, so the sheet is a link somebody can send or bookmark.
 *
 * Like every other validator here it runs a second time inside the component, and that is the run that
 * matters: a match's search is its parent's raw search merged with what the validator returned, so a
 * validator can rewrite a key but cannot remove one. Blanks and repeats are dropped; an empty list is an
 * empty key, and the screen says there is nothing to print.
 */
export function validateLabelsSearch(search: Record<string, unknown>): { items?: string } {
  const ids = labelIds(search.items)
  return ids.length === 0 ? {} : { items: ids.join(',') }
}

/**
 * The ids in an `items` value. A comma-separated string is the URL form — readable, and short enough to be
 * typed — but an array is accepted too, because TanStack JSON-encodes one if a caller ever writes it.
 */
export function labelIds(raw: unknown): string[] {
  const parts = typeof raw === 'string' ? raw.split(',') : Array.isArray(raw) ? raw : []
  const ids = parts
    .filter((p): p is string => typeof p === 'string')
    .map((p) => p.trim())
    .filter((p) => p !== '')
  return [...new Set(ids)]
}

/**
 * `/inv/$inv/labels`, and not a top-level `/labels`: both endpoints the page needs — `items/{id}` and
 * `tags/generate` — are inventory-scoped, and the inventory route is also what supplies the caps that hide
 * the screen from a viewer.
 */
export function labelRoutes<TParent extends AnyRoute>(parent: TParent) {
  const labelsRoute = createRoute({
    getParentRoute: () => parent,
    path: '/labels',
    validateSearch: validateLabelsSearch,
    component: function Labels() {
      const { items } = validateLabelsSearch(labelsRoute.useSearch())
      return <LabelsPage items={labelIds(items)} />
    },
  })
  return [labelsRoute] as const
}
