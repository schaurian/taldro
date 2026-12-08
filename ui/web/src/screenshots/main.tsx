import { MantineProvider } from '@mantine/core'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import type { ReactNode } from 'react'
import { createRoot } from 'react-dom/client'

import '@mantine/core/styles.css'
import '@/styles/reset.css'
import '@/styles/fonts.css'
import '@/styles/components.css'
import '@/styles/labels.css'
import '@/styles/brand.css'

import { qk } from '@/api/queryKeys'
import { InventoryContext, caps } from '@/api/roles'
import { AppShell } from '@/components/AppShell'
import { ToastProvider } from '@/components/Toasts'
import { SignInPage } from '@/auth/SignInPage'
import { AccountPage } from '@/routes/account/AccountPage'
import { TokensPage } from '@/routes/account/TokensPage'
import { IndexPage } from '@/routes/inventories/IndexPage'
import { OverviewPage } from '@/routes/inventories/OverviewPage'
import { SettingsPage } from '@/routes/inventories/SettingsPage'
import { InvitesPage } from '@/routes/invites/InvitesPage'
import { TrashPage } from '@/routes/trash/TrashPage'
import { DetailPage } from '@/routes/items/DetailPage'
import { ItemsView } from '@/routes/items/ListPage'
import { NewPage } from '@/routes/items/NewPage'
import { LookupView } from '@/routes/lookup/LookupView'
import { MembersPage } from '@/routes/members/MembersPage'
import { cssVariablesResolver, theme } from '@/theme'

import { ApiError } from '@/api/errors'

import {
  EMPTY_SEARCH,
  FRESH_TAG,
  INV,
  LIVE_TAG,
  LOOKUP_TAG,
  RETIRED_NUMBER,
  SHELF,
  detail,
  inventories,
  inventory,
  items,
  members,
  plan,
  liveHit,
  liveHitDetail,
  devices,
  invites,
  shelfContents,
  trashRows,
  trashedHit,
  user,
} from './fixtures'

/**
 * The screenshot harness: every screen, painted from a pre-seeded query cache, with no API.
 *
 * Committed rather than thrown away, because the palette is now the project's design language and
 * the Android app mirrors it -- so "show me what it looks like" is a question that gets asked
 * again, by somebody who should not have to rebuild the harness to answer it. It is NOT part of
 * the bundle: `vite build` has one entry, `index.html`, and nothing under `src/` imports this.
 *
 *   npx vite                 then open  /screenshots.html?screen=items&scheme=dark
 *   node scripts/shots.mjs   writes every screen in both schemes to /tmp
 *
 * The screens are the shipped components, unmodified. What is faked is exactly two things: the
 * query cache (seeded below) and the colour scheme (forced, so one browser can shoot both).
 */

const qc = new QueryClient({
  defaultOptions: {
    queries: {
      retry: false,
      staleTime: Infinity,
      gcTime: Infinity,
      refetchOnMount: false,
      // `retryOnMount` is the one that matters for the retired-lookup screen below: a query
      // seeded in the error state is retried on mount by default, and the retry -- against no
      // API at all -- would replace the 404 with a network failure and paint a banner.
      retryOnMount: false,
    },
  },
})
qc.setQueryData(qk.me(), user)
qc.setQueryData(qk.inventories(), inventories)
qc.setQueryData(qk.inventory(INV), inventory)
qc.setQueryData(qk.items(INV, 'root', ''), {
  pages: [{ items, next_cursor: null }],
  pageParams: [null],
})
// The FLAT listing -- `?parent=` absent, which `useInfiniteItems` keys as the empty string. It is
// Home on the phone, and it is the screen the role-and-count line belongs to (parity row H1),
// where `parent=root` is a Place and carries the contents line instead (row B2).
qc.setQueryData(qk.items(INV, '', ''), {
  pages: [{ items, next_cursor: null }],
  pageParams: [null],
})
// A search that matches nothing, for the empty panel and its look-up offer (rows H15, H16).
qc.setQueryData(qk.items(INV, '', EMPTY_SEARCH), {
  pages: [{ items: [], next_cursor: null }],
  pageParams: [null],
})
qc.setQueryData(qk.children(INV, detail.id), {
  pages: [{ items: [], next_cursor: null }],
  pageParams: [null],
})
qc.setQueryData(qk.item(INV, detail.id), detail)
qc.setQueryData(qk.members(INV), members)
qc.setQueryData(qk.trash(INV), trashRows)
qc.setQueryData(qk.invites(INV), invites)
qc.setQueryData(qk.tokens(), devices)
// The account's plan (#186): without it the account screen's Plan card has nothing true to say
// and renders nothing, so the "account" shot would be missing a card the real page carries.
qc.setQueryData(qk.plan(), plan)
// The lookup answer for `LOOKUP_TAG`: an item that is in the trash, which is the state the
// restore control -- and the banner the H1 fix gave it somewhere to render -- exist for.
qc.setQueryData(qk.lookup(INV, LOOKUP_TAG), trashedHit)
// The live hit, and everything the sheet draws around it: the trail off `GET /items/{id}` and
// the shelf it shares, whose first page is the strip.
qc.setQueryData(qk.lookup(INV, LIVE_TAG), liveHit)
qc.setQueryData(qk.item(INV, liveHit.id), liveHitDetail)
qc.setQueryData(qk.items(INV, SHELF.id, ''), {
  pages: [{ items: shelfContents, next_cursor: null }],
  pageParams: [null],
})

