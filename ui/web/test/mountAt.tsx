import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { act, render } from '@testing-library/react'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'

/**
 * The whole app at one href: the REAL route tree, so a screen's route is actually registered,
 * the shell's link points at it, and the page finds the inventory scope and the toast provider
 * the app gives it rather than the ones a test wrapper does.
 *
 * `renderWithRouter` is the other half of the pair and mounts ONE component inside a stub tree;
 * reach for this one when the wiring -- the route, its search, the nav link -- is the thing
 * under test. Three route tests held a near-verbatim copy of this; this task's would have been the
 * fourth.
 *
 * `router.load()` before `render` so the first match is already resolved and the tree paints
 * synchronously, and a microtask flush afterwards because `RouterProvider` finishes its first
 * transition in an effect, one tick after the mount act() has closed.
 */
export async function mountAt(href: string) {
  const queryClient = makeQueryClient()
  const router = createRouter({
    routeTree,
    defaultPreload: false,
    history: createMemoryHistory({ initialEntries: [href] }),
    context: { queryClient },
  })
  await router.load()
  const result = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>,
  )
  await act(async () => {
    await Promise.resolve()
  })
  return { router, queryClient, ...result }
}
