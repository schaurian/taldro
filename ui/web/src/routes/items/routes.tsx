import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useNavigate } from '@tanstack/react-router'

import { ItemsView } from '@/routes/items/ListPage'
import type { ItemsSearch, SortKey } from '@/routes/items/ListPage'
import '@/styles/items.css'

const SORTS: SortKey[] = ['server', 'name', 'quantity', 'updated']

/**
 * Typed and validated, so a hand-edited URL cannot put an arbitrary string into a query the API
 * answers 400 for, and so every screen state is a bookmark.
 *
 * It runs a second time inside the component, and that is the run that bites: a match's search
 * is its parent's raw search merged with what `validateSearch` returned, so a validator can
 * rewrite a key but cannot remove one. `?sort=bogus` reaches the component whatever this says
 * about it, and the sort switch has no case for it. Same shape as `validateNext` in
 * `routes/auth/routes.tsx`, for the same reason.
 */
export function validateItemsSearch(search: Record<string, unknown>): ItemsSearch {
  return {
    ...(typeof search.parent === 'string' && search.parent !== '' ? { parent: search.parent } : {}),
    ...(typeof search.q === 'string' && search.q !== '' ? { q: search.q } : {}),
    ...(typeof search.sort === 'string' && (SORTS as string[]).includes(search.sort)
      ? { sort: search.sort as SortKey }
      : {}),
  }
}

/**
 * The item list, hung off whatever route the composition in `router.tsx` hands us. See
 * `routes/registry.ts` for why the parent arrives as an argument rather than as an import.
 */
export function itemRoutes<TParent extends AnyRoute>(parent: TParent) {
  const itemsRoute = createRoute({
    getParentRoute: () => parent,
    path: '/items',
    validateSearch: validateItemsSearch,
    component: function ListPage() {
      const navigate = useNavigate()
      const search = validateItemsSearch(itemsRoute.useSearch())
      return (
        <ItemsView
          search={search}
          onSearchChange={(next) => {
            // `replace`, so typing a search term does not fill the Back stack with one entry
            // per settled keystroke.
            void navigate({ to: '.', search: next, replace: true })
          }}
        />
      )
    },
  })
  return [itemsRoute] as const
}
