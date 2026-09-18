import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { ResetPage } from '@/auth/ResetPage'

import { envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const TOKEN = 'r3set-t0ken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

async function type(next: string, repeat: string = next) {
  await userEvent.type(await screen.findByLabelText(/^new password$/i), next)
  await userEvent.type(screen.getByLabelText(/^repeat the new password$/i), repeat)
  await userEvent.click(screen.getByRole('button', { name: 'Set the password' }))
}

describe('ResetPage', () => {
  /**
   * The happy path, and the two things that have to happen with it: the token leaves the URL, and
   * the browser is signed out -- `POST /auth/reset` revokes EVERY token of the account, so the
   * sealed cookie this browser may still be holding names a bearer the API has forgotten, and the
   * next page load would be a 401 from a page that believes it is signed in.
   *
   * Mutation: drop the `signOut.mutate` from `onSuccess` -> `expect(loggedOut).toBe(1)` fails
   * with 0.
   */
  it('sets the password, forgets the link and signs this browser out', async () => {
    window.history.replaceState(null, '', `/reset?token=${TOKEN}`)
    const bodies: unknown[] = []
    let loggedOut = 0
    server.use(
      http.post(`${base}/auth/reset`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
      http.post(`${base}/auth/logout`, () => {
        loggedOut += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2')

    expect(
      await screen.findByText(
        'Your password is set. Every device that was signed in has been signed out.',
      ),
    ).toBeInTheDocument()
    expect(bodies).toEqual([{ token: TOKEN, new_password: 'hunter2hunter2' }])
    expect(loggedOut).toBe(1)
    expect(window.location.search).toBe('')
    expect(window.location.href).not.toContain(TOKEN)
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeInTheDocument()
  })

  /**
   * The API has no confirmation field, so a mismatch must not produce a request at all -- the same
   * rule and the same sentence as the account page's password card.
   * Mutation: submit anyway -> `expect(posts).toBe(0)` fails with 1.
   */
  it('refuses a mismatch without asking the server', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/reset`, () => {
        posts += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2', 'hunter2hunter3')

    expect(await screen.findByText('The two new passwords do not match.')).toBeInTheDocument()
    expect(posts).toBe(0)
  })

  /**
   * The two 410s, told apart, because the instruction differs: an expired link is worth asking
   * for again and a used one means somebody (probably you, a minute ago) already did it.
   * Mutation: use `e.message` instead of `linkFailure` -> `expect(await screen.findByText('That link has already been used.'))`
   * fails with the API's own words.
   */
  it('tells a used link from an expired one, and offers a new one', async () => {
    server.use(
      http.post(`${base}/auth/reset`, () =>
        HttpResponse.json(envelope('gone', 'spent', { reason: 'token_used' }), { status: 410 }),
      ),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('hunter2hunter2')

    expect(await screen.findByText('That link has already been used.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ask for a new link.' })).toBeInTheDocument()
  })

  /**
   * The API's password rule comes back as a `validation_failed` on `new_password`, and it belongs
   * on the field rather than in a banner.
   * Mutation: send the 422 to `ErrorBanner` -> `expect(await screen.findByLabelText(/^new password$/i)).toHaveAccessibleDescription(/at least 8/)`
   * fails.
   */
  it('puts the API password rule on the password field', async () => {
    server.use(
      http.post(`${base}/auth/reset`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'no', [
            { field: 'new_password', message: 'must be at least 8 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await renderWithRouter(<ResetPage token={TOKEN} />)
    await type('short')

    const field = await screen.findByLabelText(/^new password$/i)
    expect(field).toHaveAccessibleDescription(/at least 8/)
  })

  /**
   * Somebody typed `/reset` by hand, or a mail client mangled the link. There is nothing to post,
   * so there is no form.
   * Mutation: render the form with `token ?? ''` -> `expect(screen.queryByLabelText(/^new password$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('has no form when there is no link', async () => {
    await renderWithRouter(<ResetPage token={undefined} />)
    expect(
      await screen.findByText(
        'This page opens from a link in an email. Open the link we sent you.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText(/^new password$/i)).not.toBeInTheDocument()
  })
})
