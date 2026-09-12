import type { QueryClient } from '@tanstack/react-query'
import {
  Navigate,
  Outlet,
  createRootRouteWithContext,
  createRoute,
  createRouter,
  redirect,
  useNavigate,
  useParams,
  useRouterState,
} from '@tanstack/react-router'

import { api, unwrap } from '@/api/client'
import { toApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import { InventoryContext, caps } from '@/api/roles'
import type { Caps } from '@/api/roles'
import type { InventorySummary, UserDto } from '@/api/types'
import { App } from '@/App'
import { InvitePage } from '@/auth/InvitePage'
import { RegisterPage } from '@/auth/RegisterPage'
import { SignInPage } from '@/auth/SignInPage'
import { fetchSession } from '@/auth/useSession'
import { AppShell } from '@/components/AppShell'
import { ErrorBanner } from '@/components/ErrorBanner'
import { IndexPage } from '@/routes/inventories/IndexPage'
import { OverviewPage } from '@/routes/inventories/OverviewPage'
import { SettingsPage } from '@/routes/inventories/SettingsPage'
import { useInventoryQuery } from '@/routes/inventories/useInventories'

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

const LAST_INVENTORY = 'taldro.lastInventory'

/** localStorage throws in a private window on some browsers, and is empty in many. */
function safeLocal(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

function rememberInventory(inv: string): void {
  try {
    window.localStorage.setItem(LAST_INVENTORY, inv)
  } catch {
    // A browser that refuses to remember is a browser that lands on the list. Nothing else.
  }
}

const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: async ({ context, location }) => {
    await requireSignedIn(context.queryClient, location.href)
    // The last inventory is a convenience only, and it is validated against the live list
    // before it is used: a remembered id that was deleted or left must not 404 the home route.
    const last = safeLocal(LAST_INVENTORY)
    if (last !== null) {
      const list = await context.queryClient.ensureQueryData({
        queryKey: qk.inventories(),
        queryFn: () => unwrap(api.GET('/api/v1/inventories')),
      })
      if (list.some((i) => i.id === last)) {
        // eslint-disable-next-line @typescript-eslint/only-throw-error
        throw redirect({ to: '/inv/$inv', params: { inv: last } })
      }
    }
    // eslint-disable-next-line @typescript-eslint/only-throw-error
    throw redirect({ to: '/inventories', search: {} })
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

/** Everything behind a session hangs off this. One guard, one shell, one place to change. */
export const appRoute = createRoute({
  getParentRoute: () => rootRoute,
  id: 'app',
  beforeLoad: async ({ context, location }) => {
    await requireSignedIn(context.queryClient, location.href)
  },
  // Declared below, next to the inventory route it reads. A function declaration, so the
  // reference here is already bound when this route is built.
  component: AppLayout,
})

/** `?gone=` is written by `inventoryRoute` below, and says why the list is being shown. */
export function validateGone(search: Record<string, unknown>): { gone?: true } {
  return search.gone === true || search.gone === '1' ? { gone: true } : {}
}

export const inventoriesRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/inventories',
  validateSearch: validateGone,
  component: function Inventories() {
    const { gone } = inventoriesRoute.useSearch()
    return (
      <>
        {gone === true ? (
          <p role="status" className="hint">
            That inventory is no longer available. It was deleted, or your membership in it was
            removed.
          </p>
        ) : null}
        <IndexPage />
      </>
    )
  },
})

export const inventoryRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/inv/$inv',
  loader: async ({ context, params }): Promise<InventorySummary> => {
    let inventory: InventorySummary
    try {
      inventory = await context.queryClient.ensureQueryData({
        queryKey: qk.inventory(params.inv),
        queryFn: () =>
          unwrap(api.GET('/api/v1/inventories/{inv}', { params: { path: { inv: params.inv } } })),
      })
    } catch (error) {
      // A 404 here means the inventory is gone or the membership was removed — both of which
      // can happen while a tab is open. Neither is an error screen; both are "go back to the
      // list". Thrown from the loader rather than handed to `onError`, because a redirect is
      // only the router's contract for "do not render this route" where the router is looking
      // for one.
      if (toApiError(error).code === 'not_found') {
        // eslint-disable-next-line @typescript-eslint/only-throw-error
        throw redirect({ to: '/inventories', search: { gone: true } })
      }
      throw error
    }
    // Only a membership that actually loaded is worth resuming into on the next visit.
    rememberInventory(params.inv)
    return inventory
  },
  // The scope its screens read is provided above `AppShell` by `AppLayout`, not here: the header
  // renders the inventory nav, the switcher's selection and every admin-only link from the same
  // value, and context only flows down -- a provider here is a descendant of the shell's own
  // `<Outlet />`. What is left is the layout itself, and the place a later task puts anything
  // that belongs to every screen inside one inventory.
  component: function InventoryLayout() {
    return <Outlet />
  },
})

