import type { QueryClient } from '@tanstack/react-query'
import { createRouter } from '@tanstack/react-router'

import { accountRoutes } from '@/routes/account/routes'
import { inviteRoute, registerRoute, signInRoute } from '@/routes/auth/routes'
import { inventoryInviteRoutes } from '@/routes/invites/routes'
import {
  appRoute,
  indexRoute,
  inventoriesRoute,
  inventoryCoreRoutes,
  inventoryRoute,
} from '@/routes/inventories/routes'
import { itemRoutes } from '@/routes/items/routes'
import { memberRoutes } from '@/routes/members/routes'
import { rootRoute } from '@/routes/registry'

// The public surface this module has always had. The declarations moved to the modules that own
// them -- the guard next to the session query it primes, each validator next to the route whose
// search it validates -- so that a route module can use them without importing the file that
// imports every route module. `@/router` stays the import path for all of them.
export type { RouterContext } from '@/routes/registry'
export { requireSignedIn } from '@/auth/guard'
export { validateInvite, validateNext } from '@/routes/auth/routes'
export { validateGone } from '@/routes/inventories/routes'

/**
 * The whole tree, in one place, and the only place a feature has to touch to be reachable.
 *
 * A feature owns `routes/<feature>/routes.tsx`, exports a factory that takes the route it hangs
 * off, and adds one line below. Nothing else here changes, and two features adding a screen at
 * the same time write two different files and two different lines. `routes/registry.ts` has the
 * contract.
 */
export const routeTree = rootRoute.addChildren([
  indexRoute,
  signInRoute,
  registerRoute,
  inviteRoute,
  appRoute.addChildren([
    inventoriesRoute,
    // Signed-in screens outside any inventory attach here.
    ...accountRoutes(appRoute),
    inventoryRoute.addChildren([
      ...inventoryCoreRoutes(inventoryRoute),
      ...itemRoutes(inventoryRoute),
      ...memberRoutes(inventoryRoute),
      ...inventoryInviteRoutes(inventoryRoute),
      // Screens inside one inventory attach here, e.g. `...trashRoutes(inventoryRoute)`.
    ]),
  ]),
])

export const router = createRouter({
  routeTree,
  defaultPreload: false,
  // Replaced by `RouterProvider`'s `context` prop in main.tsx, which is where the one
  // QueryClient the whole app shares is created. Nothing reads this placeholder.
  context: { queryClient: undefined as unknown as QueryClient },
})

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
}
