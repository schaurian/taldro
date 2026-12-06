import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { VerifyBanner } from '@/components/VerifyBanner'

import { envelope, serverInfo, unverified, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const LINE = `Verify your email — we sent a link to ${user.email}`

function whoAmI(who = unverified()) {
  server.use(http.get(`${base}/me`, () => HttpResponse.json(who)))
}

describe('VerifyBanner', () => {
  /**
   * The nag, and the two states that must not produce it. A banner on every page is the most
   * intrusive thing this feature does, so both gates are asserted in one test: the address is
   * unconfirmed AND this server sends mail.
   *
   * Mutation: drop the `mail` gate -> the third arm fails on
   * `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`, because a server with no mail
   * (where every account counts as verified) would start nagging.
   */
  it('appears only while the address is unconfirmed on a server that sends mail', async () => {
    whoAmI()
    const first = await renderWithRouter(<VerifyBanner />)
    expect(await screen.findByText(LINE)).toBeInTheDocument()
    first.unmount()

    whoAmI(user) // email_verified_at is a timestamp
    const second = await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
    second.unmount()

    whoAmI()
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
  })

  /**
   * A `UserDto` with the field ABSENT rather than null reads as verified. The API always sends it
   * (`api/src/auth/dto.rs`), and a banner shown because a field went missing is a nag nobody can
   * clear.
   * Mutation: make an absent stamp count as unverified -> this fails on
   * `expect(screen.queryByText(LINE)).not.toBeInTheDocument()`.
   */
  it('treats an absent verification stamp as verified', async () => {
    const withoutTheField = { ...user }
    delete (withoutTheField as { email_verified_at?: unknown }).email_verified_at
    whoAmI(withoutTheField)
    await renderWithRouter(<VerifyBanner />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByText(LINE)).not.toBeInTheDocument()
  })

  /**
   * Resend from the banner, and the cooldown answered where the button is. The banner is the one
   * place somebody will press it twice.
   * Mutation: let the 429 fall through to nothing -> `expect(await screen.findByText('A mail went out a moment ago. Try again in 60 seconds.'))`
   * fails.
   */
  it('resends from the banner and says how long to wait', async () => {
    whoAmI()
    let sent = 0
    server.use(
      http.post(`${base}/me/verification/resend`, () => {
        sent += 1
        return new HttpResponse(null, { status: 202 })
      }),
    )
    const first = await renderWithRouter(<VerifyBanner />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('Sent. Open the link in the mail to confirm this address.'),
    ).toBeInTheDocument()
    expect(sent).toBe(1)
    first.unmount()

    whoAmI()
    server.use(
      http.post(`${base}/me/verification/resend`, () =>
        HttpResponse.json(envelope('rate_limited', 'wait', { retry_after_seconds: 60 }), {
          status: 429,
        }),
      ),
    )
    await renderWithRouter(<VerifyBanner />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('A mail went out a moment ago. Try again in 60 seconds.'),
    ).toBeInTheDocument()
  })

  /**
   * A warning in the monochrome spec (section 5) is a glyph and words, not a colour: the banner
   * carries the triangle, and a refused resend carries the alert glyph in the red with its words
   * in the ink -- red text on the banner's `--muted` is about 4.1:1, under the 4.5 text needs.
   * Mutation: put `c="danger"` back on the refusal line -> the `not.toHaveStyle` assertion fails;
   * drop the banner's `icon` -> the `triangle-alert` query fails.
   */
  it('marks the warning and a refusal with glyphs, and keeps the refusal text in the ink', async () => {
    whoAmI()
    server.use(
      http.post(`${base}/me/verification/resend`, () =>
        HttpResponse.json(envelope('rate_limited', 'wait', { retry_after_seconds: 60 }), {
          status: 429,
        }),
      ),
    )
    const { container } = await renderWithRouter(<VerifyBanner />)
    await screen.findByText(LINE)
    expect(container.querySelector('[data-icon="triangle-alert"]')).not.toBeNull()
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    const refusal = await screen.findByText(
      'A mail went out a moment ago. Try again in 60 seconds.',
    )
    expect(refusal.querySelector('[data-icon="circle-alert"]')).not.toBeNull()
    expect(refusal).not.toHaveStyle({ color: 'var(--mantine-color-danger-text)' })
  })

  /**
   * Not a live region. It arrives WITH the page rather than changing one that is already there --
   * the same reasoning as the `?gone=` alert in `routes/inventories/routes.tsx` -- and the shell's
   * focus move puts it first inside `<main>`. An `alert` here would also be a second
   * `getByRole('alert')` match on every screen that has an error banner.
   * Mutation: drop `role="presentation"` and let Mantine's Alert default to `role="alert"` ->
   * `expect(screen.queryByRole('alert')).not.toBeInTheDocument()` fails.
   */
  it('is not an alert and not a live region', async () => {
    whoAmI()
    await renderWithRouter(<VerifyBanner />)
    await screen.findByText(LINE)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
