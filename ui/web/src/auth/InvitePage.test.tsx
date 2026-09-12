import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InvitePage } from '@/auth/InvitePage'
import { INVITE_CODE, envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

/**
 * A router, not only a QueryClient: the page renders `Link`s, and a `Link` reads the router out
 * of React context and asks it to build the href these tests assert on. The stubs carry the same
 * paths the real tree declares, so an href built here is the href the app would build.
 *
 * `router.load()` before `render` so the first match is already resolved and the tree paints
 * synchronously -- otherwise a `getBy*` immediately after `wrap` races the router's first commit.
 */
async function wrap(node: ReactNode) {
  const rootRoute = createRootRoute()
  const stub = (path: string, component: () => ReactNode) =>
    createRoute({ getParentRoute: () => rootRoute, path, component })
  const router = createRouter({
    routeTree: rootRoute.addChildren([
      stub('/', () => node),
      stub('/signin', () => null),
      stub('/register', () => null),
      stub('/invite/$code', () => null),
    ]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  })
  await router.load()
  return render(
    <QueryClientProvider client={makeQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

function signedOut() {
  server.use(
    http.get(`${base}/me`, () =>
      HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
    ),
  )
}

describe('InvitePage', () => {
  it('previews anonymously, naming the inventory and the role', async () => {
    // GET /invites/{code} needs no auth (API spec section 7), which is the whole point: a
    // stranger with the link must be able to see what they are being offered.
    signedOut()
    await wrap(<InvitePage code={INVITE_CODE} />)
    // By role, because the name is deliberately in both the heading and the sentence below it.
    expect(await screen.findByRole('heading', { name: /Garage/ })).toBeInTheDocument()
    expect(screen.getByText(/editor/)).toBeInTheDocument()
  })

  it('offers both branches when signed out and carries the code into each', async () => {
    signedOut()
    await wrap(<InvitePage code={INVITE_CODE} />)
    const create = await screen.findByRole('link', { name: /create an account/i })
    const signIn = screen.getByRole('link', { name: /sign in/i })
    expect(create).toHaveAttribute('href', expect.stringContaining(`invite=${INVITE_CODE}`))
    expect(signIn).toHaveAttribute('href', expect.stringContaining(`next=`))
    expect(signIn.getAttribute('href')).toContain(encodeURIComponent(`/invite/${INVITE_CODE}`))
  })

  it('offers Join when signed in, and reports the inventory it joined', async () => {
    await wrap(<InvitePage code={INVITE_CODE} />)
    await userEvent.click(await screen.findByRole('button', { name: /join/i }))
    expect(await screen.findByText(/Kitchen/)).toBeInTheDocument()
  })

  it('renders a 410 invite_expired as a terminal state, not a retryable error', async () => {
    // invite_expired is a 410, not a 409. Branching on status would miss it entirely.
    signedOut()
    server.use(
      http.get(`${base}/invites/:code`, () =>
        HttpResponse.json(envelope('invite_expired', 'This invite is no longer valid.'), {
          status: 410,
        }),
      ),
    )
    await wrap(<InvitePage code={INVITE_CODE} />)
    expect(await screen.findByText(/no longer valid/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /retry/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /join/i })).not.toBeInTheDocument()
  })

  it('renders an unknown code as a plain not-found', async () => {
    signedOut()
    await wrap(<InvitePage code="nope" />)
    expect(await screen.findByText(/no invite with that code/i)).toBeInTheDocument()
  })
})
