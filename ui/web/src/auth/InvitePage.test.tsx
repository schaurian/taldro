import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { InvitePage } from '@/auth/InvitePage'
import { INVITE_EXPIRED } from '@/auth/inviteCopy'
import { INVITE_CODE, envelope, inventory } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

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
    await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    // By role, because the name is deliberately in both the heading and the sentence below it.
    expect(await screen.findByRole('heading', { name: /Garage/ })).toBeInTheDocument()
    expect(screen.getByText(/editor/)).toBeInTheDocument()
  })

  it('offers both branches when signed out and carries the code into each', async () => {
    signedOut()
    await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    const create = await screen.findByRole('link', { name: /create an account/i })
    const signIn = screen.getByRole('link', { name: /sign in/i })
    expect(create).toHaveAttribute('href', expect.stringContaining(`invite=${INVITE_CODE}`))
    expect(signIn).toHaveAttribute('href', expect.stringContaining(`next=`))
    expect(signIn.getAttribute('href')).toContain(encodeURIComponent(`/invite/${INVITE_CODE}`))
  })

  it('offers Join when signed in, and lands on the inventory it joined', async () => {
    // Task 3 stopped at the success line because `/inv/$inv` did not exist yet. It does now, so
    // accepting an invite ends where the reader wanted to be rather than on a page about it.
    const { router } = await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    await userEvent.click(await screen.findByRole('button', { name: /join/i }))
    await vi.waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${inventory.id}`))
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
    await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    expect(await screen.findByText(/no longer valid/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /retry/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /join/i })).not.toBeInTheDocument()
  })

  it('refuses a signed-in removed member on the preview in the table wording, offering no join', async () => {
    // The API answers a removed member's preview with the accept's own 410; the page words it from
    // `inviteCopy.ts`, the table Android maps onto, never from the server's message.
    // Mutation: render `e.message` for invite_expired -> the exact-text assertion fails.
    server.use(
      http.get(`${base}/invites/:code`, () =>
        HttpResponse.json(envelope('invite_expired', 'server words'), { status: 410 }),
      ),
    )
    await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    expect(await screen.findByRole('alert')).toHaveTextContent(INVITE_EXPIRED)
    expect(screen.queryByText('server words')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /join/i })).not.toBeInTheDocument()
  })

  it('renders an unknown code as a plain not-found', async () => {
    signedOut()
    await renderWithRouter(<InvitePage code="nope" />)
    expect(await screen.findByText(/no invite with that code/i)).toBeInTheDocument()
  })

  /** The nightly Stryker survivors of #196 in this file. */
  describe('the rest of the page', () => {
    /** Mutation: `e.code === 'not_found'` -> `true` -> every failure reads as an unknown code. */
    it('says a failure that is neither expired nor unknown in the API words', async () => {
      signedOut()
      server.use(
        http.get(`${base}/invites/:code`, () =>
          HttpResponse.json(envelope('internal', 'the server broke'), { status: 500 }),
        ),
      )
      await renderWithRouter(<InvitePage code={INVITE_CODE} />)
      expect(await screen.findByRole('alert')).toHaveTextContent('the server broke')
    })

    /**
     * Mutation: `session.data !== undefined` -> `true` -> a session that could not be read (no
     * data, after its retries) is taken for a signed-in one, and Join is offered to nobody.
     */
    it('offers no Join when it could not find out who is signed in', async () => {
      server.use(
        http.get(`${base}/me`, () =>
          HttpResponse.json(envelope('internal', 'down'), { status: 500 }),
        ),
      )
      await renderWithRouter(<InvitePage code={INVITE_CODE} />)
      // `useSession` retries twice before it gives up: about three seconds of backoff.
      await screen.findByRole('link', { name: /create an account/i }, { timeout: 10_000 })
      expect(screen.queryByRole('button', { name: /join/i })).not.toBeInTheDocument()
    })

    /**
     * Mutations: `accept.isPending || accept.isSuccess` -> `false`, `true` or `&&` on the
     * disabled flag or the label, or `'Joining…'` -> `''` -> a second press of a one-use code, or
     * a button that says it is joining before anybody pressed it.
     */
    it('stays busy from the press until the page changes', async () => {
      server.use(
        http.post(`${base}/invites/:code/accept`, async () => {
          await delay('infinite')
          return HttpResponse.json(null)
        }),
      )
      await renderWithRouter(<InvitePage code={INVITE_CODE} />)
      const join = await screen.findByRole('button', { name: 'Join this inventory' })
      expect(join).toBeEnabled()
      await userEvent.click(join)
      const busy = await screen.findByRole('button', { name: 'Joining…' })
      expect(busy).toBeDisabled()
    })

    /** Mutation: `replace: true` -> `false` -> Back returns to an invite whose code is spent. */
    it('replaces the invite in the history when it lands on the inventory', async () => {
      const { router } = await renderWithRouter(<InvitePage code={INVITE_CODE} />)
      const before = router.history.length
      await userEvent.click(await screen.findByRole('button', { name: /join/i }))
      await vi.waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${inventory.id}`))
      expect(router.history.length).toBe(before)
    })

    /** Mutations: either `{' '}` -> `''` -> "Already have one?Sign inand you will ...". */
    it('reads the sign-in sentence with its spaces', async () => {
      signedOut()
      await renderWithRouter(<InvitePage code={INVITE_CODE} />)
      const link = await screen.findByRole('link', { name: /sign in/i })
      expect(link.parentElement).toHaveTextContent(
        'Already have one? Sign in and you will come straight back here.',
        { normalizeWhitespace: false },
      )
    })
  })
})
