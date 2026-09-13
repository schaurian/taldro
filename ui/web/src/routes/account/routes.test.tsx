import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { routeTree } from '@/router'

import { envelope, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

/**
 * The two screens' exits, on the REAL route tree rather than with a spy for `onSignedOut`.
 *
 * Both are the same hazard, and it is the one the plan calls out: the sealed cookie still holds
 * a bearer the API no longer knows -- revoked, or belonging to an account that has just been
 * deleted -- so a page that merely navigates leaves a browser that believes it is signed in and
 * 401s on everything. Clearing the cookie is `POST /auth/logout`, and that it is actually called
 * is what these assert. A spy on the page's callback cannot see it: the wiring is the route's.
 */
async function mountAt(href: string) {
  const queryClient = makeQueryClient()
  const router = createRouter({
    routeTree,
    defaultPreload: false,
    history: createMemoryHistory({ initialEntries: [href] }),
    context: { queryClient },
  })
  await router.load()
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>,
  )
  await act(async () => {
    await Promise.resolve()
  })
  return { router, queryClient }
}

function countLogouts(): () => number {
  let logouts = 0
  server.use(
    http.post(`${base}/auth/logout`, () => {
      logouts += 1
      return new HttpResponse(null, { status: 204 })
    }),
  )
  return () => logouts
}

describe('account routes', () => {
  it('clears the cookie and lands on /signin after revoking the current token', async () => {
    const logouts = countLogouts()
    const { router } = await mountAt('/account/tokens')

    await userEvent.click(await screen.findByRole('button', { name: 'Revoke Firefox on Linux' }))
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), 'Firefox on Linux')
    await userEvent.click(screen.getByRole('button', { name: /^sign out this browser$/i }))

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(logouts()).toBe(1)
  })

  it('clears the cookie and lands on /signin after deleting the account', async () => {
    const logouts = countLogouts()
    // The proxy's own answer once the account is gone: /me is a 401, whatever the cookie still
    // holds. A fixed 200 here would let the session query put the deleted user straight back
    // into the cache and hide exactly what this asserts.
    let deleted = false
    server.use(
      http.delete(`${base}/me`, () => {
        deleted = true
        return new HttpResponse(null, { status: 204 })
      }),
      http.get(`${base}/me`, () =>
        deleted
          ? HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 })
          : HttpResponse.json(user),
      ),
    )
    const { router, queryClient } = await mountAt('/account')

    await userEvent.click(await screen.findByRole('button', { name: /^delete my account$/i }))
    await userEvent.type(screen.getByLabelText(/^your password$/i), 'hunter2')
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), user.email)
    await userEvent.click(screen.getByRole('button', { name: /^delete account$/i }))

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(logouts()).toBe(1)
    // And nothing cached belongs to the account that no longer exists.
    await vi.waitFor(() => expect(queryClient.getQueryData(qk.me())).toBeNull())
  })
})
