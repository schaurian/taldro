import { QueryClientProvider } from '@tanstack/react-query'
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { RegisterPage } from '@/auth/RegisterPage'
import { INVITE_CODE, envelope, inventory, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

/** Same reason as InvitePage.test.tsx: the page renders a `Link`, and `Link` needs a router. */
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

describe('RegisterPage', () => {
  it('prefills the invite code and sends it', async () => {
    const bodies: unknown[] = []
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        urls.push(request.url)
        bodies.push(await request.json())
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await wrap(<RegisterPage initialInviteCode={INVITE_CODE} onRegistered={onRegistered} />)

    expect(screen.getByLabelText(/invite code/i)).toHaveValue(INVITE_CODE)
    await userEvent.type(screen.getByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(bodies[0]).toMatchObject({
      email: 'new@taldro.test',
      password: 'hunter2hunter2',
      display_name: 'New Person',
      invite_code: INVITE_CODE,
    })
    // "Stay signed in" is checked by default, so no remember parameter is sent.
    expect(urls[0]).not.toContain('remember=0')
  })

  it('sends remember=0 when the box is unchecked', async () => {
    // `remember` never reaches the API: the proxy strips it and uses it to pick the sealed
    // cookie's lifetime. A register that dropped it would hand a 30-day cookie to someone who
    // asked for a tab-lifetime one, and nothing in the response would say so.
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/register`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await wrap(<RegisterPage onRegistered={onRegistered} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'first@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'First')
    await userEvent.click(screen.getByLabelText(/stay signed in/i))
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(urls[0]).toContain('remember=0')
  })

  it('omits invite_code entirely when the field is empty', async () => {
    // The very first user of an instance registers without one, and the field is nullable in
    // the schema — but sending "" would be a 422 on a field the user left blank on purpose.
    const bodies: Record<string, unknown>[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        bodies.push((await request.json()) as Record<string, unknown>)
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await wrap(<RegisterPage onRegistered={onRegistered} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'first@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'First')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(bodies[0]).not.toHaveProperty('invite_code')
  })

  it('binds email_taken to the email field and links to sign in', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('email_taken', 'That email already has an account.'), {
          status: 409,
        }),
      ),
    )
    await wrap(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'seed@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'Seed')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/^email/i)).toHaveAttribute('aria-invalid', 'true')
    // Scoped to the message: the page's footer offers a second "Sign in" link, and the one this
    // test is about is the one rendered next to the taken address.
    const message = screen.getByText(/already has an account/i)
    expect(within(message).getByRole('link', { name: /sign in/i })).toBeInTheDocument()
  })

  it('binds each validation_failed field to its own input', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'password', message: 'must be 8 to 128 characters' },
            { field: 'display_name', message: 'must not be empty' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await wrap(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'short')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    // The API's sentence, not the static hint below the field, which also says "8 to 128".
    expect(await screen.findByText(/must be 8 to 128 characters/)).toBeInTheDocument()
    expect(screen.getByText(/must not be empty/)).toBeInTheDocument()
    expect(screen.getByLabelText(/^password/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByLabelText(/display name/i)).toHaveAttribute('aria-invalid', 'true')
  })

  it('renders invite_expired against the invite field', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('invite_expired', 'This invite is no longer valid.'), {
          status: 410,
        }),
      ),
    )
    await wrap(<RegisterPage initialInviteCode="expired" onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/invite code/i)).toHaveAttribute('aria-invalid', 'true')
  })
})
