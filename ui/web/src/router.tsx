import {
  Navigate,
  createRootRoute,
  createRoute,
  createRouter,
  useNavigate,
} from '@tanstack/react-router'

import { App } from '@/App'
import { SignInPage } from '@/auth/SignInPage'
import { useSession, useSignOut } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'

const rootRoute = createRootRoute({ component: App })

const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  // Task 4 replaces this with the inventories screen. Until then it is the smallest page that
  // makes the session visible: without somewhere to land and a way out, neither "reload and
  // stay signed in" nor "sign out" can be exercised at all.
  component: function Index() {
    const session = useSession()
    const signOut = useSignOut()

    if (session.isPending) return <p className="card">Loading…</p>
    if (session.isError) {
      return (
        <main id="main" className="card">
          <ErrorBanner error={session.error} onRetry={() => void session.refetch()} />
        </main>
      )
    }
    // Signing out empties the cache and writes `null` here, so this is also the sign-out exit.
    if (session.data === null) return <Navigate to="/signin" replace />

    return (
      <main id="main" className="card">
        <h1>taldro</h1>
        <p>
          Signed in as {session.data.display_name} ({session.data.email}).
        </p>
        <button type="button" onClick={() => signOut.mutate()} disabled={signOut.isPending}>
          {signOut.isPending ? 'Signing out…' : 'Sign out'}
        </button>
      </main>
    )
  },
})

/**
 * The `?next=` guard. Only a location on this origin survives, and it comes back as a path so
 * the router has something it can match.
 *
 * Parsed, not prefix-matched: the shapes a browser follows off-site are not enumerable by hand.
 * `//evil.example` is protocol-relative, and `/\evil.example` is the same thing to the WHATWG
 * URL parser, which treats a backslash as a slash for http(s). Resolving against our own origin
 * and comparing the result is the first half of the rule, and it also rejects `javascript:`
 * (origin `null`) and any absolute URL elsewhere.
 *
 * The second half is that the origin check is not enough on its own, because what we return is
 * not what we checked. `/..//evil.example` is genuinely same-origin -- and normalises to the
 * pathname `//evil.example`, which is protocol-relative again. `.`, `%2e` and any prefix that
 * `..` can climb out of reach the same place. So the value that leaves here is checked, not the
 * value that came in: a path that starts with `//` names a host and never survives.
 */
export function validateNext(search: Record<string, unknown>): { next?: string } {
  const raw = search.next
  if (typeof raw !== 'string' || raw === '') return {}
  let url: URL
  try {
    url = new URL(raw, window.location.origin)
  } catch {
    return {}
  }
  if (url.origin !== window.location.origin) return {}
  const path = `${url.pathname}${url.search}${url.hash}`
  if (path.startsWith('//')) return {}
  return { next: path }
}

const signInRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/signin',
  validateSearch: validateNext,
  component: function SignIn() {
    const navigate = useNavigate()
    const { next } = signInRoute.useSearch()
    return (
      <SignInPage
        onSignedIn={() => {
          // A deep link survives the sign-in hop, which is what makes an emailed or pasted
          // link to a specific item work for a signed-out reader. `href`, not `to`: `next` is a
          // runtime string, and `to` is typed to the route ids this build happens to have.
          void navigate({ href: next ?? '/', replace: true })
        }}
      />
    )
  },
})

export const routeTree = rootRoute.addChildren([indexRoute, signInRoute])

export const router = createRouter({ routeTree, defaultPreload: false })

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router
  }
}
