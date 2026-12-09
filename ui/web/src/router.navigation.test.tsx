import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { routeTree } from '@/router'
import { INVITE_CODE, envelope, inventory, user } from '../test/fixtures'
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
  // The `queryClient` comes back because one case has to make a query go stale from outside the
  // UI: nothing a reader can click refetches the inventory, and that refetch is the only thing
  // that can discover a membership removed under an open tab.
  return { router, queryClient }
}

async function signIn() {
  await userEvent.type(await screen.findByLabelText(/email/i), user.email)
  await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
  await userEvent.click(screen.getByRole('button', { name: /sign in/i }))
}

describe('signing in with ?next=', () => {
  it('lands back on the invite page the reader came from', async () => {
    proxyLikeSession()
    const { router } = await mountAt(`/signin?next=${encodeURIComponent(`/invite/${INVITE_CODE}`)}`)

    await signIn()

    await vi.waitFor(() => expect(router.state.location.pathname).toBe(`/invite/${INVITE_CODE}`))
    // And the session survived the hop, so the invite renders its signed-in branch: the reader
    // is one click from joining rather than being asked to sign in again.
    expect(await screen.findByRole('button', { name: /join/i })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /create an account/i })).not.toBeInTheDocument()
  })

  it('lands on the inventories list when there is no next', async () => {
    proxyLikeSession()
    const { router } = await mountAt('/signin')

    await signIn()

    // `/` is not a page: it resumes the last inventory when there is one and hands the reader
    // the list when there is not. Nothing has been remembered here, so it is the list.
    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/inventories'))
    expect(await screen.findByRole('heading', { name: /your inventories/i })).toBeInTheDocument()
  })

  // The other half of `validateNext`, end to end. It is the half that makes this file worth
  // more than a regression test: a match's search is the parent's raw search merged with the
  // validator's result, so `?next=` reaches the component whatever `validateNext` said about it,
  // and only re-running the guard where the navigation is built keeps a mailed sign-in link from
  // deciding where a correct password lands.
  const hostile = ['//evil.example', '/\\evil.example', 'https://evil.example', 'javascript:1']
  it.each(hostile)('refuses next=%s and lands on the home route', async (next) => {
    proxyLikeSession()
    const { router } = await mountAt(`/signin?next=${encodeURIComponent(next)}`)

    await signIn()

    // The home route, which redirects on to the list: what matters is that it is ours.
    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/inventories'))
    expect(router.state.location.href).not.toContain('evil.example')
  })
})

/**
 * The other half of the signed-in tree: an inventory a tab is open on can stop existing while
 * it is open -- deleted by its owner, or the membership removed. Both answer 404, and neither is
 * an error screen: the reader is handed the list they can still reach, with a line saying why.
 */
describe('an inventory that is gone', () => {
  it('redirects to the inventories list with a reason rather than an error screen', async () => {
    server.use(
      http.get(`${base}/inventories/:inv`, () =>
        HttpResponse.json(envelope('not_found', 'no such inventory'), { status: 404 }),
      ),
    )
    const { router } = await mountAt(`/inv/${inventory.id}`)

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/inventories'))
    expect(await screen.findByText(/no longer available/i)).toBeInTheDocument()
  })

  it('leaves when the membership goes away under a tab that already loaded it', async () => {
    const { router, queryClient } = await mountAt(`/inv/${inventory.id}`)
    expect(await screen.findByRole('heading', { name: inventory.name })).toBeInTheDocument()

    // Removed as a member, or demoted, while the tab sat here. The loader ran once, on entry, so
    // only a refresh can find out -- and a refresh whose error is swallowed leaves the old role
    // on screen with react-query's last good body behind it, which is exactly the stale-role
    // state the role matrix exists to make unreachable.
    server.use(
      http.get(`${base}/inventories/:inv`, () =>
        HttpResponse.json(envelope('not_found', 'membership removed'), { status: 404 }),
      ),
    )
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: qk.inventory(inventory.id) })
    })

    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/inventories'))
    expect(await screen.findByText(/no longer available/i)).toBeInTheDocument()
  })
})

/**
 * The shell is the frame every later screen hangs in, so what it can render is decided by
 * whether the inventory scope reaches it. Context flows down: a provider inside the `/inv/$inv`
 * route is a descendant of the shell's own `<Outlet />` and the header above it would read null
 * forever -- silently, because every symptom is something that does not render. These two mount
 * the real tree at a real inventory, which is the only thing that can tell the difference.
 */
describe('the shell inside an inventory', () => {
  it('renders the inventory nav and selects the inventory in the switcher', async () => {
    await mountAt(`/inv/${inventory.id}`)

    const nav = await screen.findByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: /inventory settings/i })).toBeInTheDocument()
    // An owner is offered both sharing screens. The role gate hides rather than disables, so the
    // link either exists or it does not, and only an assertion on both sides of it can tell an
    // inverted gate from a correct one.
    expect(within(nav).getByRole('link', { name: /^people$/i })).toBeInTheDocument()
    expect(within(nav).getByRole('link', { name: /invite codes/i })).toBeInTheDocument()
    // The switcher knows where it is, rather than offering "Choose an inventory…" from inside
    // one of them.
    expect(await screen.findByRole('combobox', { name: 'Inventory' })).toHaveValue(inventory.id)
    expect(screen.getByRole('heading', { name: inventory.name })).toBeInTheDocument()
  })

  it('shows a rename in the header and in the switcher without a reload', async () => {
    // The scope is a query rather than the route's loader data precisely so this works: loader
    // data is the snapshot taken on entry and would still say Kitchen after the PATCH answered.
    let renamed = false
    server.use(
      http.patch(`${base}/inventories/:inv`, () => {
        renamed = true
        return HttpResponse.json({ ...inventory, name: 'Pantry' })
      }),
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([renamed ? { ...inventory, name: 'Pantry' } : inventory]),
      ),
    )
    await mountAt(`/inv/${inventory.id}/settings`)

    const field = await screen.findByLabelText('Inventory name')
    await userEvent.clear(field)
    await userEvent.type(field, 'Pantry')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))

    // The screen is "Inventory settings"; the inventory's own name stands under that title.
    expect(await screen.findByText('Pantry', { selector: 'p' })).toBeInTheDocument()
    expect(await screen.findByRole('option', { name: 'Pantry' })).toBeInTheDocument()
  })

  it('gives a viewer no owner-only control, and still scopes the shell', async () => {
    server.use(
      http.get(`${base}/inventories/:inv`, () =>
        HttpResponse.json({ ...inventory, role: 'viewer' }),
      ),
    )
    await mountAt(`/inv/${inventory.id}/settings`)

    expect(await screen.findByText(/only an owner can change/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Name')).not.toBeInTheDocument()
    // And the shell is scoped all the same: `caps` reached the screen through the same context
    // the header reads, which is what the Invites link hangs on.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    // Members is offered to a viewer too. That screen carries "Leave this inventory", which every
    // role may do, so hiding the link would trap a viewer in an inventory with no way out of it.
    expect(within(nav).getByRole('link', { name: /^people$/i })).toBeInTheDocument()
    expect(within(nav).queryByRole('link', { name: /invite codes/i })).not.toBeInTheDocument()
  })
})