/** What `AppLayout` knows about the inventory the current screen is inside, if it is inside one. */
interface InventoryScope {
  /** The `$inv` of the inventory branch; undefined on every signed-in screen outside one. */
  inv: string | undefined
  /** Exactly what `InventoryContext` carries: the summary, and the caps its role allows. */
  value: { inventory: InventorySummary; caps: Caps } | null
  /** The inventory or the membership is gone. Leave; do not render a role that is not ours. */
  gone: boolean
  /** Anything else that went wrong refreshing it. `unknown` is what `ErrorBanner` takes. */
  error: unknown
  retry: () => void
}

function useInventoryScope(): InventoryScope {
  // `strict: false` because this hook runs in the pathless parent of both `/inventories` and
  // `/inv/$inv`: `inv` is a string on the inventory branch and undefined everywhere else, which
  // is the question the shell actually asks.
  const { inv } = useParams({ strict: false })
  // The loader primed `qk.inventory(inv)`, so `data` is here on the first paint. Reading it as a
  // query rather than as loader data is what makes a rename show up in the header, in the
  // switcher and in every child screen the moment the PATCH answers: loader data is a snapshot
  // taken on entry and never changes again.
  const q = useInventoryQuery(inv ?? '')
  // That snapshot is still worth having as a floor. `useDeleteInventory` removes
  // `qk.inventory(inv)` while this query is being observed, which leaves `data` undefined for a
  // render or two before the navigation away lands -- and `useInventory()` throws on no scope.
  const loaded = useRouterState({
    select: (s) => s.matches.find((m) => m.routeId === inventoryRoute.id)?.loaderData,
  })
  const inventory = q.data ?? loaded
  const failed = q.isError ? toApiError(q.error) : null
  const gone = inv !== undefined && failed?.code === 'not_found'
  return {
    inv,
    value:
      inv === undefined || inventory === undefined
        ? null
        : { inventory, caps: caps(inventory.role) },
    gone,
    // A 404 leaves. Anything else keeps the last good summary on screen and says the refresh
    // failed, which is the honest version of a role that may now be a minute old.
    error: inv === undefined || gone ? null : failed,
    retry: () => void q.refetch(),
  }
}

/**
 * The signed-in frame: the shell, and the inventory scope the shell itself reads.
 *
 * The scope is provided HERE rather than in `inventoryRoute` because `AppShell` is this
 * component's child and context flows down. The header's inventory nav, the switcher's current
 * selection and every `caps.admin` gate are rendered from it.
 */
function AppLayout() {
  const scope = useInventoryScope()
  // The loader's redirect covers only the first entry into the route. This covers every refresh
  // after it: a membership removed or an inventory deleted under an open tab answers 404, and
  // react-query keeps the last good body across a failing refetch -- so an error that is merely
  // read past leaves the previous role on screen until a hard reload, which is the one state
  // the role matrix exists to make impossible.
  if (scope.gone) return <Navigate to="/inventories" search={{ gone: true }} replace />
  return (
    <InventoryContext.Provider value={scope.value}>
      <AppShell>
        <ErrorBanner error={scope.error} onRetry={scope.retry} />
        {/* Every screen below `/inv/$inv` calls `useInventory()`, which throws without a scope.
            There is no scope for the render between the delete emptying the cache and the
            navigation away landing, so the screen waits that one render out. */}
        {scope.inv !== undefined && scope.value === null ? null : <Outlet />}
      </AppShell>
    </InventoryContext.Provider>
  )
}

export const inventoryIndexRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/',
  component: OverviewPage,
})

export const inventorySettingsRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/settings',
  component: function Settings() {
    const navigate = useNavigate()
    return (
      <SettingsPage
        onDeleted={() => void navigate({ to: '/inventories', search: {}, replace: true })}
      />
    )
  },
})

export const routeTree = rootRoute.addChildren([
  indexRoute,
  signInRoute,
  registerRoute,
  inviteRoute,
  appRoute.addChildren([
    inventoriesRoute,
    inventoryRoute.addChildren([inventoryIndexRoute, inventorySettingsRoute]),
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
