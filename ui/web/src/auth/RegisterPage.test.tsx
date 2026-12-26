import { fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import type { JsonBodyType } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { EMAIL_DISPOSABLE, REGISTRATION_CLOSED, SIGNUPS_PAUSED } from '@/auth/copy'
import { defaultTokenName } from '@/auth/useSession'
import { RegisterPage } from '@/auth/RegisterPage'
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
   * `findByText` fails. Mutation (RP-FIRST): drop the second sentence, which a new server's owner
   * reads on an empty instance -> the same `findByText` fails.
   */
  it('says the instance is invite-only and marks the code required', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ registration: 'invite' }))),
    )
    await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)

    expect(
      await screen.findByText(
        'You need an invite code from someone who already uses this taldro. The first account on a new server needs none.',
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
    expect(screen.queryByText(/You need an invite code/)).toBeNull()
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

  it('links the privacy policy', async () => {
    await renderWithRouter(<RegisterPage onRegistered={() => {}} />)
    await expectLegalLinks()
  })

  /**
   * The nightly Stryker survivors of #196 in this file: which refusal lands where -- the banner,
   * a field, or the one sentence -- and the parts of the form no test had typed into.
   */
  describe('the rest of the form', () => {
    function answer(status: number, body: JsonBodyType) {
      server.use(http.post(`${base}/auth/register`, () => HttpResponse.json(body, { status })))
    }

    async function submit() {
      await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
      await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
      await userEvent.type(screen.getByLabelText(/display name/i), 'X')
      await userEvent.click(screen.getByRole('button', { name: /create account/i }))
    }

    /**
     * Mutations: `useState(() => defaultTokenName())` -> `() => undefined`; `register.error ===
     * null ? null : ...` -> `false` (a network banner on a fresh form); `limited === null ? null`
     * -> `false` (an empty alert).
     */
    it('starts with the device named and nothing alerted', async () => {
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      expect(screen.getByLabelText(/name for this device/i)).toHaveValue(defaultTokenName())
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    /** Mutations: `err !== null` in `banner` -> `false` or `err === null`; `limited !== null`. */
    it('banners a failure it has no place for', async () => {
      answer(500, envelope('internal', 'the database is down'))
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      await submit()
      expect(await screen.findByRole('alert')).toHaveTextContent('the database is down')
    })

    /**
     * Mutations: either `?.['reason']` -> `['reason']` -> a 403 or a 503 with no details throws;
     * the `registration_closed`, `email_disposable` or `signups_paused_today` comparison -> `true`
     * -> a refusal with no reason lands on a field or in the paused sentence.
     */
    it('banners a 403 and a 503 with no reason of their own', async () => {
      for (const [status, code, details] of [
        [403, 'forbidden', null],
        [503, 'unavailable', null],
        // A reason under the wrong code is no reason: the code half of each rule decides.
        [503, 'unavailable', { reason: 'email_disposable' }],
        [403, 'forbidden', { reason: 'signups_paused_today' }],
      ] as const) {
        answer(status, envelope(code, `plain ${code}`, details))
        const page = await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
        await submit()
        expect(await screen.findByRole('alert')).toHaveTextContent(`plain ${code}`)
        expect(screen.getByLabelText(/^email/i)).not.toHaveAttribute('aria-invalid', 'true')
        expect(screen.getByLabelText(/invite code/i)).not.toHaveAttribute('aria-invalid', 'true')
        expect(screen.queryByText(SIGNUPS_PAUSED)).not.toBeInTheDocument()
        page.unmount()
      }
    })

    /**
     * Mutations: `err?.code === 'not_found'` -> `false` or `''`; `!inviteBad`, `!closed`,
     * `!disposable` -> `inviteBad`, `closed`, `disposable`; `limited === null` -> `true`;
     * `fieldErrors.size === 0` -> `true` -> each of these refusals is said twice, once in the
     * banner in the API's words.
     */
    it.each([
      [404, envelope('not_found', 'no such invite'), /invite code/i, 'no such invite'],
      [
        403,
        envelope('forbidden', 'closed', { reason: 'registration_closed' }),
        /invite code/i,
        REGISTRATION_CLOSED,
      ],
      [
        403,
        envelope('forbidden', 'throwaway', { reason: 'email_disposable' }),
        /^email/i,
        EMAIL_DISPOSABLE,
      ],
      [
        422,
        envelope('validation_failed', 'check the fields', [
          { field: 'email', message: 'not an address' },
        ]),
        /^email/i,
        'not an address',
      ],
      [
        422,
        envelope('validation_failed', 'check the fields', [
          { field: 'invite_code', message: 'too long' },
        ]),
        /invite code/i,
        'too long',
      ],
      [
        422,
        envelope('validation_failed', 'check the fields', [
          { field: 'token_name', message: 'too long for a name' },
        ]),
        /name for this device/i,
        'too long for a name',
      ],
    ])('puts a %i on its field and not in the banner', async (status, body, label, said) => {
      answer(status, body)
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      await submit()
      const box = screen.getByLabelText(label)
      await vi.waitFor(() => expect(box).toHaveAttribute('aria-invalid', 'true'))
      expect(box).toHaveAccessibleDescription(said)
      // The banner is the page's one `role="alert"` here; a field's message is not one.
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    /** Mutation: `limited === null` -> `true` in `banner` -> a rate limit is bannered too. */
    it('says a rate limit once', async () => {
      answer(429, envelope('rate_limited', 'slow down', { retry_after_seconds: 30 }))
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      await submit()
      await screen.findByText(/Too many requests from here/)
      expect(screen.queryByText('slow down')).not.toBeInTheDocument()
    })

    /**
     * Mutations: `registration === 'open' ? INVITE_OPTIONAL : null` -> `true` -> "optional"
     * before the server said so; `inviteHint === null ? null` -> `false` -> an empty line.
     */
    it('says nothing under the code before the server has said which mode it is in', async () => {
      server.use(
        http.get(`${base}/server`, async () => {
          await delay('infinite')
          return HttpResponse.json(serverInfo())
        }),
      )
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      const box = screen.getByLabelText(/invite code/i)
      const block = box.closest('.mantine-InputWrapper-root')?.parentElement
      expect(block?.querySelector(':scope > p')).toBeNull()
      expect(screen.queryByText(/Leave this empty/)).not.toBeInTheDocument()
    })

    /** Mutations: the code's and the device name's `onChange` -> `() => undefined`. */
    it('takes a typed code and a typed device name', async () => {
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      const code = screen.getByLabelText(/invite code/i)
      await userEvent.type(code, 'ABC')
      expect(code).toHaveValue('ABC')
      const device = screen.getByLabelText(/name for this device/i)
      await userEvent.clear(device)
      await userEvent.type(device, 'Kitchen tablet')
      expect(device).toHaveValue('Kitchen tablet')
    })

    /** Mutation: the reveal button's `aria-label` -> `''` or its props -> `{}`. */
    it('names the reveal button without the word password', async () => {
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      expect(screen.getByRole('button', { name: 'Reveal what is typed' })).toBeInTheDocument()
    })

    /** Mutation: `'Creating…'` -> `''`. */
    it('says it is creating while it waits', async () => {
      server.use(
        http.post(`${base}/auth/register`, async () => {
          await delay('infinite')
          return HttpResponse.json(null)
        }),
      )
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      await submit()
      expect(await screen.findByRole('button', { name: 'Creating…' })).toBeDisabled()
    })

    /** Mutations: the three `{' '}` -> `''` -> words run into the links. */
    it('keeps the spaces around its sign-in links', async () => {
      answer(409, envelope('email_taken', 'That email already has an account.'))
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      expect(screen.getByText(/Already have an account\?/)).toHaveTextContent(
        'Already have an account? Sign in.',
        { normalizeWhitespace: false },
      )
      await submit()
      expect(await screen.findByText(/already has an account/i)).toHaveTextContent(
        'That email already has an account. Sign in instead.',
        { normalizeWhitespace: false },
      )
    })

    /** Mutation: drop `e.preventDefault()` -> the browser submits the form and leaves the page. */
    it('keeps the submit in the page', async () => {
      await renderWithRouter(<RegisterPage onRegistered={vi.fn()} />)
      const form = screen.getByLabelText(/^email/i).closest('form') as HTMLFormElement
      expect(fireEvent.submit(form)).toBe(false)
    })
  })
})