/**
 * The retired-number lookup, which is an ERROR state and so cannot be seeded with
 * `setQueryData`: the query is built in the cache and put straight into the state React Query
 * would have left it in, carrying the 404 body the API sends for a number whose item was purged
 * (`details.reason === 'retired'`, API spec section 9). `retryOnMount: false` above is what
 * stops the mount from retrying it against an API that is not there.
 */
qc.getQueryCache()
  .build(qc, { queryKey: qk.lookup(INV, RETIRED_NUMBER) })
  .setState({
    status: 'error',
    fetchStatus: 'idle',
    errorUpdatedAt: Date.now(),
    error: new ApiError({
      status: 404,
      code: 'not_found',
      message: 'no item in this inventory holds that tag',
      detail: { resource: 'tag', reason: 'retired' },
    }),
  })

/**
 * A tag nothing here carries. An ERROR state, so it is built in the cache rather than seeded --
 * the same shape as the retired lookup below, and without `details.reason` so it lands on the
 * fresh-tag panel with its two ways forward (row R13).
 */
qc.getQueryCache()
  .build(qc, { queryKey: qk.lookup(INV, FRESH_TAG) })
  .setState({
    status: 'error',
    fetchStatus: 'idle',
    errorUpdatedAt: Date.now(),
    error: new ApiError({
      status: 404,
      code: 'not_found',
      message: 'no item in this inventory holds that tag',
      detail: { resource: 'item' },
    }),
  })

const params = new URLSearchParams(window.location.search)
const which = params.get('screen') ?? 'items'
const scheme = params.get('scheme') === 'dark' ? 'dark' : 'light'

/** Inside the shell, with an owner's caps. Every screen but sign-in is one of these. */
function scoped(node: ReactNode) {
  return (
    <InventoryContext.Provider value={{ inventory, caps: caps('owner') }}>
      <AppShell>{node}</AppShell>
    </InventoryContext.Provider>
  )
}

const screens: Record<string, ReactNode> = {
  signin: <SignInPage onSignedIn={() => undefined} />,
  items: scoped(<ItemsView search={{}} onSearchChange={() => undefined} />),
  'items-level': scoped(<ItemsView search={{ parent: 'root' }} onSearchChange={() => undefined} />),
  'items-empty': scoped(
    <ItemsView search={{ q: EMPTY_SEARCH }} onSearchChange={() => undefined} />,
  ),
  detail: scoped(<DetailPage id={detail.id} />),
  form: scoped(<NewPage parent="root" />),
  'form-level': scoped(<NewPage parent={SHELF.id} />),
  trash: scoped(<TrashPage />),
  lookup: scoped(<LookupView inv={INV} tag="" onTagChange={() => undefined} canWrite />),
  'lookup-hit': scoped(
    <LookupView
      inv={INV}
      inventoryName={inventory.name}
      tag={LOOKUP_TAG}
      onTagChange={() => undefined}
      canWrite
    />,
  ),
  'lookup-live': scoped(
    <LookupView
      inv={INV}
      inventoryName={inventory.name}
      tag={LIVE_TAG}
      onTagChange={() => undefined}
      canWrite
    />,
  ),
  'lookup-fresh': scoped(
    <LookupView
      inv={INV}
      inventoryName={inventory.name}
      tag={FRESH_TAG}
      onTagChange={() => undefined}
      canWrite
    />,
  ),
  // `reuseNumbers` on, so one picture carries both halves of this state: what a retired number
  // means, and the offer that appears only where claiming it would not be a 409.
  'lookup-retired': scoped(
    <LookupView
      inv={INV}
      inventoryName={inventory.name}
      tag={RETIRED_NUMBER}
      onTagChange={() => undefined}
      canWrite
      reuseNumbers
    />,
  ),
  members: scoped(<MembersPage onLeft={() => undefined} />),
  settings: scoped(<SettingsPage onDeleted={() => undefined} />),
  overview: scoped(<OverviewPage />),
  inventories: scoped(<IndexPage />),
  invites: scoped(<InvitesPage />),
  account: scoped(<AccountPage onDeleted={() => undefined} />),
  tokens: scoped(<TokensPage onSignedOut={() => undefined} />),
}

