import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { TokensPage } from '@/routes/account/TokensPage'

import { createdToken, envelope, token } from '../../../test/fixtures'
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
    expect(within(rows[0]!).getByText('This device')).toBeInTheDocument()
    // One line now, in the app's order: last used first, because which device is the stale
    // one is the question this row is read for (row A6).
    expect(within(rows[0]!).getByText(/^last used .* · signed in /i)).toBeInTheDocument()

    expect(within(rows[1]!).getByText(OTHER)).toBeInTheDocument()
    expect(within(rows[1]!).queryByText('This device')).not.toBeInTheDocument()
    // A token that has never been used says nothing about it -- `tokenSubtitle` drops the
    // clause rather than printing "last used never", which is what `SettingsScreen.kt` does.
    expect(within(rows[1]!).getByText(/^signed in /i)).toBeInTheDocument()
    expect(within(rows[1]!).queryByText(/last used/i)).not.toBeInTheDocument()
  })

  /**
   * The row actions are the spec's destructive INLINE button (monochrome spec §3): red text with
   * an icon on no fill, never red alone -- a bin to revoke, the way out to sign this browser out.
   * Mutation: drop the button's `leftSection` -> both `querySelector`s return null.
   */
  it('gives each revoke an icon, never the red alone', async () => {
    await mountTokens()
    const out = await screen.findByRole('button', { name: `Sign out ${CURRENT}` })
    const revoke = screen.getByRole('button', { name: `Revoke ${OTHER}` })
    expect(out.querySelector('[data-icon="log-out"]')).not.toBeNull()
    expect(revoke.querySelector('[data-icon="trash-2"]')).not.toBeNull()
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

    await userEvent.click(await screen.findByRole('button', { name: `Sign out ${CURRENT}` }))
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

    await userEvent.click(await screen.findByRole('button', { name: `Sign out ${CURRENT}` }))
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
    await userEvent.click(screen.getByRole('button', { name: `Sign out ${CURRENT}` }))
    expect(screen.queryByText('nope')).not.toBeInTheDocument()
  })
})

