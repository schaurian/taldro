import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { EMAIL_DISPOSABLE, SIGNUPS_PAUSED } from '@/auth/copy'
import { RegisterPage } from '@/auth/RegisterPage'
import { SEATS_REGISTER_REFUSED } from '@/plan/copy'
import { INVITE_CODE, envelope, inventory, serverInfo, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { expectLegalLinks } from '../../test/legal'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

describe('RegisterPage', () => {
  it('prefills the invite code and sends it', async () => {
    const bodies: unknown[] = []
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        urls.push(request.url)
        bodies.push(await request.json())
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await renderWithRouter(
      <RegisterPage initialInviteCode={INVITE_CODE} onRegistered={onRegistered} />,
    )

    expect(screen.getByLabelText(/invite code/i)).toHaveValue(INVITE_CODE)
    await userEvent.type(screen.getByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(bodies[0]).toMatchObject({
      email: 'new@taldro.test',
      password: 'hunter2hunter2',
      display_name: 'New Person',
      invite_code: INVITE_CODE,
    })
    // "Stay signed in" is checked by default, so no remember parameter is sent.
    expect(urls[0]).not.toContain('remember=0')
  })

  it('sends remember=0 when the box is unchecked', async () => {
    // `remember` never reaches the API: the proxy strips it and uses it to pick the sealed
    // cookie's lifetime. A register that dropped it would hand a 30-day cookie to someone who
    // asked for a tab-lifetime one, and nothing in the response would say so.
    const urls: string[] = []
    server.use(
      http.post(`${base}/auth/register`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await renderWithRouter(<RegisterPage onRegistered={onRegistered} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'first@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'First')
    await userEvent.click(screen.getByLabelText(/stay signed in/i))
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(urls[0]).toContain('remember=0')
  })

  it('omits invite_code entirely when the field is empty', async () => {
    // The very first user of an instance registers without one, and the field is nullable in
    // the schema — but sending "" would be a 422 on a field the user left blank on purpose.
    const bodies: Record<string, unknown>[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        bodies.push((await request.json()) as Record<string, unknown>)
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    await renderWithRouter(<RegisterPage onRegistered={onRegistered} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'first@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'First')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() => expect(onRegistered).toHaveBeenCalledTimes(1))
    expect(bodies[0]).not.toHaveProperty('invite_code')
  })

  it('binds email_taken to the email field and links to sign in', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('email_taken', 'That email already has an account.'), {
          status: 409,
        }),
      ),
    )
    await renderWithRouter(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'seed@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'Seed')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/^email/i)).toHaveAttribute('aria-invalid', 'true')
    // Scoped to the message: the page's footer offers a second "Sign in" link, and the one this
    // test is about is the one rendered next to the taken address.
    const message = screen.getByText(/already has an account/i)
    expect(within(message).getByRole('link', { name: /sign in/i })).toBeInTheDocument()
  })

  it('binds each validation_failed field to its own input', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'password', message: 'must be 8 to 128 characters' },
            { field: 'display_name', message: 'must not be empty' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await renderWithRouter(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'short')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    // The API's sentence, not the static hint below the field, which also says "8 to 128".
    expect(await screen.findByText(/must be 8 to 128 characters/)).toBeInTheDocument()
    expect(screen.getByText(/must not be empty/)).toBeInTheDocument()
    expect(screen.getByLabelText(/^password/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByLabelText(/display name/i)).toHaveAttribute('aria-invalid', 'true')
  })

  it('renders invite_expired against the invite field', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('invite_expired', 'This invite is no longer valid.'), {
          status: 410,
        }),
      ),
    )
    await renderWithRouter(<RegisterPage initialInviteCode="expired" onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/invite code/i)).toHaveAttribute('aria-invalid', 'true')
  })
  /**
   * `registration: invite` is a fact about the server, and the page has to say it rather than
   * leave somebody to discover it from a 403. The field is marked required -- the form is
   * `noValidate`, so that is an ARIA and visual mark and not a client-side block, which matters
   * because the API lets the very FIRST account of an empty instance in without a code.
   * Mutation: read `registration` from nowhere and always render `INVITE_OPTIONAL` -> the first
   * `findByText` fails.
   */
  it('says the instance is invite-only and marks the code required', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)

    expect(
      await screen.findByText(
        'This taldro is invite-only: you need a code from a member, unless you are the very first person here.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(/invite code/i)).toBeRequired()
  })

  it('says the code is optional on an open instance', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'open' }))),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)

    expect(
      await screen.findByText('Leave this empty unless somebody sent you a code.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText(/invite code/i)).not.toBeRequired()
    // Mutation: render `INVITE_REQUIRED` whatever the mode -> this finds it.
    expect(screen.queryByText(/invite-only/i)).toBeNull()
    expect(screen.queryByText(/A code is required here/)).toBeNull()
  })

  /**
   * An open server's two new refusals: a disposable address (403 `email_disposable`) on the
   * email field, and the day's cap (503 `signups_paused_today`) as one sentence, not the generic
   * "server busy" banner.
   * Mutations: drop the `email_disposable` arm -> the email field has no such description; drop
   * the `signups_paused_today` arm -> `findByText(SIGNUPS_PAUSED)` fails.
   */
  it('answers a disposable address on the email field and a paused day in a sentence', async () => {
    const fill = async () => {
      await userEvent.type(await screen.findByLabelText(/^email/i), 'new@mailinator.com')
      await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
      await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
      await userEvent.click(screen.getByRole('button', { name: /create account/i }))
    }
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('forbidden', 'disposable', { reason: 'email_disposable' }), {
          status: 403,
        }),
      ),
    )
    const first = await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await fill()
    await vi.waitFor(() =>
      expect(screen.getByLabelText(/^email/i)).toHaveAccessibleDescription(EMAIL_DISPOSABLE),
    )
    expect(screen.queryByText(/request failed/i)).toBeNull()
    first.unmount()

    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(
          envelope('unavailable', 'paused', {
            reason: 'signups_paused_today',
            retry_after_seconds: 3600,
          }),
          { status: 503, headers: { 'Retry-After': '3600' } },
        ),
      ),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await fill()
    expect(await screen.findByText(SIGNUPS_PAUSED)).toBeInTheDocument()
  })

  /**
   * The two refusals this page did not have an answer for: an invite-only instance with no code
   * (403 `registration_closed`), and the per-IP mail limit (429). Both belong where the reader is
   * -- the first on the code field, the second as one sentence -- rather than in a banner that
   * says "The request failed (403)."
   * Mutation: drop the `registration_closed` arm -> `expect(screen.getByLabelText(/invite code/i)).toHaveAccessibleDescription(/A code is required here/)`
   * fails.
   */
  it('answers a closed registration on the code field and a rate limit in a sentence', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('forbidden', 'invite only', { reason: 'registration_closed' }), {
          status: 403,
        }),
      ),
    )
    const first = await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await userEvent.type(await screen.findByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    await vi.waitFor(() =>
      expect(screen.getByLabelText(/invite code/i)).toHaveAccessibleDescription(
        /A code is required here/,
      ),
    )
    first.unmount()

    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('rate_limited', 'slow', { retry_after_seconds: 30 }), {
          status: 429,
        }),
      ),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
    await userEvent.type(await screen.findByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(
      await screen.findByText('Too many requests from here. Try again in 30 seconds.'),
    ).toBeInTheDocument()
  })

  /**
   * The invite would take a seat that does not exist, so the API refused the registration WHOLE
   * and created no account (API decided question 19). The page says both halves.
   * Mutation: drop `planContext="register"` -> the alert reads the generic seat sentence.
   */
  it('says the invite cannot be used and that no account was created when its seats are full', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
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
    const onRegistered = vi.fn()
    await renderWithRouter(
      <RegisterPage initialInviteCode={INVITE_CODE} onRegistered={onRegistered} />,
    )
    await userEvent.type(screen.getByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent(SEATS_REGISTER_REFUSED)
    expect(onRegistered).not.toHaveBeenCalled()
  })

  it('links the Impressum and the privacy policy', async () => {
    await renderWithRouter(<RegisterPage onRegistered={() => {}} />)
    expectLegalLinks()
  })
})
