import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { act, render } from '@testing-library/react'
import type { ReactNode } from 'react'

import { makeQueryClient } from '@/api/client'
import { AppProviders } from '@/components/Providers'
import { ToastProvider } from '@/components/Toasts'

/**
 * The paths a component under test may `Link` or `navigate` to. A `Link` reads the router out of
 * React context and asks it to build an href, so a target the stub tree does not declare has no
 * href to build -- and `to` is type-checked against the REAL tree, so this list only has to stay
 * a superset of it, never in sync with it. A later task that adds a route adds its path here.
 */
const PATHS = [
  '/signin',
  '/register',
  '/invite/$code',
  '/forgot',
  '/reset',
  '/verify',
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
  '/inv/$inv/labels',
  '/inv/$inv/printers',
  '/inv/$inv/ask',
  '/inv/$inv/ask/$threadId',
  '/inv/$inv/receipts/new',
  '/t/$tag',
  '/scan',
  '/account',
  '/account/tokens',
  '/account/plan',
]

/**
 * One component, mounted at `/` inside a stub router, a QueryClient and the app's providers.
 *
 * `router.load()` before `render` so the first match is already resolved and the tree paints
 * synchronously -- otherwise a `getBy*` immediately afterwards races the router's first commit.
 * The returned `router` is how a test asserts where a navigation landed.
 */
export async function renderWithRouter(
  node: ReactNode,
  queryClient: QueryClient = makeQueryClient(),
) {
  const rootRoute = createRootRoute()
  const stub = (path: string, component: () => ReactNode) =>
    createRoute({ getParentRoute: () => rootRoute, path, component })
  const router = createRouter({
    routeTree: rootRoute.addChildren([
      stub('/', () => node),
      ...PATHS.map((path) => stub(path, () => null)),
    ]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  })
  await router.load()
  const result = render(
    // `AppProviders` outermost, exactly as `App` has it: every Mantine component throws without
    // a `MantineProvider` above it, so a component mounted here without one fails loudly rather
    // than rendering unstyled.
    <AppProviders>
      <QueryClientProvider client={queryClient}>
        <ToastProvider>
          <RouterProvider router={router} />
        </ToastProvider>
      </QueryClientProvider>
    </AppProviders>,
  )
  // `RouterProvider` finishes its first transition in an effect, one microtask after the mount
  // act() has already closed. Flushing it here keeps that state update inside an act window
  // rather than letting it land in whichever assertion the test happens to be executing, which
  // is what React reports as "an update to Transitioner was not wrapped in act(...)".
  await act(async () => {
    await Promise.resolve()
  })
  return { router, ...result }
}
