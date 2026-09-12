import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useNavigate } from '@tanstack/react-router'

import { MembersPage } from '@/routes/members/MembersPage'
import '@/styles/sharing.css'

/**
 * No `beforeLoad` role guard. Every member may read this screen and every member may leave from
 * it, and the one owner-only part -- changing a role, removing somebody else -- is simply not
 * rendered. A redirect would make a bookmarked `/members` link bounce with no explanation.
 */
export function memberRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/members',
      component: Members,
    }),
  ] as const
}

function Members() {
  const navigate = useNavigate()
  return (
    <MembersPage
      onLeft={() => {
        // After leaving, every key under this inventory names something this account can no
        // longer see, so staying here would render a 404 on the next refetch.
        void navigate({ to: '/inventories', search: {}, replace: true })
      }}
    />
  )
}
