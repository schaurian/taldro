import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { InvitePage } from '@/auth/InvitePage'
import { INVITE_EXPIRED } from '@/auth/inviteCopy'
import { SEATS_JOIN_REFUSED } from '@/plan/copy'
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

  /**
   * Joining as an editor would take a seat the inventory's plan does not have. The joiner is
   * not the plan's holder, so they get the two things they can do -- ask for a seat, or ask for
   * a viewer invite -- and no link to their own plan, which is not the one that is full.
   * Mutation: drop `planContext="join"` -> the alert reads the generic seat sentence.
   */
  it('says every seat is taken when joining would need one', async () => {
    server.use(
      http.post(`${base}/invites/:code/accept`, () =>
        HttpResponse.json(
          envelope('forbidden', 'every seat of the plan is taken', {
            reason: 'plan_seats_used',
            seats: 8,
            used: 8,
          }),
          { status: 403 },
        ),
      ),
    )
    await renderWithRouter(<InvitePage code={INVITE_CODE} />)
    await userEvent.click(await screen.findByRole('button', { name: /join/i }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(SEATS_JOIN_REFUSED)
    expect(within(alert).queryByRole('link')).not.toBeInTheDocument()
  })
})
