import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useNavigate } from '@tanstack/react-router'

import { useSignOut } from '@/auth/useSession'
import { DemoGate } from '@/demo/DemoLock'
import { lazyPage } from '@/lib/lazyPage'

/** Each its own chunk (web audit #13): visited rarely, and never on the way to an item. */
const AccountPage = lazyPage(() =>
  import('@/routes/account/AccountPage').then((m) => m.AccountPage),
)
const TokensPage = lazyPage(() => import('@/routes/account/TokensPage').then((m) => m.TokensPage))

/**
 * The three signed-in screens that belong to the account rather than to any inventory. They hang
 * off the app layout, so they are behind the same one session guard and inside the same shell,
 * and off no inventory -- `useInventory()` is never called from any of them.
 */
export function accountRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/account',
      component: Account,
    }),
    createRoute({
      getParentRoute: () => parent,
      path: '/account/tokens',
      component: Tokens,
    }),
  ] as const
}

function Account() {
  const navigate = useNavigate()
  const signOut = useSignOut()
  return (
    <AccountPage
      onDeleted={() => {
        // The account is gone but the sealed cookie is not: it still holds a bearer the API no
        // longer knows. Clearing it is what makes the next page load render the sign-in form
        // rather than a 401 from a page that believes it is signed in. Same reasoning as the
        // revoke-the-current-token path below, and the sign-out itself may well answer 401 --
        // hence `onSettled`, which navigates either way.
        signOut.mutate(undefined, {
          onSettled: () =>
            void navigate({ to: '/signin', search: { deleted: '1' }, replace: true }),
        })
      }}
    />
  )
}

function Tokens() {
  const navigate = useNavigate()
  const signOut = useSignOut()
  // A demo guest has no tokens to list, mint or revoke (spec D7).
  return (
    <DemoGate>
      <TokensPage
        onSignedOut={() => {
          signOut.mutate(undefined, {
            onSettled: () => void navigate({ to: '/signin', search: {}, replace: true }),
          })
        }}
      />
    </DemoGate>
  )
}
