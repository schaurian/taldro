import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { EmailCard } from '@/routes/account/EmailCard'

import { envelope, serverInfo, unverified, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

function whoAmI(who = user) {
  server.use(http.get(`${base}/me`, () => HttpResponse.json(who)))
}

async function change(to = 'new@example.com', password = 'old-secret') {
  await userEvent.type(await screen.findByLabelText(/^new email address$/i), to)
  await userEvent.type(screen.getByLabelText(/^confirm with your password$/i), password)
  await userEvent.click(screen.getByRole('button', { name: 'Change email' }))
}

describe('EmailCard', () => {
  /**
   * Review r2: Change email is live only with both boxes filled, as in the app (`emailDirty`).
   * Mutation: `disabled={change.isPending}` -> the first `toBeDisabled` fails.
   */
  it('keeps Change email off until both the address and the password are typed', async () => {
    whoAmI()
    await renderWithRouter(<EmailCard />)
    const button = await screen.findByRole('button', { name: 'Change email' })
    expect(button).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/^new email address$/i), 'new@example.com')
    expect(button).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/^confirm with your password$/i), 'old-secret')
    expect(button).toBeEnabled()
  })

  /**
   * The state, both ways round, and Resend only where there is something to confirm.
   * Mutation: render Resend unconditionally -> the first arm fails on
   * `expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()`.
   */
  it('says whether the address is confirmed, and offers Resend only when it is not', async () => {
    whoAmI()
    const first = await renderWithRouter(<EmailCard />)
    expect(await screen.findByText('Confirmed')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    first.unmount()

    whoAmI(unverified())
    await renderWithRouter(<EmailCard />)
    expect(await screen.findByText('Not confirmed yet')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Resend' })).toBeInTheDocument()
  })

  /**
   * Both states are the same grey chip (monochrome spec §5: no green, no amber), so the icon is
   * the second signal beside the word: a tick when confirmed, the warning triangle when not.
   * Mutation: swap the two `leftSection` icons -> both `data-icon` assertions fail.
   */
  it('tells confirmed from unconfirmed by icon as well as word', async () => {
    const icon = (text: string) =>
      screen.getByText(text).closest('.mantine-Badge-root')?.querySelector('[data-icon]')
    whoAmI()
    const first = await renderWithRouter(<EmailCard />)
    await screen.findByText('Confirmed')
    expect(icon('Confirmed')).toHaveAttribute('data-icon', 'circle-check')
    first.unmount()

    whoAmI(unverified())
    await renderWithRouter(<EmailCard />)
    await screen.findByText('Not confirmed yet')
    expect(icon('Not confirmed yet')).toHaveAttribute('data-icon', 'triangle-alert')
  })

  /**
   * The change is a request for a LINK, not a change: the address moves when the link is opened,
   * and the sentence has to say so or somebody will think it is done.
   * Mutation: say "Your address is now new@example.com." -> `expect(await screen.findByText('Check new@example.com for a link. Your address changes when you open it.'))`
   * fails.
   */
  it('asks for the change with the current password and says nothing has changed yet', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/email`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 202 })
      }),
    )
    await renderWithRouter(<EmailCard />)
    await change()

    expect(
      await screen.findByText(
        'Check new@example.com for a link. Your address changes when you open it.',
      ),
    ).toBeInTheDocument()
    expect(bodies).toEqual([{ new_email: 'new@example.com', current_password: 'old-secret' }])
  })

  /**
   * A wrong password here is a **401 invalid_credentials**, and 401 is the code this app treats
   * everywhere else as signed out -- so mistyping your own password would log you out. The same
   * exception the password card already makes, on this field.
   * Mutation: let the 401 through to `ErrorBanner` -> `expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveAccessibleDescription('That is not your current password.')`
   * fails.
   */
  it('puts a wrong password on the password field and a taken address on the address field', async () => {
    server.use(
      http.post(`${base}/me/email`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'nope'), { status: 401 }),
      ),
    )
    const first = await renderWithRouter(<EmailCard />)
    await change()
    await screen.findByText('That is not your current password.')
    expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveAccessibleDescription(
      'That is not your current password.',
    )
    first.unmount()

    server.use(
      http.post(`${base}/me/email`, () =>
        HttpResponse.json(envelope('email_taken', 'taken'), { status: 409 }),
      ),
    )
    await renderWithRouter(<EmailCard />)
    await change()
    expect(
      await screen.findByText('That address already belongs to another account.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(/^new email address$/i)).toHaveAccessibleDescription(
      'That address already belongs to another account.',
    )
  })

  /**
   * Nothing about mail on a server that sends none: no Resend, no form, no state badge that
   * invites a person to do something about it -- just the reason.
   * Mutation: render the form regardless -> `expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('offers nothing to do on a server that sends no email', async () => {
    whoAmI(unverified())
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    await renderWithRouter(<EmailCard />)

    expect(
      await screen.findByText(
        'This server does not send email, so the address cannot be changed here.',
      ),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()
    expect(screen.queryByText('Not confirmed yet')).not.toBeInTheDocument()
  })
})

/** Survivors of the nightly Stryker run (#77) on EmailCard.tsx; each test names its mutations. */
describe('EmailCard, at its edges', () => {
  function card(): HTMLElement {
    return screen.getByRole('heading', { name: 'Email' }).closest('.mantine-Paper-root')!
  }

  function refuse(code: string, message: string, status: number, details: unknown = null) {
    server.use(
      http.post(`${base}/me/email`, () =>
        HttpResponse.json(envelope(code, message, details), { status }),
      ),
    )
  }

  /**
   * A refusal this card has no sentence for goes to the banner, in the API's words, and nowhere
   * else.
   * Mutations: the banner condition and each of its parts (EmailCard.tsx:80) -> `true`/`false`,
   * `!==` -> `===`, `!wrongPassword`/`!taken` -> the bare flag, each `&&` -> `||`; `taken` ->
   * `true` (:77).
   */
  it('puts a refusal it has no words for in the banner', async () => {
    refuse('conflict', 'Something else is in the way', 409)
    await renderWithRouter(<EmailCard />)
    await change()
    expect(await screen.findByText('Something else is in the way')).toBeInTheDocument()
    expect(screen.queryByText('That address already belongs to another account.')).toBeNull()
    expect(screen.getByLabelText(/^new email address$/i)).not.toHaveAccessibleDescription()
  })

  /**
   * The cooldown is this card's own sentence, said once, and never the banner.
   * Mutations: `ours`'s condition -> `true` (:78); `ours === null` -> `true` (:167); the banner
   * condition's `ours === null` / `&&` arms (:80).
   */
  it('says the mail cooldown in its own words, not in the banner', async () => {
    refuse('rate_limited', 'slow down', 429, { retry_after_seconds: 30 })
    await renderWithRouter(<EmailCard />)
    await change()
    expect(
      await screen.findByText('A mail went out a moment ago. Try again in 30 seconds.'),
    ).toBeInTheDocument()
    expect(screen.queryByText('slow down')).not.toBeInTheDocument()
  })

  /**
   * A refusal about a field sits on that field, and not in the banner.
   * Mutations: the field keys `'new_email'` / `'current_password'` -> `''` (:183, :199); the
   * banner's `fieldErrors.size === 0` -> `true` / `!==` (:80).
   */
  it('puts a field refusal on its field', async () => {
    refuse('validation_failed', 'no', 422, [
      { field: 'new_email', message: 'is not an address' },
      { field: 'current_password', message: 'is required here' },
    ])
    await renderWithRouter(<EmailCard />)
    await change()
    await waitFor(() =>
      expect(screen.getByLabelText(/^new email address$/i)).toHaveAccessibleDescription(
        /is not an address/,
      ),
    )
    expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveAccessibleDescription(
      /is required here/,
    )
    expect(screen.queryByText('no')).not.toBeInTheDocument()
  })

  /**
   * A wrong password is not a taken address, and it is said on the password field only, never
   * again in the banner.
   * Mutations: `taken` -> `true` (:77) -> the address field claims it is taken; the banner's
   * `err !== null && !wrongPassword` -> `||`, and `... && !wrongPassword && !taken` ->
   * `... && !wrongPassword || !taken` (:80) -> the API's "nope" shows in a banner as well.
   */
  it('does not call a wrong password a taken address', async () => {
    refuse('invalid_credentials', 'nope', 401)
    await renderWithRouter(<EmailCard />)
    await change()
    await screen.findByText('That is not your current password.')
    expect(screen.queryByText('That address already belongs to another account.')).toBeNull()
    expect(within(card()).queryByRole('alert')).toBeNull()
    expect(screen.queryByText('nope')).toBeNull()
  })

  /**
   * After a change goes out the boxes are empty again, the page stayed where it was, and before
   * one goes out there is no "Check … for a link" line.
   * Mutations: `preventDefault()` dropped (:150); `setPassword('')`/`setNewEmail('')` -> a word
   * (:157, :158); `sentTo === null` -> `false` (:220).
   */
  it('empties the boxes once the change is sent, and says nothing before', async () => {
    await renderWithRouter(<EmailCard />)
    const address = await screen.findByLabelText(/^new email address$/i)
    expect(screen.queryByText(/for a link/)).not.toBeInTheDocument()
    await userEvent.type(address, 'new@example.com')
    await userEvent.type(screen.getByLabelText(/^confirm with your password$/i), 'old-secret')
    const button = screen.getByRole('button', { name: 'Change email' })
    expect(fireEvent.submit(button.closest('form')!)).toBe(false)
    await screen.findByText(/Check new@example.com for a link/)
    expect(address).toHaveValue('')
    expect(screen.getByLabelText(/^confirm with your password$/i)).toHaveValue('')
  })

  /**
   * Spaces are not an address. Mutations: `newEmail.trim() === ''` -> `false`, `.trim()`
   * dropped, `''` -> a word (:211).
   */
  it('keeps Change email off for an address of spaces', async () => {
    await renderWithRouter(<EmailCard />)
    await userEvent.type(await screen.findByLabelText(/^new email address$/i), '   ')
    await userEvent.type(screen.getByLabelText(/^confirm with your password$/i), 'old-secret')
    expect(screen.getByRole('button', { name: 'Change email' })).toBeDisabled()
  })

  /** Mutation: the reveal toggle's props -> `{}` or its name -> `''` (:193). */
  it('names the reveal toggle in words', async () => {
    await renderWithRouter(<EmailCard />)
    expect(await screen.findByRole('button', { name: 'Reveal what is typed' })).toBeInTheDocument()
  })

  /**
   * Resend sends, says so, and says nothing else; a refused resend says why, in the card's words
   * when it has some and the API's otherwise.
   * Mutations: the onClick -> `() => undefined` (:127); `resend.error === null` ->
   * `true`/`false`/`!==` (:82); `resendErr === null` -> `true` (:83); `??` -> `&&` (:83);
   * `resendRefusal === null` -> `true`/`false`/`!==` (:140).
   */
  it('resends, and says why a resend was refused', async () => {
    whoAmI(unverified())
    const first = await renderWithRouter(<EmailCard />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('Sent. Open the link in the mail to confirm this address.'),
    ).toBeInTheDocument()
    expect(within(card()).getAllByRole('status')).toHaveLength(1)
    first.unmount()

    server.use(
      http.post(`${base}/me/verification/resend`, () =>
        HttpResponse.json(envelope('rate_limited', 'slow down', { retry_after_seconds: 30 }), {
          status: 429,
        }),
      ),
    )
    const second = await renderWithRouter(<EmailCard />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(
      await screen.findByText('A mail went out a moment ago. Try again in 30 seconds.'),
    ).toBeInTheDocument()
    second.unmount()

    server.use(
      http.post(`${base}/me/verification/resend`, () =>
        HttpResponse.json(envelope('conflict', 'Could not send that one'), { status: 409 }),
      ),
    )
    await renderWithRouter(<EmailCard />)
    await userEvent.click(await screen.findByRole('button', { name: 'Resend' }))
    expect(await screen.findByText('Could not send that one')).toBeInTheDocument()
  })
})
