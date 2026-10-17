import type { QueryClient } from '@tanstack/react-query'
import type { AnyRoute } from '@tanstack/react-router'
import { createRootRouteWithContext } from '@tanstack/react-router'

import { App } from '@/App'
import { NotFoundPage } from '@/components/NotFoundPage'

/**
 * The seam between `router.tsx` and the routes a feature owns.
 *
 * A feature's routes live in `routes/<feature>/routes.tsx` and are built against a parent route
 * the composition hands them, never against an import from `router.tsx` -- that import is what
 * would make the module graph circular again, which is the whole reason this file exists. The
 * root route is declared HERE rather than in `router.tsx` for the same reason: it is the parent
 * the signed-out routes and the signed-in layout hang off, and `router.tsx` imports every one of
 * them, so the root cannot live there without every feature importing its own importer.
 *
 * Adding a screen is therefore: create `routes/<feature>/routes.tsx`, create
 * `styles/<feature>.css` and import it from that module, and add one line to the composition in
 * `router.tsx`. Nothing else -- and in particular nothing another feature also edits.
 */
export type RouteFactory<TParent extends AnyRoute> = (parent: TParent) => readonly AnyRoute[]

/** What every route's `beforeLoad` is handed. `RouterProvider` supplies the real value. */
export interface RouterContext {
  queryClient: QueryClient
}

/**
 * `notFoundComponent` only here, on the root: a URL that matches no route, or only part of one,
 * renders `NotFoundPage` inside `App` (the default `notFoundMode`, fuzzy, falls back to the nearest
 * route that has one, which is this). Not `defaultNotFoundComponent` on the router, which would put
 * the page's full-height frame inside the signed-in shell of whatever layout matched last.
 */
export const rootRoute = createRootRouteWithContext<RouterContext>()({
  component: App,
  notFoundComponent: NotFoundPage,
})
