import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import { InvitesPage } from '@/routes/invites/InvitesPage'
import '@/styles/sharing.css'

/**
 * `inventoryInviteRoutes`, not `inviteRoutes`: `inviteRoute` in `routes/auth/routes.tsx` is the
 * signed-out `/invite/$code` preview, and the two are one letter apart in the composition.
 *
 * No `beforeLoad` role guard here either -- the page renders its own "only an owner" state, for
 * the same reason the members route does.
 */
export function inventoryInviteRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/invites',
      component: InvitesPage,
    }),
  ] as const
}
