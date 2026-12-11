import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import { HttpResponse, delay, http } from 'msw'
import { StrictMode } from 'react'
import { afterEach, describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { VerifyPage } from '@/auth/VerifyPage'
import { AppProviders } from '@/components/Providers'

import { envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const TOKEN = 'v3rify-t0ken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

describe('VerifyPage', () => {
  it('posts the token, says so, and takes it out of the URL', async () => {
    window.history.replaceState(null, '', `/verify?token=${TOKEN}`)
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/auth/verify`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(await screen.findByText('Your email address is confirmed.')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Email confirmed' })).toBeInTheDocument()
    expect(bodies).toEqual([{ token: TOKEN }])
    expect(window.location.search).toBe('')
    expect(window.location.href).not.toContain(TOKEN)
    // One link, and it does both jobs: the index route's guard sends a signed-out reader to the
    // sign-in form and lets a signed-in one straight through.
    expect(screen.getByRole('link', { name: 'Continue to taldro' })).toBeInTheDocument()
  })

  /**
   * The token is SINGLE USE. React's StrictMode mounts an effect, cleans it up and mounts it
   * again on the SAME instance, so an unguarded POST here would spend the link on the first run
   * and read `410 token_used` on the second -- telling somebody their working link had failed.
   * `main.tsx` renders the whole app inside `<StrictMode>`, so this is not hypothetical.
   *
   * The shape of this test is load-bearing, and was arrived at by measuring rather than by
   * assuming. `<StrictMode>` is the OUTERMOST element, exactly as it is in `main.tsx`: React
   * double-runs the effect there, and does NOT when `StrictMode` sits below the providers or
   * inside `renderWithRouter` (which mounts the page in `RouterProvider`'s first transition).
   * Written either of those ways, this test passes whether or not the guard exists -- which is
   * worse than no test at all.
   *
   * The reply never arrives (`delay('infinite')`), so the page stays on "Confirming your email
   * address…" -- the one state that renders no `Link`, and therefore the one that needs no
   * router. Both effect runs have fired by the time the first POST is observed.
   *
   * Mutation: delete the `sent` ref guard from the effect -> `expect(posts).toBe(1)` fails with 2.
   */
  it('posts exactly once when its effect is mounted twice', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/verify`, async () => {
        posts += 1
        await delay('infinite')
        return new HttpResponse(null, { status: 204 })
      }),
    )
    render(
      <StrictMode>
        <AppProviders>
          <QueryClientProvider client={makeQueryClient()}>
            <VerifyPage token={TOKEN} />
          </QueryClientProvider>
        </AppProviders>
      </StrictMode>,
    )

    expect(await screen.findByText('Confirming your email address…')).toBeInTheDocument()
    await waitFor(() => expect(posts).toBeGreaterThan(0))
    expect(posts).toBe(1)
  })

  /**
   * The two 410s again, and the instruction that goes with them here: there is no anonymous way
   * to ask for a new verification link, so the sentence sends the reader to their account.
   * Mutation: reuse `/reset`'s "Ask for a new link." -> `expect(await screen.findByText('Sign in and ask for a new one from your account.'))`
   * fails.
   */
  it('says what to do about an expired link', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('gone', 'expired', { reason: 'token_expired' }), {
          status: 410,
        }),
      ),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(await screen.findByText('That link has expired.')).toBeInTheDocument()
    // Final verification 2026-12-11: every state was titled "Email confirmed", this one too.
    // Mutation: title the failure with VERIFY_DONE_TITLE again -> this heading is not found.
    expect(screen.getByRole('heading', { name: 'Confirm your email' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Email confirmed' })).not.toBeInTheDocument()
    expect(screen.getByText('Sign in and ask for a new one from your account.')).toBeInTheDocument()
  })

  /**
   * The email-change race the API names: the new address was taken while the link was in the
   * mail. The account is not broken and nothing was lost, and the sentence has to say so.
   * Mutation: fall through to `e.message` -> `expect(await screen.findByText('That address now belongs to another account, so your account keeps the one it had.'))`
   * fails.
   */
  it('explains a new address that was taken meanwhile', async () => {
    server.use(
      http.post(`${base}/auth/verify`, () =>
        HttpResponse.json(envelope('email_taken', 'taken'), { status: 409 }),
      ),
    )
    await renderWithRouter(<VerifyPage token={TOKEN} />)

    expect(
      await screen.findByText(
        'That address now belongs to another account, so your account keeps the one it had.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * No token: nothing to post, and nothing is posted.
   * Mutation: fire the mutation with `token ?? ''` -> `expect(posts).toBe(0)` fails with 1.
   */
  it('asks nothing when there is no link', async () => {
    let posts = 0
    server.use(
      http.post(`${base}/auth/verify`, () => {
        posts += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<VerifyPage token={undefined} />)

    expect(
      await screen.findByText(
        'This page opens from a link in an email. Open the link we sent you.',
      ),
    ).toBeInTheDocument()
    // Mutation: title the missing-link state with VERIFY_DONE_TITLE again -> this heading is not found.
    expect(screen.getByRole('heading', { name: 'Confirm your email' })).toBeInTheDocument()
    expect(posts).toBe(0)
  })
})
