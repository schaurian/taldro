import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import { DemoGate } from '@/demo/DemoLock'
import { InvitesPage } from '@/routes/invites/InvitesPage'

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
      // A demo shares nothing (spec D7): listing, creating and revoking invites all refuse there.
      component: () => (
        <DemoGate>
          <InvitesPage />
        </DemoGate>
      ),
    }),
  ] as const
}
