import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { TokensPage } from '@/routes/account/TokensPage'

import { envelope, token } from '../../../test/fixtures'
import { base, tokens } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const CURRENT = 'Firefox on Linux'
const OTHER = 'Pixel 8'

async function mountTokens(onSignedOut = vi.fn(), queryClient = makeQueryClient()) {
  const rendered = await renderWithRouter(<TokensPage onSignedOut={onSignedOut} />, queryClient)
  return { onSignedOut, queryClient, ...rendered }
}

/** The open dialog, as a container to scope a query to. */
function openDialog(): HTMLElement {
  // `[role="dialog"]`, not the `dialog` element: the confirm is a Mantine `Modal` now, which is
  // a portalled div carrying the role rather than the native element. Same role, same accessible
  // name, same focus trap -- only the tag name changed.
  const dialog = document.querySelector('[role="dialog"]')
  if (dialog === null) throw new Error('no dialog is open')
  return dialog as HTMLElement
}

describe('TokensPage', () => {
  it('lists each token with its name, created date, last used and a current badge', async () => {
    await mountTokens()
    const rows = await screen.findAllByRole('listitem')
    expect(rows).toHaveLength(2)

    expect(within(rows[0]!).getByText(CURRENT)).toBeInTheDocument()
    expect(within(rows[0]!).getByText(/this browser/i)).toBeInTheDocument()
    expect(within(rows[0]!).getByText(/added .*2026/i)).toBeInTheDocument()
    expect(within(rows[0]!).getByText(/last used .*2026/i)).toBeInTheDocument()

    expect(within(rows[1]!).getByText(OTHER)).toBeInTheDocument()
    expect(within(rows[1]!).queryByText(/this browser/i)).not.toBeInTheDocument()
    // A token that has never been used says so; an empty cell reads as a rendering bug.
    expect(within(rows[1]!).getByText(/last used never/i)).toBeInTheDocument()
  })

  it('revokes another token with one confirm', async () => {
    let revoked = 0
    let revokedId = ''
    server.use(
      http.delete(`${base}/me/tokens/:id`, ({ params }) => {
        revoked += 1
        revokedId = String(params.id)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { onSignedOut } = await mountTokens()

    await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
    // Somebody else's device: one confirm, no word to type.
    await userEvent.click(screen.getByRole('button', { name: /^revoke$/i }))

    await vi.waitFor(() => expect(revoked).toBe(1))
    // The waitFor above passes the moment the counter first reaches 1; this fails if a second
    // DELETE arrives a tick later.
    expect(revoked).toBe(1)
    expect(revokedId).toBe(tokens[1]!.id)
    // Revoking somebody else's device is not a sign-out.
    expect(onSignedOut).not.toHaveBeenCalled()
  })

  it('warns specially before revoking the current one, and signs out afterwards', async () => {
    // Revoking the token this browser is using is a sign-out with extra steps. Saying so, and
    // then actually doing it, is the difference between a feature and a mystery.
    let revokedId = ''
    server.use(
      http.delete(`${base}/me/tokens/:id`, ({ params }) => {
        revokedId = String(params.id)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { onSignedOut } = await mountTokens()

    await userEvent.click(await screen.findByRole('button', { name: `Revoke ${CURRENT}` }))
    expect(within(openDialog()).getByText(/you will be signed out/i)).toBeInTheDocument()

    const confirm = screen.getByRole('button', { name: /^sign out this browser$/i })
    expect(confirm).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), CURRENT)
    await userEvent.click(confirm)

    await vi.waitFor(() => expect(onSignedOut).toHaveBeenCalled())
    expect(revokedId).toBe(tokens[0]!.id)
  })

  it('does not flash an error on the way out when the current token is the one revoked', async () => {
    // Revoking the current token destroys the bearer the sealed cookie still carries, so anything
    // that asks the API again is answered 401 -- and a 401 here lands in the list's own banner and
    // sits there for the whole of POST /auth/logout and the navigate away, reading as a failure at
    // the exact moment the thing the reader asked for succeeded. The list must not ask.
    let revoked = false
    let askedAfterRevoke = 0
    server.use(
      http.get(`${base}/me/tokens`, () => {
        if (!revoked) return HttpResponse.json(tokens)
        askedAfterRevoke += 1
        return HttpResponse.json(envelope('unauthorized', 'that token is gone'), { status: 401 })
      }),
      http.delete(`${base}/me/tokens/:id`, () => {
        revoked = true
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { onSignedOut } = await mountTokens()

    await userEvent.click(await screen.findByRole('button', { name: `Revoke ${CURRENT}` }))
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), CURRENT)
    await userEvent.click(screen.getByRole('button', { name: /^sign out this browser$/i }))

    // react-query awaits the mutation's own onSuccess before it calls the per-call one, so by the
    // time the sign-out is asked for, an invalidation would already have made its request and had
    // its 401 back. Counting the GETs is the assertion with teeth; the banner is what the reader
    // would have seen.
    await vi.waitFor(() => expect(onSignedOut).toHaveBeenCalled())
    expect(askedAfterRevoke).toBe(0)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByText(/that token is gone/i)).not.toBeInTheDocument()
  })

  it('keeps the list sorted with the current token first', async () => {
    server.use(
      http.get(`${base}/me/tokens`, () =>
        HttpResponse.json([
          token(2, { name: OTHER, last_used_at: '2026-03-01T00:00:00Z' }),
          token(3, { name: 'Old laptop', last_used_at: null }),
          token(1, { name: CURRENT, current: true, last_used_at: '2026-02-01T00:00:00Z' }),
        ]),
      ),
    )
    await mountTokens()

    const rows = await screen.findAllByRole('listitem')
    // The one you are holding first, then most recently used. A token never used is last: it is
    // the one whose fate matters least and the one whose name says least.
    expect(rows[0]).toHaveTextContent(CURRENT)
    expect(rows[1]).toHaveTextContent(OTHER)
    expect(rows[2]).toHaveTextContent('Old laptop')
  })

  it('shows a 404 on revoke as a stale list rather than an error', async () => {
    let gets = 0
    server.use(
      http.get(`${base}/me/tokens`, () => {
        gets += 1
        return HttpResponse.json(tokens)
      }),
      http.delete(`${base}/me/tokens/:id`, () =>
        HttpResponse.json(envelope('not_found', 'no such token'), { status: 404 }),
      ),
    )
    await mountTokens()

    await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
    await userEvent.click(screen.getByRole('button', { name: /^revoke$/i }))

    const notice = await screen.findByText(/already signed out/i)
    // Announced, not merely printed. The dialog closes and the row disappears in the same
    // moment, so a reader who is not looking at that corner of the page is told why; the
    // paragraph appears on a page that is already mounted, which is what needs the live region.
    // Asked for by its text and then checked, because the toast provider's own container is a
    // live region too and `getByRole('status')` would be ambiguous between the two.
    expect(notice).toHaveAttribute('role', 'status')
    expect(screen.getAllByRole('status')).toContain(notice)
    // Not an error: nothing failed that the reader can act on, the device is simply gone.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByText('no such token')).not.toBeInTheDocument()
    // The dialog has nothing left to confirm, and the list is asked for again.
    expect(screen.queryByRole('button', { name: /^revoke$/i })).not.toBeInTheDocument()
    await vi.waitFor(() => expect(gets).toBeGreaterThan(1))
  })

  it('keeps a refused revoke in the dialog the reader is looking at', async () => {
    server.use(
      http.delete(`${base}/me/tokens/:id`, () =>
        HttpResponse.json(envelope('forbidden', 'nope'), { status: 403 }),
      ),
    )
    await mountTokens()

    await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
    await userEvent.click(screen.getByRole('button', { name: /^revoke$/i }))

    expect(await within(openDialog()).findByText('nope')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^revoke$/i })).toBeInTheDocument()

    // And the refusal does not follow the reader into the next dialog.
    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))
    await userEvent.click(screen.getByRole('button', { name: `Revoke ${CURRENT}` }))
    expect(screen.queryByText('nope')).not.toBeInTheDocument()
  })
})
