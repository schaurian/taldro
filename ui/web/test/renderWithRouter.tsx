import { QueryClientProvider } from '@tanstack/react-query'
import type { QueryClient } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { render } from '@testing-library/react'
import type { ReactNode } from 'react'

import { makeQueryClient } from '@/api/client'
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
  '/inventories',
  '/inv/$inv',
  '/inv/$inv/items',
  '/inv/$inv/settings',
  '/inv/$inv/members',
  '/inv/$inv/invites',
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
  return {
    router,
    ...render(
      <QueryClientProvider client={queryClient}>
        <ToastProvider>
          <RouterProvider router={router} />
        </ToastProvider>
      </QueryClientProvider>,
    ),
  }
}
