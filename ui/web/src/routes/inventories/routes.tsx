import { Alert } from '@mantine/core'
import type { AnyRoute } from '@tanstack/react-router'
import {
  Navigate,
  Outlet,
  createRoute,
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
import type { InventorySummary } from '@/api/types'
import { requireSignedIn } from '@/auth/guard'
import { AppShell } from '@/components/AppShell'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ShellNotFoundPage } from '@/components/NotFoundPage'
import { VerifyBanner } from '@/components/VerifyBanner'
import { lastInventory, rememberInventory } from '@/lib/lastInventory'
import { IndexPage } from '@/routes/inventories/IndexPage'
import { OverviewPage } from '@/routes/inventories/OverviewPage'
import { lazyPage } from '@/lib/lazyPage'

/** Its own chunk (web audit #13): the export, the numbering block and the delete. */
const SettingsPage = lazyPage(() =>
  import('@/routes/inventories/SettingsPage').then((m) => m.SettingsPage),
)
import { useInventoryQuery } from '@/routes/inventories/useInventories'
import { InfoIcon } from '@/routes/inventories/icons'
import { rootRoute } from '@/routes/registry'

export const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: async ({ context, location }) => {
    await requireSignedIn(context.queryClient, location.href)
    // The last inventory is a convenience only, and it is validated against the live list
    // before it is used: a remembered id that was deleted or left must not 404 the home route.
    const last = lastInventory()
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
  // A URL that matches this layout and then nothing below it (`/account/plan`) renders its
  // not-found HERE, in the shell's outlet, not at the root -- see `ShellNotFoundPage`.
  notFoundComponent: ShellNotFoundPage,
})

/**
 * `?gone=` is written by `inventoryRoute` below, and says why the list is being shown.
 *
 * Only the boolean. The router's default search parser JSON-parses each value, so the redirect's
 * `{ gone: true }` arrives as `true` and a hand-typed `?gone=1` arrives as the *number* 1 --
 * which is not the flag this writes and does not print the sentence. A `'1'` branch used to sit
 * here and was unreachable: no serializer this app has produces the string, only `?gone=%221%22`
 * would, and nothing writes that.
 */
export function validateGone(search: Record<string, unknown>): { gone?: true } {
  return search.gone === true ? { gone: true } : {}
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
          // No live region, which is why Mantine's default `role="alert"` is overridden here.
          // A live region announces a CHANGE to a region that is already on the page, and this
          // one arrives with the route that renders it -- box and text mount together, so there
          // is nothing to announce -- while an `alert` would be a second `getByRole('alert')`
          // match on a screen that already has an error banner. What actually reads it is the
          // shell's focus move: a navigation focuses `<main>`, and this is the first thing in it.
          <Alert role="presentation" variant="light" radius="md" mb="md" icon={<InfoIcon />}>
            That inventory is no longer available. It was deleted, or your membership in it was
            removed.
          </Alert>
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
      //
      // This try/catch IS the project's pattern for 404-to-redirect, deliberately and not by
      // accident: a later route that has to turn a missing thing into a navigation copies this
      // shape rather than reaching for `onError`, where whether a thrown `redirect` is honoured
      // is not something this codebase has established.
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
  // `/inv/<id>/nonsense`: the deepest matched route with children is this one, so its
  // not-found is the one that renders. Same page as `appRoute`'s.
  notFoundComponent: ShellNotFoundPage,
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
        {/* On every signed-in screen, which is what the spec asks for and what this layout is:
            the same slot the `?gone=` notice and the scope failure already use. It renders null
            unless the address is unconfirmed AND this server sends mail. */}
        <VerifyBanner />
        <ErrorBanner error={scope.error} onRetry={scope.retry} />
        {/* Every screen below `/inv/$inv` calls `useInventory()`, which throws without a scope.
            There is no scope for the render between the delete emptying the cache and the
            navigation away landing, so the screen waits that one render out. */}
        {scope.inv !== undefined && scope.value === null ? null : <Outlet />}
      </AppShell>
    </InventoryContext.Provider>
  )
}

function InventorySettings() {
  const navigate = useNavigate()
  return (
    <SettingsPage
      onDeleted={() => void navigate({ to: '/inventories', search: {}, replace: true })}
    />
  )
}

/**
 * The screens that live directly inside one inventory today: Overview and Settings.
 *
 * This is the shape every later feature copies -- items, photos, trash, members -- and the
 * reason it takes its parent rather than importing `inventoryRoute` from above is that the
 * parent is the only thing a feature and the composition have to agree on. `TParent` is a
 * generic rather than `AnyRoute` on purpose: `AnyRoute` would erase the child routes' inferred
 * paths and params all the way up into the registered router type, which is what makes
 * `<Link to="/inv/$inv/settings" params={{ inv }}>` a compile error when it is wrong. Keeping
 * the parent generic defers that inference to the call site, where the parent is concrete.
 */
export function inventoryCoreRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/',
      component: OverviewPage,
    }),
    createRoute({
      getParentRoute: () => parent,
      path: '/settings',
      component: InventorySettings,
    }),
  ] as const
}
