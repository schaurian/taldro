import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { SIGN_IN_WRONG } from '@/auth/copy'
import { SignInPage } from '@/auth/SignInPage'

import { envelope, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { expectLegalLinks } from '../../test/legal'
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

  /**
   * Release polish: the device-name hint names the screen by the word the nav uses. There is no
   * "Sessions page"; it is Devices. Mutation (SI1): the old wording -> fails.
   */
  it('points the device name at Devices, the screen the nav names', async () => {
    await wrap(<SignInPage onSignedIn={() => {}} />)
    expect(screen.getByText(/Shown under Devices/)).toBeInTheDocument()
    expect(screen.queryByText(/Sessions page/)).not.toBeInTheDocument()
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

  /**
   * Web audit 2026-12-25, #9: the server's lower-case "invalid email or password" and a request id
   * were the whole message. Mutation: drop the `message: SIGN_IN_WRONG` override -> the server's
   * sentence shows. Mutation: drop `e.status >= 500` in ErrorBanner -> `req-test` shows. Mutation:
   * drop `focusOnShow` -> focus stays on the Sign in button.
   */
  it('says a wrong password in the app’s words, without a request id, and focuses it', async () => {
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

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(SIGN_IN_WRONG)
    expect(alert).not.toHaveTextContent('Email or password is wrong.')
    expect(alert).not.toHaveTextContent('req-test')
    expect(alert).toHaveFocus()
    expect(screen.getByLabelText(/email/i)).toHaveValue('a@b.c')
  })

  /**
   * Web audit #4: Sign in stays focusable while the request is out, so focus is not dropped to
   * the body. Mutation: put back `disabled={signIn.isPending} loading={signIn.isPending}` on a
   * plain `Button` -> the button is `disabled` and this fails.
   */
  it('keeps Sign in focusable and inert while signing in', async () => {
    let calls = 0
    let release: () => void = () => {}
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.post(`${base}/auth/login`, async () => {
        calls += 1
        await held
        return HttpResponse.json(envelope('invalid_credentials', 'x'), { status: 401 })
      }),
    )
    await wrap(<SignInPage onSignedIn={() => {}} />)
    await userEvent.type(screen.getByLabelText(/email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/password/i), 'wrong')
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }))
    const busy = await screen.findByRole('button', { name: /signing in/i })
    expect(busy).not.toBeDisabled()
    expect(busy).toHaveAttribute('aria-disabled', 'true')
    expect(busy).toHaveFocus()
    await userEvent.click(busy)
    expect(calls).toBe(1)
    release()
    expect(await screen.findByRole('alert')).toBeInTheDocument()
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
  /**
   * A new server's owner is sent to "register" by the README and by setup.sh, and `/` lands on
   * sign-in. Without this link there was no way to register but typing `/register` by hand.
   * Shown on an invite-only server too: its first account needs no code.
   * Mutation (SI-REG): delete the "New here?" line -> `getByRole('link', { name: 'Create an
   * account' })` finds nothing.
   */
  it('links to register, on an invite-only server as well', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    await wrap(<SignInPage onSignedIn={() => {}} />)
    expect(screen.getByRole('link', { name: 'Create an account' })).toHaveAttribute(
      'href',
      '/register',
    )
  })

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

  /**
   * #336: nothing below the reset link's place moves when `GET /server` answers. jsdom has no
   * layout, so the claim is made on the column itself: the same children, in the same order,
   * before and after the answer, with the slot occupied by a placeholder that has nothing to
   * click. Mutation: drop the placeholder (render null while mail is unknown) -> red on the
   * child count, because the link's line then arrives as a new row above the device field.
   */
  it('keeps the reset link’s place from the first paint, so nothing below it moves', async () => {
    let answer: () => void = () => {}
    const answered = new Promise<void>((r) => {
      answer = r
    })
    server.use(
      http.get(`${base}/server`, async () => {
        await answered
        return HttpResponse.json(serverInfo({ email: true }))
      }),
    )
    await wrap(<SignInPage onSignedIn={() => {}} />)
    const button = await screen.findByRole('button', { name: 'Sign in' })
    const column = button.parentElement as HTMLElement
    const shape = () =>
      [...column.children].map((c) => `${c.tagName}${c.getAttribute('data-testid') ?? ''}`)
    const before = shape()
    const indexBefore = [...column.children].indexOf(button)

    // Unanswered: the slot is there, holds no link, and is invisible to a screen reader.
    const place = screen.getByTestId('forgot-place')
    expect(place.parentElement).toBe(column)
    expect(screen.queryByRole('link', { name: 'Forgot password?' })).not.toBeInTheDocument()
    expect(place).toHaveTextContent('Forgot password?')
    expect(place.querySelector('[aria-hidden="true"]')).toHaveStyle({ visibility: 'hidden' })

    answer()
    expect(await screen.findByRole('link', { name: 'Forgot password?' })).toBeInTheDocument()
    expect(shape()).toEqual(before)
    expect([...column.children].indexOf(button)).toBe(indexBefore)
    expect(screen.getByTestId('forgot-place')).toBe(place)
  })

  it('links the privacy policy', async () => {
    await wrap(<SignInPage onSignedIn={() => {}} />)
    await expectLegalLinks()
  })
})
