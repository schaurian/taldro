import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { SignInPage } from '@/auth/SignInPage'

import { envelope, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const signedIn = {
  user: { id: 'u', email: 'a@b.c', display_name: 'A', created_at: '2026-01-01T00:00:00Z' },
}

/**
 * The page now carries a `Link` to `/forgot`, and `createLink` components read the router out of
 * context -- so a bare `render` is no longer enough. `renderWithRouter` supplies the same
 * providers this helper did plus a stub tree, and returns the same `container`.
 */
async function wrap(node: ReactNode) {
  return renderWithRouter(node)
}

describe('SignInPage', () => {
  it('shows the brand mark next to the wordmark, as the app header and the Android sign-in do', async () => {
    const { container } = await wrap(<SignInPage onSignedIn={() => {}} />)
    const mark = container.querySelector('.taldro-mark')
    expect(mark).not.toBeNull()
    expect(mark?.querySelector('img.taldro-mark-light')).toHaveAttribute('src', '/taldro-mark.svg')
    expect(mark?.querySelector('img.taldro-mark-dark')).toHaveAttribute(
      'src',
      '/taldro-mark-dark.svg',
    )
    expect(mark?.nextElementSibling?.textContent).toBe('taldro')
  })

  it('sends email, password, a token name and remember, and calls onSignedIn', async () => {
    const seen: unknown[] = []
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/login`, async ({ request }) => {
        urls.push(request.url)
        seen.push(await request.json())
        return HttpResponse.json(signedIn)
      }),
    )
    const onSignedIn = vi.fn()
    await wrap(<SignInPage onSignedIn={onSignedIn} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    await vi.waitFor(() => expect(onSignedIn).toHaveBeenCalledTimes(1))
    expect(seen[0]).toMatchObject({ email: 'a@b.c', password: 'hunter2hunter2' })
    expect((seen[0] as { token_name: string }).token_name.length).toBeGreaterThan(0)
    // "Stay signed in" is checked by default, so no remember parameter is sent.
    expect(urls[0]).not.toContain('remember=0')
  })

  it('sends remember=0 when the box is unchecked', async () => {
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/login`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json(signedIn)
      }),
    )
    const onSignedIn = vi.fn()
    await wrap(<SignInPage onSignedIn={onSignedIn} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByLabelText(/stay signed in/i))
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    await vi.waitFor(() => expect(onSignedIn).toHaveBeenCalledTimes(1))
    expect(urls[0]).toContain('remember=0')
  })

  it('shows the API message on invalid_credentials and keeps the form', async () => {
    server.use(
      http.post(`${base}/auth/login`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'Email or password is wrong.'), {
          status: 401,
        }),
      ),
    )
    await wrap(<SignInPage onSignedIn={() => {}} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'wrong')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is wrong.')
    expect(screen.getByLabelText(/email/i)).toHaveValue('a@b.c')
  })

  it('binds a validation_failed field error to its input', async () => {
    server.use(
      http.post(`${base}/auth/login`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'token_name', message: 'must be 1 to 100 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await wrap(<SignInPage onSignedIn={() => {}} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    const name = await screen.findByLabelText(/this device/i)
    expect(name).toHaveAttribute('aria-invalid', 'true')
    expect(await screen.findByText(/must be 1 to 100 characters/)).toBeInTheDocument()
  })

  it('never puts the password or a token anywhere page script can read it back', async () => {
    // The whole point of the proxy: nothing here may stash a credential for later.
    server.use(http.post(`${base}/auth/login`, () => HttpResponse.json(signedIn)))
    const onSignedIn = vi.fn()
    await wrap(<SignInPage onSignedIn={onSignedIn} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    await vi.waitFor(() => expect(onSignedIn).toHaveBeenCalledTimes(1))
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)
    expect(document.cookie).toBe('')
  })
  /**
   * The link exists exactly where the server can honour it. This is the test that proves the
   * gate, so it drives BOTH servers rather than only the happy one.
   * Mutation: render the link unconditionally -> the second half fails on
   * `expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()`.
   */
  it('offers Forgot password? only when the server sends mail', async () => {
    const first = await wrap(<SignInPage onSignedIn={() => {}} />)
    expect(await screen.findByRole('link', { name: 'Forgot password?' })).toHaveAttribute(
      'href',
      '/forgot',
    )
    first.unmount()

    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await wrap(<SignInPage onSignedIn={() => {}} />)
    await screen.findByRole('button', { name: 'Sign in' })
    // The capability query has to have answered before "nothing is rendered" means anything, and
    // the button above is the page's own proof that it has painted.
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()
  })
})
