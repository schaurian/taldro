import type { QueryClient } from '@tanstack/react-query'
import {
  Navigate,
  createRootRouteWithContext,
  createRoute,
  createRouter,
  redirect,
  useNavigate,
} from '@tanstack/react-router'

import { qk } from '@/api/queryKeys'
import type { UserDto } from '@/api/types'
import { App } from '@/App'
import { InvitePage } from '@/auth/InvitePage'
import { RegisterPage } from '@/auth/RegisterPage'
import { SignInPage } from '@/auth/SignInPage'
import { fetchSession, useSession, useSignOut } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'

/** What every route's `beforeLoad` is handed. `RouterProvider` supplies the real value. */
export interface RouterContext {
  queryClient: QueryClient
}

const rootRoute = createRootRouteWithContext<RouterContext>()({ component: App })

/**
 * The single sign-in guard. It uses the router context's QueryClient rather than a hook,
 * because `beforeLoad` runs outside React — and it fetches through the same query key the
 * shell reads, so a guarded navigation costs no extra request.
 *
 * `next` carries the whole href, so a deep link into an item survives the sign-in hop.
 */
export async function requireSignedIn(qc: QueryClient, href: string): Promise<UserDto> {
  const user = await qc.ensureQueryData<UserDto | null>({
    queryKey: qk.me(),
    queryFn: fetchSession,
  })
  // `redirect()` returns the 307 `Response` the router unwinds a navigation on. Throwing it is
  // TanStack Router's contract for "do not render this route"; an Error wrapper would be caught
  // as a failure and rendered as one, which is why the rule is waived rather than satisfied.
  // eslint-disable-next-line @typescript-eslint/only-throw-error
  if (user === null) throw redirect({ to: '/signin', search: { next: href } })
  return user
}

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
    // Validated twice, and the second time is the one that bites. A match's search in TanStack
    // Router is its parent's raw search merged with what `validateSearch` returned, so a
    // validator can rewrite a key but cannot remove one: the root match carries the untouched
    // `?next=` and `{}` from `validateNext` does not delete it again. The route declaration
    // above is therefore only the type; the guard has to run on the value actually navigated
    // to, which is this one. `src/router.navigation.test.tsx` pins both halves.
    const { next } = validateNext(signInRoute.useSearch())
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

/**
 * `?invite=` is a code, so anything that is not a non-empty string is nothing. It has to be
 * checked at the point of use for the same reason `validateNext` does -- see signInRoute -- and
 * it is not merely cosmetic: the router JSON-parses search values, so `?invite=42` arrives as
 * the number 42 and would otherwise be handed to a `string` prop and posted as `invite_code`.
 */
export function validateInvite(search: Record<string, unknown>): { invite?: string } {
  return typeof search.invite === 'string' && search.invite !== '' ? { invite: search.invite } : {}
}

export const registerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/register',
  validateSearch: validateInvite,
  component: function Register() {
    const { invite } = validateInvite(registerRoute.useSearch())
    const navigate = useNavigate()
    return (
      <RegisterPage
        {...(invite === undefined ? {} : { initialInviteCode: invite })}
        onRegistered={() => {
          void navigate({ to: '/', replace: true })
        }}
      />
    )
  },
})

export const inviteRoute = createRoute({
  getParentRoute: () => rootRoute,
  // `$code` is a single path segment, so TanStack Router percent-decodes it for us and a code
  // containing a `/` could not have been a valid code in the first place.
  path: '/invite/$code',
  component: function Invite() {
    const { code } = inviteRoute.useParams()
    return <InvitePage code={code} />
  },
})

export const routeTree = rootRoute.addChildren([
  indexRoute,
  signInRoute,
  registerRoute,
  inviteRoute,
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