/** Every path a `Link` on any of the screens above may point at. */
const PATHS = [
  '/signin',
  '/register',
  '/invite/$code',
  '/inventories',
  '/inv/$inv',
  '/inv/$inv/items',
  '/inv/$inv/items/new',
  '/inv/$inv/items/$id',
  '/inv/$inv/settings',
  '/inv/$inv/members',
  '/inv/$inv/invites',
  '/inv/$inv/trash',
  '/inv/$inv/lookup',
  '/scan',
  '/account',
  '/account/tokens',
  '/account/plan',
]

/**
 * Where each screen lives in the app, so the shell's current-page marks (the nav entry's bar and
 * weight, the header link's) are in the picture. A screen not listed renders at `/`.
 */
const AT: Record<string, [pattern: string, url: string]> = {
  items: ['/inv/$inv/items', `/inv/${INV}/items`],
  'items-level': ['/inv/$inv/items', `/inv/${INV}/items`],
  'items-empty': ['/inv/$inv/items', `/inv/${INV}/items`],
  detail: ['/inv/$inv/items/$id', `/inv/${INV}/items/${detail.id}`],
  form: ['/inv/$inv/items/new', `/inv/${INV}/items/new`],
  'form-level': ['/inv/$inv/items/new', `/inv/${INV}/items/new`],
  trash: ['/inv/$inv/trash', `/inv/${INV}/trash`],
  lookup: ['/inv/$inv/lookup', `/inv/${INV}/lookup`],
  'lookup-hit': ['/inv/$inv/lookup', `/inv/${INV}/lookup`],
  'lookup-live': ['/inv/$inv/lookup', `/inv/${INV}/lookup`],
  'lookup-fresh': ['/inv/$inv/lookup', `/inv/${INV}/lookup`],
  'lookup-retired': ['/inv/$inv/lookup', `/inv/${INV}/lookup`],
  members: ['/inv/$inv/members', `/inv/${INV}/members`],
  settings: ['/inv/$inv/settings', `/inv/${INV}/settings`],
  overview: ['/inv/$inv', `/inv/${INV}`],
  inventories: ['/inventories', '/inventories'],
  invites: ['/inv/$inv/invites', `/inv/${INV}/invites`],
  account: ['/account', '/account'],
  tokens: ['/account/tokens', '/account/tokens'],
}
const [here, url] = AT[which] ?? ['/', '/']
const screen = () => screens[which] ?? <p>no such screen: {which}</p>

const rootRoute = createRootRoute()
const stub = (path: string, component: () => ReactNode) =>
  createRoute({ getParentRoute: () => rootRoute, path, component })
const router = createRouter({
  routeTree: rootRoute.addChildren([
    stub('/', here === '/' ? screen : () => null),
    ...PATHS.map((path) => stub(path, path === here ? screen : () => null)),
  ]),
  history: createMemoryHistory({ initialEntries: [url] }),
})

const root = document.getElementById('root')
if (root === null) throw new Error('#root is missing from screenshots.html')

createRoot(root).render(
  <MantineProvider
    theme={theme}
    cssVariablesResolver={cssVariablesResolver}
    forceColorScheme={scheme}
  >
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <RouterProvider router={router} />
      </ToastProvider>
    </QueryClientProvider>
  </MantineProvider>,
)
