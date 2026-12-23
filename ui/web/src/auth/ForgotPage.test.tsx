import { fireEvent, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { JsonBodyType } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { ForgotPage } from '@/auth/ForgotPage'

import { envelope, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const SENTENCE = 'If that address has an account, a mail is on its way.'

async function ask(email = 'k@example.com') {
  await userEvent.type(await screen.findByLabelText(/^email$/i), email)
  await userEvent.click(screen.getByRole('button', { name: 'Send the link' }))
}

describe('ForgotPage', () => {
  /**
   * The security property of the whole flow, as a UI property: the page says exactly the same
   * thing whether or not the address has an account, because the API answers exactly the same
   * thing. The assertion is on the SENTENCE rather than on the request, because a page that
   * varied its wording would leak what the API refused to.
   * Mutation: branch on the response and say "We sent you a mail." -> `expect(await screen.findByText(SENTENCE))`
   * fails.
   */
  it('says the same thing for any address, and stops showing the form', async () => {
    const asked: unknown[] = []
    server.use(
      http.post(`${base}/auth/forgot`, async ({ request }) => {
        asked.push(await request.json())
        return new HttpResponse(null, { status: 202 })
      }),
    )
    await renderWithRouter(<ForgotPage />)
    await ask('nobody@example.com')

    expect(await screen.findByText(SENTENCE)).toBeInTheDocument()
    expect(asked).toEqual([{ email: 'nobody@example.com' }])
    // The form is gone: a second Send would send a second mail and cost a cooldown for nothing.
    expect(screen.queryByRole('button', { name: 'Send the link' })).not.toBeInTheDocument()
  })

  /**
   * The sentence arrives on a page that is already mounted, so it is announced. `role="status"`
   * is the app's polite region for exactly this (`TokensPage`'s "That device was already signed
   * out."), and the toast region is never speaking at the same moment.
   * Asked for by its text and then checked, rather than by `getByRole('status')`: the toast
   * provider mounts a live region of its own on every screen, so the role alone is ambiguous
   * between the two. This is `TokensPage.test.tsx`'s pattern for the same reason.
   * Mutation: render it as a plain `<Text>` -> `expect(notice).toHaveAttribute('role', 'status')`
   * fails, the paragraph having no role at all.
   */
  it('announces the answer', async () => {
    await renderWithRouter(<ForgotPage />)
    await ask()
    const notice = await screen.findByText(SENTENCE)
    expect(notice).toHaveAttribute('role', 'status')
    expect(screen.getAllByRole('status')).toContain(notice)
  })

  /**
   * The per-IP limit. It says nothing about the address -- the per-ADDRESS cooldown answers 202 on
   * purpose -- so it is safe to say out loud, and it has to be, or the reader presses Send again.
   * Mutation: fall through to `ErrorBanner` -> `expect(await screen.findByText('Too many requests from here. Try again in 30 seconds.'))`
   * fails, finding the API's own message instead.
   */
  it('says how long to wait when the server refuses for now', async () => {
    server.use(
      http.post(`${base}/auth/forgot`, () =>
        HttpResponse.json(envelope('rate_limited', 'slow down', { retry_after_seconds: 30 }), {
          status: 429,
          headers: { 'retry-after': '30' },
        }),
      ),
    )
    await renderWithRouter(<ForgotPage />)
    await ask()

    expect(
      await screen.findByText('Too many requests from here. Try again in 30 seconds.'),
    ).toBeInTheDocument()
    // Still askable: the answer is "wait", not "give up".
    expect(screen.getByRole('button', { name: 'Send the link' })).toBeInTheDocument()
  })

  /**
   * A bookmarked /forgot on a server with no mail. The link to this page is hidden there, so the
   * only way to arrive is by hand -- and an empty form that 503s on submit is worse than a page
   * that says why there is no form.
   * Mutation: render the form regardless -> `expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('offers no form at all on a server that sends no email', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    const asked = vi.fn()
    server.use(
      http.post(`${base}/auth/forgot`, () => (asked(), new HttpResponse(null, { status: 202 }))),
    )
    await renderWithRouter(<ForgotPage />)

    expect(
      await screen.findByText(
        'This server does not send email, so a password cannot be reset by mail. Ask whoever runs it.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText(/^email$/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Send the link' })).not.toBeInTheDocument()
    expect(asked).not.toHaveBeenCalled()
  })

  /**
   * The nightly Stryker survivors of #196 in this file: which failure goes to the banner, which
   * to the line of its own, and which to the field.
   */
  describe('its failures', () => {
    function answer(status: number, body: JsonBodyType) {
      server.use(http.post(`${base}/auth/forgot`, () => HttpResponse.json(body, { status })))
    }

    /**
     * Mutations: `forgot.error === null ? null : ...` -> `false` -> a network banner on a fresh
     * page; `ours === null ? null : ...` -> `false` -> an empty alert.
     */
    it('starts with no alert', async () => {
      await renderWithRouter(<ForgotPage />)
      await screen.findByLabelText(/^email$/i)
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    /** Mutations: `banner = err !== null && ...` -> `false`, `err === null`, or `ours !== null`. */
    it('banners a failure it has no sentence for', async () => {
      answer(500, envelope('internal', 'the mail queue is down'))
      await renderWithRouter(<ForgotPage />)
      await ask()
      expect(await screen.findByRole('alert')).toHaveTextContent('the mail queue is down')
    })

    /**
     * Mutations: `banner = ...` -> `true`, `ours === null` -> `true`, or either `&&` -> `||` ->
     * the API's own words in a banner as well as the page's sentence.
     */
    it('says a refusal it has a sentence for once', async () => {
      answer(429, envelope('rate_limited', 'slow down', { retry_after_seconds: 30 }))
      await renderWithRouter(<ForgotPage />)
      await ask()
      await screen.findByText(/Too many requests from here/)
      expect(screen.queryByText('slow down')).not.toBeInTheDocument()
      expect(screen.getAllByRole('alert')).toHaveLength(1)
    })

    /**
     * Mutations: `errors.size === 0` -> `true` or `!== 0` -> a field failure in the banner too;
     * `fieldError(errors, 'email')` -> `fieldError(errors, '')` -> on no field at all.
     */
    it('puts a validation failure on the email field and nowhere else', async () => {
      answer(
        422,
        envelope('validation_failed', 'invalid body', [
          { field: 'email', message: 'not an address' },
        ]),
      )
      await renderWithRouter(<ForgotPage />)
      await ask('nope')
      const box = screen.getByLabelText(/^email$/i)
      await vi.waitFor(() => expect(box).toHaveAccessibleDescription(/not an address/))
      expect(screen.queryByText('invalid body')).not.toBeInTheDocument()
    })

    /** Mutation: drop `e.preventDefault()` -> the browser submits the form and leaves the page. */
    it('keeps the submit in the page', async () => {
      await renderWithRouter(<ForgotPage />)
      const form = (await screen.findByLabelText(/^email$/i)).closest('form') as HTMLFormElement
      expect(fireEvent.submit(form)).toBe(false)
    })
  })
})
