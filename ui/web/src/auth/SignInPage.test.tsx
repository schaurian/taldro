import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { SignInPage } from '@/auth/SignInPage'
import { AppProviders } from '@/components/Providers'

import { envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

const signedIn = {
  user: { id: 'u', email: 'a@b.c', display_name: 'A', created_at: '2026-01-01T00:00:00Z' },
}

function wrap(node: ReactNode) {
  // `AppProviders` outermost, as `App` has it: every Mantine component throws without a
  // `MantineProvider` above it.
  return render(
    <AppProviders>
      <QueryClientProvider client={makeQueryClient()}>{node}</QueryClientProvider>
    </AppProviders>,
  )
}

describe('SignInPage', () => {
  it('shows the brand mark next to the wordmark, as the app header and the Android sign-in do', () => {
    const { container } = wrap(<SignInPage onSignedIn={() => {}} />)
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
    wrap(<SignInPage onSignedIn={onSignedIn} />)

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
    wrap(<SignInPage onSignedIn={onSignedIn} />)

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
    wrap(<SignInPage onSignedIn={() => {}} />)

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
    wrap(<SignInPage onSignedIn={() => {}} />)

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
    wrap(<SignInPage onSignedIn={onSignedIn} />)

    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2hunter2')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))

    await vi.waitFor(() => expect(onSignedIn).toHaveBeenCalledTimes(1))
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)
    expect(document.cookie).toBe('')
  })
})
