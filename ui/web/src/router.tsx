import type { QueryClient } from '@tanstack/react-query'
import { createRouter } from '@tanstack/react-router'

import { BootError, BootPending } from '@/components/BootFallback'
import { accountRoutes } from '@/routes/account/routes'
import { askRoutes } from '@/routes/ask/routes'
import {
  forgotRoute,
  inviteRoute,
  loginRoute,
  registerRoute,
  resetRoute,
  signInRoute,
  verifyRoute,
} from '@/routes/auth/routes'
import { inventoryInviteRoutes } from '@/routes/invites/routes'
import {
  appRoute,
  indexRoute,
  inventoriesRoute,
  inventoryCoreRoutes,
  inventoryRoute,
} from '@/routes/inventories/routes'
import { itemRoutes } from '@/routes/items/routes'
import { labelRoutes } from '@/routes/labels/routes'
import { lookupRoutes, scanRoutes, tagRoutes } from '@/routes/lookup/routes'
import { memberRoutes } from '@/routes/members/routes'
import { printerRoutes } from '@/routes/printers/routes'
import { receiptRoutes } from '@/routes/receipts/routes'
import { rootRoute } from '@/routes/registry'
import { trashRoutes } from '@/routes/trash/routes'

// A validator and a guard are imported FROM THE MODULE THAT OWNS THEM -- `validateItemsSearch`
// from `@/routes/items/routes`, `requireSignedIn` from `@/auth/guard` -- and not from here. The
// registry refactor moved them out so that a route module could use one without importing the
// file that imports every route module, and re-exporting them here put that import path back
// within reach of exactly the modules it would make circular again. Task 5's
// `validateItemsSearch` was the first that could not use it; this is the convention now, and
// tasks 7, 8 and 11 follow it. `RouterContext` stays: it is the context type, not a route's.
//
// The four re-exports below are the old path, kept until both web lanes have merged: this file
// is one of five that every lane appends to, the agreed resolution there is "keep both sides",
// and a union merge cannot express a deletion -- it would either resurrect them silently or
// break a lane that still imports one. A follow-up deletes them once the lanes have landed.
export type { RouterContext } from '@/routes/registry'
/** @deprecated import from `@/auth/guard` */
export { requireSignedIn } from '@/auth/guard'
/** @deprecated import from `@/routes/auth/routes` */
export { validateInvite, validateNext } from '@/routes/auth/routes'
/** @deprecated import from `@/routes/inventories/routes` */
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
  loginRoute,
  registerRoute,
  inviteRoute,
  // The three pages a mail opens. `/reset` and `/verify` carry a single-use token in their
  // search and take it straight back out again; see `auth/linkToken.ts`.
  forgotRoute,
  resetRoute,
  verifyRoute,
  appRoute.addChildren([
    inventoriesRoute,
    // Signed-in screens outside any inventory attach here.
    ...accountRoutes(appRoute),
    // `/scan` is cross-inventory by definition, so it hangs here rather than under `/inv/$inv`.
    ...scanRoutes(appRoute),
    // `/t/<tag>` is cross-inventory for the same reason `/scan` is: a label answers "where is this".
    ...tagRoutes(appRoute),
    inventoryRoute.addChildren([
      ...inventoryCoreRoutes(inventoryRoute),
      ...itemRoutes(inventoryRoute),
      ...memberRoutes(inventoryRoute),
      ...inventoryInviteRoutes(inventoryRoute),
      ...trashRoutes(inventoryRoute),
      ...lookupRoutes(inventoryRoute),
      ...labelRoutes(inventoryRoute),
      ...printerRoutes(inventoryRoute),
      ...askRoutes(inventoryRoute),
      ...receiptRoutes(inventoryRoute),
      // Screens inside one inventory attach here.
    ]),
  ]),
])

export const router = createRouter({
  routeTree,
  defaultPreload: false,
  /**
   * Back to the item list lands where the reader was (web audit 2026-12-25, #1). Without it every
   * navigation started at the top, so opening item 385 of 490 and pressing Back meant scrolling
   * through 28 000 px of list again. The list's pages are still in the query cache on the way
   * back, so the rows are there to restore onto. A navigation that only changes the list's own
   * search (sort, scope, the search term) passes `resetScroll: false`; see `routes/items/routes`.
   */
  scrollRestoration: true,
  /**
   * The app must never render nothing.
   *
   * Without these two, a first match that is pending or rejected produces an EMPTY `#root` and
   * no diagnostic of any kind — no throw, no rejection, no console output — because `rootRoute`'s
   * component is `App`, which is what holds every provider. See `components/BootFallback.tsx`
   * for the whole mechanism and `router.bootstrap.test.tsx` for the two tests that pin it.
   *
   * 300ms rather than TanStack's 1000ms default: past about a third of a second an unexplained
   * white page reads as broken rather than as slow, and this app's first paint is behind a
   * `/me` round trip on every signed-in entry point. `defaultPendingMinMs` keeps the message up
   * long enough to be read once it has appeared, instead of flashing.
   */
  defaultPendingComponent: BootPending,
  defaultPendingMs: 300,
  defaultPendingMinMs: 300,
  defaultErrorComponent: BootError,
  // Replaced by `RouterProvider`'s `context` prop in main.tsx, which is where the one
  // QueryClient the whole app shares is created. Nothing reads this placeholder.
  context: { queryClient: undefined as unknown as QueryClient },
})

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
}
