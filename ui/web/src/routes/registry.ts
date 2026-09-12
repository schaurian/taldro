import type { QueryClient } from '@tanstack/react-query'
import type { AnyRoute } from '@tanstack/react-router'
import { createRootRouteWithContext } from '@tanstack/react-router'

import { App } from '@/App'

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

export const rootRoute = createRootRouteWithContext<RouterContext>()({ component: App })
