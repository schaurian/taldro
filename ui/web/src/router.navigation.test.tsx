import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'
import { INVITE_CODE, envelope, user } from '../test/fixtures'
import { base } from '../test/handlers'
import { server } from '../test/server'

/**
 * The one test in this suite that mounts the REAL route tree rather than a component with stub
 * routes around it. `validateNext` is tested as a pure function and `SignInPage` in isolation,
 * but the wiring between them -- signInRoute's `onSignedIn` handing `next` to `navigate()` -- is
 * the property the three-state invite design exists for: a stranger who follows an invite link,
 * takes the "Sign in" branch and signs in has to land back on the invite, not on the home route.
 *
 * It is also the only automated substitute for step 8.7 of the task's staging gate, which needs
 * a browser and a deployment.
 */

/**
 * `/me` the way the proxy answers it: a 401 until a login seals a cookie, the user afterwards.
 * A fixed 401 would make the invite page render its signed-out branch after the hop and hide
 * the very thing being asserted; a fixed 200 would let the sign-in page be skipped entirely.
 */
function proxyLikeSession() {
  let sealed = false
  server.use(
    http.get(`${base}/me`, () =>
      sealed
        ? HttpResponse.json(user)
        : HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
    ),
    http.post(`${base}/auth/login`, () => {
      sealed = true
      // No `token` in the body, exactly as the proxy answers: it lifted it into the cookie.
      return HttpResponse.json({ user })
    }),
  )
}

async function mountAt(href: string) {
  const queryClient = makeQueryClient()
  const router = createRouter({
    routeTree,
    defaultPreload: false,
    history: createMemoryHistory({ initialEntries: [href] }),
    context: { queryClient },
  })
  // Resolve the first match before rendering, so the first paint is synchronous.
  await router.load()
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>,
  )
  return router
}

async function signIn() {
  await userEvent.type(await screen.findByLabelText(/email/i), user.email)
  await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
  await userEvent.click(screen.getByRole('button', { name: /sign in/i }))
}

describe('signing in with ?next=', () => {
  it('lands back on the invite page the reader came from', async () => {
    proxyLikeSession()
    const router = await mountAt(`/signin?next=${encodeURIComponent(`/invite/${INVITE_CODE}`)}`)

    await signIn()

    await vi.waitFor(() => expect(router.state.location.pathname).toBe(`/invite/${INVITE_CODE}`))
    // And the session survived the hop, so the invite renders its signed-in branch: the reader
    // is one click from joining rather than being asked to sign in again.
    expect(await screen.findByRole('button', { name: /join/i })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /create an account/i })).not.toBeInTheDocument()
  })

  it('lands on the home route when there is no next', async () => {
    proxyLikeSession()
    const router = await mountAt('/signin')

    await signIn()

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(await screen.findByText(/signed in as/i)).toBeInTheDocument()
  })

  // The other half of `validateNext`, end to end. It is the half that makes this file worth
  // more than a regression test: a match's search is the parent's raw search merged with the
  // validator's result, so `?next=` reaches the component whatever `validateNext` said about it,
  // and only re-running the guard where the navigation is built keeps a mailed sign-in link from
  // deciding where a correct password lands.
  const hostile = ['//evil.example', '/\\evil.example', 'https://evil.example', 'javascript:1']
  it.each(hostile)('refuses next=%s and lands on the home route', async (next) => {
    proxyLikeSession()
    const router = await mountAt(`/signin?next=${encodeURIComponent(next)}`)

    await signIn()

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(router.state.location.href).not.toContain('evil.example')
  })
})
