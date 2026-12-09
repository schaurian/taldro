import type { QueryClient } from '@tanstack/react-query'
import { createRoute, redirect, useNavigate } from '@tanstack/react-router'
import type { ReactNode } from 'react'

import { ForgotPage } from '@/auth/ForgotPage'
import { InvitePage } from '@/auth/InvitePage'
import { validateToken } from '@/auth/linkToken'
import { ResetPage } from '@/auth/ResetPage'
import { VerifyPage } from '@/auth/VerifyPage'
import { RegisterPage } from '@/auth/RegisterPage'
import { SignInPage } from '@/auth/SignInPage'
import { DemoEnded } from '@/demo/DemoEnded'
import { DemoLanding } from '@/demo/DemoLanding'
import { useDemo } from '@/demo/useDemo'
import { qk } from '@/api/queryKeys'
import type { UserDto } from '@/api/types'
import { fetchSession } from '@/auth/useSession'
import { rootRoute } from '@/routes/registry'

/**
 * The signed-out routes: the three screens a reader can reach without a session.
 *
 * They hang off the root route directly rather than off a parent handed in, because their parent
 * IS the root and a route that could be re-parented is not what they are. Everything a later
 * feature adds takes its parent as an argument instead -- see `routes/registry.ts`.
 */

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

/**
 * `/signin`'s search: `?next=` (see `validateNext`) and the demo's `?ended=1`, which is `'1'` or
 * absent. The router JSON-parses search values, so `ended=1` in a typed URL arrives as the number
 * 1 and `client.ts`'s full-page `assign` arrives that way too; both mean the same.
 */
export function validateSignIn(search: Record<string, unknown>): {
  next?: string
  ended?: '1'
  deleted?: '1'
} {
  const ended = search.ended === '1' || search.ended === 1
  // `?deleted=1`: Account's Delete account lands here, and the page says the account is gone.
  const deleted = search.deleted === '1' || search.deleted === 1
  return {
    ...validateNext(search),
    ...(ended ? { ended: '1' as const } : {}),
    ...(deleted ? { deleted: '1' as const } : {}),
  }
}

/**
 * Is somebody signed in? Through the query the shell reads, so it costs no extra request. A
 * failure that is not a 401 counts as "no": the sign-in form is the safe page to show then.
 */
async function signedIn(qc: QueryClient): Promise<boolean> {
  try {
    const me = await qc.ensureQueryData<UserDto | null>({
      queryKey: qk.me(),
      queryFn: fetchSession,
    })
    return me !== null
  } catch {
    return false
  }
}

export const signInRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/signin',
  validateSearch: validateSignIn,
  /**
   * A signed-in reader has nothing to do on the sign-in form (review r1, P3): they go where
   * `?next=` pointed, through the same guard the form uses, or home.
   */
  beforeLoad: async ({ context, search, location }) => {
    // Only the sign-in page itself: `/signin/extra` matches this route as a parent and must still
    // reach the not-found page rather than bounce a signed-in reader home.
    if (location.pathname.replace(/\/$/, '') !== '/signin') return
    if (!(await signedIn(context.queryClient))) return
    const { next } = validateNext(search)
    // eslint-disable-next-line @typescript-eslint/only-throw-error
    throw redirect({ href: next ?? '/', replace: true })
  },
  component: function SignIn(): ReactNode {
    const navigate = useNavigate()
    const demo = useDemo()
    const search = signInRoute.useSearch()
    // A demo instance has no sign-in at all (spec D13): its front door is the landing, and a demo
    // that just ended says so first.
    if (demo !== null) return validateSignIn(search).ended === '1' ? <DemoEnded /> : <DemoLanding />
    // Validated twice, and the second time is the one that bites. A match's search in TanStack
    // Router is its parent's raw search merged with what `validateSearch` returned, so a
    // validator can rewrite a key but cannot remove one: the root match carries the untouched
    // `?next=` and `{}` from `validateNext` does not delete it again. The route declaration
    // above is therefore only the type; the guard has to run on the value actually navigated
    // to, which is this one. `src/router.navigation.test.tsx` pins both halves.
    const { next } = validateNext(search)
    return (
      <SignInPage
        deleted={validateSignIn(search).deleted === '1'}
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
 * `/login`, the address people type from habit: it was "Page not found". It is the sign-in page,
 * with whatever search it carried, and that page sends a signed-in reader on into the app.
 */
export const loginRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/login',
  beforeLoad: ({ search }) => {
    // eslint-disable-next-line @typescript-eslint/only-throw-error
    throw redirect({ to: '/signin', search: validateSignIn(search), replace: true })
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
  component: function Register(): ReactNode {
    const { invite } = validateInvite(registerRoute.useSearch())
    const navigate = useNavigate()
    if (useDemo() !== null) return <DemoLanding />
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
  component: function Invite(): ReactNode {
    const { code } = inviteRoute.useParams()
    if (useDemo() !== null) return <DemoLanding />
    return <InvitePage code={code} />
  },
})

/**
 * `/forgot`. No search of its own, and no session guard: it hangs off the root with the other
 * signed-out screens, so a signed-in reader who follows it gets the same page.
 */
export const forgotRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/forgot',
  component: ForgotPage,
})

/**
 * `/reset?token=…`, exactly the path `api/src/mail/link.rs::url` builds for a `Kind::Reset`. The
 * search is validated twice for the reason `signInRoute` documents: a match's search is its
 * parent's raw search merged with what `validateSearch` returned, so the guard has to run on the
 * value actually navigated to.
 */
export const resetRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/reset',
  validateSearch: validateToken,
  component: function Reset() {
    const { token } = validateToken(resetRoute.useSearch())
    return <ResetPage token={token} />
  },
})

/**
 * `/verify?token=…`, exactly the path `api/src/mail/link.rs::url` builds for BOTH `Kind::Verify`
 * and `Kind::EmailChange`.
 */
export const verifyRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/verify',
  validateSearch: validateToken,
  component: function Verify() {
    const { token } = validateToken(verifyRoute.useSearch())
    return <VerifyPage token={token} />
  },
})