/** Row A6 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android devices block', () => {
  it('badges the device you are holding (row A6)', async () => {
    await mountTokens()
    expect(await screen.findByText('This device')).toBeInTheDocument()
  })

  it('dates a device the way the app does (row A6)', async () => {
    server.use(
      http.get(`${base}/me/tokens`, () =>
        HttpResponse.json([
          token(5, {
            name: 'Pixel 8',
            last_used_at: new Date(Date.now() - 2 * 60_000 - 5_000).toISOString(),
            created_at: '2026-03-01T09:00:00Z',
          }),
        ]),
      ),
    )
    await mountTokens()
    // Last used FIRST: which device is the stale one is the question this row is read for.
    expect(
      await screen.findByText(/^last used 2 minutes ago · signed in 1 Mar, \d\d:\d\d$/),
    ).toBeInTheDocument()
  })

  it('says nothing about a device that has never been used (row A6)', async () => {
    server.use(
      http.get(`${base}/me/tokens`, () =>
        HttpResponse.json([
          token(6, { name: 'Pixel 8', last_used_at: null, created_at: '2026-03-01T09:00:00Z' }),
        ]),
      ),
    )
    await mountTokens()
    expect(await screen.findByText(/^signed in 1 Mar, \d\d:\d\d$/)).toBeInTheDocument()
    expect(screen.queryByText(/last used/)).not.toBeInTheDocument()
  })

  it('names the revoke control, and calls the current one a sign-out (row A6)', async () => {
    await mountTokens()
    await screen.findByText('This device')
    // The visible words are the app's two; the device's name stays in the ACCESSIBLE name, so
    // two rows whose buttons read the same thing are still told apart by a screen reader.
    expect(screen.getByRole('button', { name: `Sign out ${CURRENT}` })).toHaveTextContent(
      'Sign out',
    )
    expect(screen.getByRole('button', { name: `Revoke ${OTHER}` })).toHaveTextContent('Revoke')
  })
  /**
   * The three facts the row gained. Badges rather than columns, because this list is cards on a
   * phone -- and each is a WORD, so nothing is carried by colour.
   * Mutation: read `t.read_only` but never render the badge -> `expect(within(api).getByText('Read-only'))`
   * fails.
   */
  it('shows the kind, the expiry and the read-only mark on an API token', async () => {
    server.use(
      http.get(`${base}/me/tokens`, () =>
        HttpResponse.json([
          token(1, { name: 'Firefox on Linux', current: true }),
          token(5, {
            name: 'Backup script',
            kind: 'api',
            read_only: true,
            expires_at: '2099-01-01T00:00:00Z',
            last_used_at: null,
          }),
        ]),
      ),
    )
    await mountTokens()
    const rows = await screen.findAllByRole('listitem')
    const api = rows.find((r) => within(r).queryByText('Backup script') !== null)
    expect(api).toBeDefined()
    expect(within(api!).getByText('Script key')).toBeInTheDocument()
    expect(within(api!).getByText('Read-only')).toBeInTheDocument()
    expect(within(api!).getByText(/^added .* · expires /)).toBeInTheDocument()

    // And none of the three appears on a login, which has no expiry to speak of.
    const session = rows.find((r) => within(r).queryByText('Firefox on Linux') !== null)
    expect(within(session!).queryByText('Script key')).not.toBeInTheDocument()
    expect(within(session!).queryByText('Read-only')).not.toBeInTheDocument()
    expect(within(session!).queryByText(/never expires/)).not.toBeInTheDocument()
  })

  /**
   * The action, and that it opens the dialog rather than creating anything.
   * Mutation: mount the dialog with `open` hard-coded true -> `expect(document.querySelector('[role="dialog"]')).toBeNull()`
   * before the click fails.
   */
  it('opens the create dialog from the page, and creates nothing by itself', async () => {
    let created = 0
    server.use(
      http.post(`${base}/me/tokens`, () => {
        created += 1
        return HttpResponse.json(createdToken(), { status: 201 })
      }),
    )
    await mountTokens()
    await screen.findAllByRole('listitem')
    expect(document.querySelector('[role="dialog"]')).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: 'Create script key' }))
    expect(await screen.findByRole('dialog', { name: 'Create a script key' })).toBeInTheDocument()
    expect(created).toBe(0)
  })

  it('is called Devices, the name the nav gives it', async () => {
    await mountTokens()
    expect(await screen.findByRole('heading', { level: 1, name: 'Devices' })).toBeInTheDocument()
  })

  /** The nightly Stryker survivors of #196 in this file. */
  describe('the rest of the page', () => {
    /**
     * Mutations: `a.current !== b.current` -> `true`; `b.last_used_at ?? ''` -> `&& ''`, or its
     * `''` -> `'Stryker was here!'` -> the most recently used is no longer first, or a device
     * never used is not last.
     */
    it('sorts the other devices by when they were last used, never-used last', async () => {
      server.use(
        http.get(`${base}/me/tokens`, () =>
          HttpResponse.json([
            token(2, { name: 'January', last_used_at: '2026-01-01T00:00:00Z' }),
            token(3, { name: 'Never', last_used_at: null }),
            token(4, { name: 'March', last_used_at: '2026-03-01T00:00:00Z' }),
            token(5, { name: 'February', last_used_at: '2026-02-01T00:00:00Z' }),
          ]),
        ),
      )
      await mountTokens()
      const rows = await screen.findAllByRole('listitem')
      for (const [i, name] of ['March', 'February', 'January', 'Never'].entries()) {
        expect(rows[i]).toHaveTextContent(name)
      }
      expect(screen.getByRole('list', { name: 'Devices' })).toHaveStyle({ listStyle: 'none' })
    })

    /** Mutation: `tabIndex={-1}` -> `+1`. */
    it('lets the router focus its heading without putting it in the tab order', async () => {
      await mountTokens()
      expect(await screen.findByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
    })

    /**
     * Mutations: the banner's `onRetry` -> `() => undefined`; `tokens.isSuccess && list.length
     * === 0` -> `true`, `false`, `||`, or `!==` -> "No devices" under a failure, over a list, or
     * never.
     */
    it('retries a list that failed, and says No devices only of an empty list', async () => {
      let fail = true
      server.use(
        http.get(`${base}/me/tokens`, () =>
          fail
            ? // Not retried by react-query on its own (a 4xx), so the banner's Retry is the way.
              HttpResponse.json(envelope('bad_request', 'the list broke'), { status: 400 })
            : HttpResponse.json([]),
        ),
      )
      await mountTokens()
      await screen.findByRole('button', { name: 'Retry' })
      expect(screen.queryByText('No devices')).not.toBeInTheDocument()
      fail = false
      await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
      expect(await screen.findByText('No devices')).toBeInTheDocument()
    })

    it('says nothing about no devices over a list that has some', async () => {
      await mountTokens()
      await screen.findAllByRole('listitem')
      expect(screen.queryByText('No devices')).not.toBeInTheDocument()
    })

    /**
     * Mutations: the dialog's title -> its other arm, `''` or `` ` ``, or `target?.name ?? ''`
     * -> `&& ''`; the body's `target?.current === true` -> `true`, or its template -> `` ` ``
     * or `target?.name && 'That device'`; `onCancel` -> `{}` -> Cancel leaves it open.
     */
    it('names the device in the revoke dialog, and Cancel closes it', async () => {
      await mountTokens()
      await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
      const dialog = openDialog()
      expect(within(dialog).getByRole('heading', { name: `Revoke ${OTHER}` })).toBeInTheDocument()
      expect(
        within(dialog).getByText(
          `${OTHER} is signed out immediately and has to sign in again to get back.`,
        ),
      ).toBeInTheDocument()
      await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
      await vi.waitFor(() => expect(document.querySelector('[role="dialog"]')).toBeNull())

      await userEvent.click(screen.getByRole('button', { name: `Sign out ${CURRENT}` }))
      expect(
        within(openDialog()).getByRole('heading', { name: 'Sign this browser out' }),
      ).toBeInTheDocument()
    })

    /**
     * Mutations: `setTarget(null)` on success dropped -> the dialog stays over a revoked row;
     * the success toast's block -> `{}` or its words -> `` ` ``.
     */
    it('closes the dialog and says so once another device is revoked', async () => {
      server.use(
        http.delete(`${base}/me/tokens/:id`, () => new HttpResponse(null, { status: 204 })),
      )
      await mountTokens()
      await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
      await userEvent.click(screen.getByRole('button', { name: /^revoke$/i }))
      expect(await screen.findByText(`${OTHER} signed out.`)).toBeInTheDocument()
      await vi.waitFor(() => expect(document.querySelector('[role="dialog"]')).toBeNull())
    })

    /**
     * Mutation: the row's `revoke.reset()` dropped -> the "already signed out" line of a stale
     * revoke outlives the next dialog it has nothing to do with.
     */
    it('forgets a stale revoke when the next dialog opens', async () => {
      server.use(
        http.get(`${base}/me/tokens`, () =>
          HttpResponse.json([
            token(1, { name: CURRENT, current: true }),
            token(2, { name: OTHER }),
            token(3, { name: 'Old laptop' }),
          ]),
        ),
        http.delete(`${base}/me/tokens/:id`, () =>
          HttpResponse.json(envelope('not_found', 'gone'), { status: 404 }),
        ),
      )
      await mountTokens()
      await userEvent.click(await screen.findByRole('button', { name: `Revoke ${OTHER}` }))
      await userEvent.click(screen.getByRole('button', { name: /^revoke$/i }))
      expect(await screen.findByText(/already signed out/)).toBeInTheDocument()
      await userEvent.click(screen.getByRole('button', { name: 'Revoke Old laptop' }))
      expect(screen.queryByText(/already signed out/)).not.toBeInTheDocument()
    })

    /** Mutation: the create dialog's `onClose` -> `() => undefined` or `setCreating(true)`. */
    it('closes the create dialog', async () => {
      await mountTokens()
      await userEvent.click(await screen.findByRole('button', { name: 'Create script key' }))
      await userEvent.click(within(openDialog()).getByRole('button', { name: 'Cancel' }))
      await vi.waitFor(() => expect(document.querySelector('[role="dialog"]')).toBeNull())
    })
  })
})
