import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { render, screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { BootError, BootPending } from '@/components/BootFallback'
import { routeTree } from '@/router'
import { envelope } from '../test/fixtures'
import { base } from '../test/handlers'
import { server } from '../test/server'

/**
 * The blank page, pinned.
 *
 * `staging.ui.taldro.com` served a page whose `#root` had zero children, whose `readyState` was
 * `complete`, which carried no `<style>` element and no `data-mantine-color-scheme`, and which
 * logged, threw and rejected NOTHING. It was read as a broken build. It was not: the router's
 * first match had not resolved, and `rootRoute`'s component is `App`, which is what holds every
 * provider — so a pending or rejected `beforeLoad` renders the entire application as nothing.
 *
 * 355 tests passed over that build, because every one of them mounts a component under a stub
 * router whose first match is already resolved (`test/renderWithRouter.tsx` calls `router.load()`
 * before it renders). Nothing exercised the REAL tree's first paint. These two do, against the
 * real `routeTree`, and they fail on a tree with no pending or error component.
 *
 * They assert that something legible is on screen, matching loosely on one word rather than on
 * the sentence: the point is the absence of a blank page, and a test that pinned the whole copy
 * would be rewritten by whoever reworded it rather than telling them anything. Neither fallback
 * is a live region — `Toasts` owns this app's only one — so neither can be found by role, which
 * is itself the thing the first version of this test got wrong.
 */

/** The real tree, a memory history, and a client that does not retry a failure for 30 seconds. */
function bootAt(path: string) {
  const queryClient = makeQueryClient()
  const router = createRouter({
    routeTree,
    history: createMemoryHistory({ initialEntries: [path] }),
    // Identical to the production router's, and the subject of the test.
    defaultPendingComponent: BootPending,
    defaultPendingMs: 300,
    defaultPendingMinMs: 300,
    defaultErrorComponent: BootError,
    context: { queryClient },
  })
  // Deliberately NOT awaited: what is under test is what renders while the first match is still
  // in flight, which is exactly what an `await router.load()` would hide.
  const result = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>,
  )
  return { router, ...result }
}

describe('the first paint', () => {
  it('says it is loading while /me has not answered', async () => {
    // Never resolves: the API accepted the connection and wedged. The proxy's own 30s timeout is
    // what bounds this in production, and 30s of white page is the failure being pinned.
    server.use(http.get(`${base}/me`, () => new Promise<never>(() => {})))

    bootAt('/inventories')

    await waitFor(
      () => {
        expect(screen.getByText(/loading/i)).toBeInTheDocument()
      },
      { timeout: 3000 },
    )
    // The real assertion behind the text lookup: the page is not empty.
    expect(document.body.textContent?.trim()).not.toBe('')
  })

  it('says it failed when /me answers something that is neither 200 nor 401', async () => {
    // A 401 is a legitimate answer that `fetchSession` turns into a redirect to /signin. A 500
    // is not: react-query retries it twice and the guard then rethrows, which used to unwind
    // into an empty `#root`.
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )

    bootAt('/inventories')

    await waitFor(
      () => {
        expect(screen.getByRole('button', { name: /try again/i })).toBeInTheDocument()
      },
      { timeout: 10000 },
    )
    expect(document.body.textContent?.trim()).not.toBe('')
  }, 15000)
})
