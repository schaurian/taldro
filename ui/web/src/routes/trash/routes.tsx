import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import { lazyPage } from '@/lib/lazyPage'

/** Its own chunk (web audit #13). */
const TrashPage = lazyPage(() => import('@/routes/trash/TrashPage').then((m) => m.TrashPage))

/**
 * The trash screen, hung off whatever route the composition in `router.tsx` hands us. See
 * `routes/registry.ts` for why the parent arrives as an argument rather than as an import.
 *
 * No role guard, for the reason `memberRoutes` has none: every member may READ the trash, and
 * the destructive controls are simply not rendered below editor. A redirect would make a
 * bookmarked link bounce with no explanation.
 */
export function trashRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/trash',
      component: TrashPage,
    }),
  ] as const
}
