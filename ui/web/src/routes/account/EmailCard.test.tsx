import { screen } from '@testing-library/react'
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
