import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { AppShell } from '@/components/AppShell'
import { AccountPage } from '@/routes/account/AccountPage'

import { envelope, inventory, serverInfo, token, unverified, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { expectLegalLinks } from '../../../test/legal'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const NEW = 'sh0rt-but-fine'

async function mountAccount(onDeleted = vi.fn(), queryClient = makeQueryClient()) {
  const rendered = await renderWithRouter(<AccountPage onDeleted={onDeleted} />, queryClient)
  return { onDeleted, queryClient, ...rendered }
}

/** Fills the three password fields. `repeat` defaults to the new password, i.e. no mismatch. */
async function typePassword(next: string, repeat: string = next): Promise<void> {
  await userEvent.type(await screen.findByLabelText(/^current password$/i), 'old-secret')
  await userEvent.type(screen.getByLabelText(/^new password$/i), next)
  await userEvent.type(screen.getByLabelText(/^repeat the new password$/i), repeat)
  await userEvent.click(screen.getByRole('button', { name: /^change password$/i }))
}

/** Opens the delete dialog and fills it. The confirm word is the account's own email. */
async function armDelete(password: string): Promise<HTMLElement> {
  await userEvent.click(await screen.findByRole('button', { name: /^delete my account$/i }))
  await userEvent.type(screen.getByLabelText(/^your password$/i), password)
  await userEvent.type(screen.getByLabelText(/type .* to confirm/i), user.email)
  return screen.getByRole('button', { name: /^delete account$/i })
}

describe('AccountPage', () => {
  /**
   * Review r2: one section order on both clients -- the app's Account screen reads name, email,
   * password, plan, AI, appearance, then deletion.
   * Mutation: put `<AppearanceCard />` back between EmailCard and the password form -> the order
   * assertion fails.
   */
  it('orders its sections like the app: name, email, password, appearance, delete', async () => {
    await mountAccount()
    await screen.findByDisplayValue(user.display_name)
    const names = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)
    const wanted = ['Display name', 'Email', 'Password', 'Appearance', 'Delete your account']
    expect(names.filter((n) => n !== null && wanted.includes(n))).toEqual(wanted)
  })

  /**
   * Review r2: Save buttons are live only once something changed, as in the app.
   * Mutation: `disabled={updateMe.isPending}` (drop `!nameDirty`) -> the first `toBeDisabled`
   * fails; `disabled={changePassword.isPending}` -> the password one does.
   */
  it('keeps Save name and Change password off until something changed', async () => {
    await mountAccount()
    const input = await screen.findByDisplayValue(user.display_name)
    const save = screen.getByRole('button', { name: 'Save name' })
    expect(save).toBeDisabled()
    await userEvent.type(input, 'x')
    expect(save).toBeEnabled()
    await userEvent.type(input, '{Backspace}')
    expect(save).toBeDisabled()

    const change = screen.getByRole('button', { name: 'Change password' })
    expect(change).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/^current password$/i), 'old-secret')
    expect(change).toBeEnabled()
  })

  it('prefills the display name from the session and sends only display_name', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/me`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ ...user, display_name: 'New Name' })
      }),
    )
    await mountAccount()

    const input = await screen.findByDisplayValue(user.display_name)
    await userEvent.clear(input)
    await userEvent.type(input, 'New Name')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    // Exactly the one field the API declares. An email or an id smuggled in here would be
    // ignored by the server and would lie to the next reader of this file.
    expect(bodies[0]).toEqual({ display_name: 'New Name' })
    expect(bodies).toHaveLength(1)
  })

  it('updates the header name without a reload', async () => {
    // The PATCH answers with the user, and the shell's greeting reads the same cache key, so
    // seeding it is what makes the header agree with the form without a second round trip.
    await renderWithRouter(
      <AppShell>
        <AccountPage onDeleted={vi.fn()} />
      </AppShell>,
    )
    // The account nav: in the header on a desktop, in the ☰ drawer on a phone (which jsdom is).
    const header = screen.getByRole('navigation', { name: 'Account' })
    expect(await within(header).findByText(user.display_name)).toBeInTheDocument()

    const input = await screen.findByDisplayValue(user.display_name)
    await userEvent.clear(input)
    await userEvent.type(input, 'New Name')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))

    expect(await within(header).findByText('New Name')).toBeInTheDocument()
  })

  it('binds a validation_failed on display_name to that input', async () => {
    server.use(
      http.patch(`${base}/me`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'invalid request', [
            { field: 'display_name', message: 'must not be blank' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await mountAccount()

    const input = await screen.findByDisplayValue(user.display_name)
    await userEvent.clear(input)
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))

    expect(await screen.findByText('must not be blank')).toBeInTheDocument()
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(input).toHaveAccessibleDescription('must not be blank')
    // Beside the field, not also as a banner over the page: one failure, one message.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('sends current_password and new_password, and clears both fields on success', async () => {
    // Leaving a typed password in the DOM after a successful change is the kind of thing a
    // shoulder-surfer or a screenshot picks up.
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/password`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await mountAccount()

    await typePassword(NEW)

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ current_password: 'old-secret', new_password: NEW })
    await vi.waitFor(() => expect(screen.getByLabelText(/^current password$/i)).toHaveValue(''))
    expect(screen.getByLabelText(/^new password$/i)).toHaveValue('')
    expect(screen.getByLabelText(/^repeat the new password$/i)).toHaveValue('')
  })

  it('refuses to submit when the confirmation does not match, without calling the API', async () => {
    // The API has no `confirm` field; this check is local, so it must not send anything. Every
    // write this page can make is counted -- and `onUnhandledFrame: 'error'` fails the test
    // on any request these three do not cover.
    let writes = 0
    server.use(
      http.post(`${base}/me/password`, () => {
        writes += 1
        return new HttpResponse(null, { status: 204 })
      }),
      http.patch(`${base}/me`, () => {
        writes += 1
        return HttpResponse.json(user)
      }),
      http.delete(`${base}/me`, () => {
        writes += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await mountAccount()

    await typePassword(NEW, `${NEW}-typo`)

    expect(await screen.findByText(/do not match/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^repeat the new password$/i)).toHaveAttribute(
      'aria-invalid',
      'true',
    )
    expect(writes).toBe(0)
    // Nothing was sent, so nothing was cleared either: the reader fixes the repeat and submits.
    expect(screen.getByLabelText(/^current password$/i)).toHaveValue('old-secret')
  })

  it('renders a 401 invalid_credentials on the current-password field, not as a sign-out', async () => {
    // A wrong current password is a 401, and 401 is the code the whole app treats as signed
    // out. Mistyping your own password must not log you out.
    server.use(
      http.post(`${base}/me/password`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'wrong password'), { status: 401 }),
      ),
    )
    const { queryClient } = await mountAccount()

    await typePassword(NEW)

    const message = await screen.findByText(/not your current password/i)
    const current = screen.getByLabelText(/^current password$/i)
    expect(current).toHaveAttribute('aria-invalid', 'true')
    expect(current).toHaveAccessibleDescription(message.textContent ?? '')
    // Still signed in: the session cache still holds the user, and the page still shows it.
    expect(queryClient.getQueryData(qk.me())).toMatchObject({ email: user.email })
    expect(screen.getByText(user.email)).toBeInTheDocument()
    // And the API's own message is not ALSO shouted as a page-level banner.
    expect(screen.queryByText('wrong password')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('refetches the token list after a password change', async () => {
    // The API revokes every OTHER token on a password change, so the sibling screen's list is
    // now wrong even though nothing on this screen shows it.
    const { queryClient } = await mountAccount()
    queryClient.setQueryData(qk.tokens(), [token(1), token(2)])

    await typePassword(NEW)

    await vi.waitFor(() => expect(queryClient.getQueryState(qk.tokens())?.isInvalidated).toBe(true))
  })

  it('deletes the account only after the password is given and the word typed', async () => {
    const bodies: unknown[] = []
    server.use(
      http.delete(`${base}/me`, async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const onDeleted = vi.fn()
    await mountAccount(onDeleted)

    await userEvent.click(await screen.findByRole('button', { name: /^delete my account$/i }))
    const confirm = screen.getByRole('button', { name: /^delete account$/i })
    expect(confirm).toBeDisabled()

    // The password alone does not arm it: the typed word is the deliberate half.
    await userEvent.type(screen.getByLabelText(/^your password$/i), 'hunter2')
    expect(confirm).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), user.email)
    expect(confirm).toBeEnabled()
    await userEvent.click(confirm)

    await vi.waitFor(() => expect(onDeleted).toHaveBeenCalled())
    // A body, on a DELETE: the password is what the API checks, and omitting it is a 400.
    expect(bodies).toEqual([{ password: 'hunter2' }])
  })

  it('says a sole owner is refused, rather than promising to delete their inventories', async () => {
    // `DELETE /me` is refused with 409 last_owner while the account is the only owner of any
    // inventory (api-design section 5), so none of those inventories is destroyed -- the request
    // simply cannot succeed. Copy that promises destruction in front of an irreversible button
    // is both false and the more frightening of the two readings.
    await mountAccount()

    const heading = await screen.findByRole('heading', { name: /^delete your account$/i })
    const danger = heading.closest('section')
    expect(danger).not.toBeNull()
    const aboutSoleOwnership = (danger?.textContent ?? '')
      .split(/(?<=\.)\s*/)
      .filter((sentence) => /sole owner|only owner/i.test(sentence))
    // Whatever this section says about being the last owner, it says the deletion is refused.
    expect(aboutSoleOwnership).toHaveLength(1)
    expect(aboutSoleOwnership[0]).toMatch(/refus/i)
    // And the true half survives: an inventory with another owner stays, minus you.
    expect(danger).toHaveTextContent(/another owner/i)
    expect(danger).toHaveTextContent(/removed from them/i)
  })

  it('names the inventories a last_owner refusal is about', async () => {
    // Account deletion is the one refusal that can name SEVERAL inventories at once, and being
    // told you are the last owner without being told of what is not an instruction.
    server.use(
      http.delete(`${base}/me`, () =>
        HttpResponse.json(
          envelope('last_owner', 'an inventory must keep an owner', {
            inventory_ids: [inventory.id],
          }),
          { status: 409 },
        ),
      ),
    )
    const onDeleted = vi.fn()
    await mountAccount(onDeleted)

    await userEvent.click(await armDelete('hunter2'))

    // By role: the section's own copy speaks about sole ownership too (to say the deletion is
    // refused), and the refusal returned by the API is the one that is announced.
    const note = await screen.findByRole('alert')
    expect(note).toHaveTextContent(/only owner of/i)
    expect(note).toHaveTextContent(inventory.name)
    // The name, resolved from the account's own list -- a uuid tells the reader nothing.
    expect(note).not.toHaveTextContent(inventory.id)
    expect(onDeleted).not.toHaveBeenCalled()
    // And not also the generic conflict banner the API's message would have produced.
    expect(screen.queryByText('an inventory must keep an owner')).not.toBeInTheDocument()
  })

  it('links the inventories it names, and leaves an id it cannot resolve as text', async () => {
    // Web design section 6.2: when `details` carries ids they render as links. The reader is being
    // told to go and make somebody else an owner somewhere; without a way to get there that is
    // half an instruction. An id the account's own list does not hold has no screen this page can
    // promise, so it stays text rather than becoming a link to a 404.
    const STRANGER = '99999999-9999-7999-8999-999999999999'
    server.use(
      http.delete(`${base}/me`, () =>
        HttpResponse.json(
          envelope('last_owner', 'an inventory must keep an owner', {
            inventory_ids: [inventory.id, STRANGER],
          }),
          { status: 409 },
        ),
      ),
    )
    await mountAccount()

    await userEvent.click(await armDelete('hunter2'))

    const note = await screen.findByRole('alert')
    expect(within(note).getByRole('link', { name: inventory.name })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}`,
    )
    // Named, so the reader can still recognise it, but not offered as somewhere to go.
    expect(note).toHaveTextContent(STRANGER)
    expect(within(note).getAllByRole('link')).toHaveLength(1)
  })

  it('renders a wrong password on the delete dialog field, not as a failed deletion', async () => {
    // `DELETE /me` answers the same 401 invalid_credentials as the change-password form when the
    // password is wrong. On the field, not as a banner: it is a typo, not a failed deletion.
    server.use(
      http.delete(`${base}/me`, () =>
        HttpResponse.json(envelope('invalid_credentials', 'invalid password'), { status: 401 }),
      ),
    )
    const onDeleted = vi.fn()
    await mountAccount(onDeleted)

    await userEvent.click(await armDelete('wrong-one'))

    expect(await screen.findByText(/not your password/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^your password$/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.queryByText('invalid password')).not.toBeInTheDocument()
    expect(onDeleted).not.toHaveBeenCalled()
  })

  it('does not carry a failed deletion into the next dialog', async () => {
    // A react-query mutation error outlives the dialog that produced it, so without a reset the
    // next dialog opens already showing the previous attempt's banner and request id.
    server.use(
      http.delete(`${base}/me`, () =>
        HttpResponse.json(envelope('forbidden', 'nope'), { status: 403 }),
      ),
    )
    await mountAccount()

    await userEvent.click(await armDelete('hunter2'))
    expect(await screen.findByText('nope')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))
    await userEvent.click(screen.getByRole('button', { name: /^delete my account$/i }))
    expect(screen.queryByText('nope')).not.toBeInTheDocument()
  })
})

/** Rows A2 and A4 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android account block', () => {
  it('names the display name’s button (row A2)', async () => {
    await mountAccount()
    expect(await screen.findByRole('button', { name: 'Save name' })).toBeInTheDocument()
  })

  it('says what a password change did (row A4)', async () => {
    await mountAccount()
    await typePassword(NEW)
    expect(
      await screen.findByText('Password changed — your other devices were signed out'),
    ).toBeInTheDocument()
  })
  /**
   * The card is on the page and keeps its three labels distinct from the two that were already
   * there. This is the test that fails if somebody labels the new field "Current password": the
   * password card's own helper does `getByLabelText(/^current password$/i)`, and two matches throw.
   * Mutation: label the new field "Current password" -> `prefills the display name…` and every
   * other test that calls `typePassword` fails on "Found multiple elements with the text of:
   * /^current password$/i".
   */
  it('carries the email card, with labels that do not collide with the password card', async () => {
    await mountAccount()
    expect(await screen.findByText('Confirmed')).toBeInTheDocument()
    expect(screen.getByLabelText(/^new email address$/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^confirm with your password$/i)).toBeInTheDocument()
    // Still exactly one of each of the page's original three.
    expect(screen.getByLabelText(/^current password$/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^new password$/i)).toBeInTheDocument()
    // And the address is still printed exactly once, under the title.
    expect(screen.getByText(user.email)).toBeInTheDocument()
  })

  /**
   * The account page is where a reader would go looking for anything about their address, so it is
   * where "nothing about mail" has to hold as a property of the PAGE.
   * Mutation: delete the `mail` gate from `EmailCard` -> this fails on
   * `expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()`.
   */
  it('says nothing about mail on a server that sends none', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverInfo({ email: false }))))
    server.use(http.get(`${base}/me`, () => HttpResponse.json(unverified())))
    await mountAccount()
    await screen.findByRole('button', { name: 'Save name' })
    expect(screen.queryByRole('button', { name: 'Resend' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/^new email address$/i)).not.toBeInTheDocument()
  })
  /**
   * The account page is where a reader would look for AI, so it is where "nothing is visible"
   * has to hold as a property of the PAGE rather than of a component nobody placed. The default
   * MSW server has no provider.
   * Mutation: render `<AiSettings />` unconditionally by deleting its `ai.drafts` guard -> the
   * `queryByRole('switch')` assertion fails.
   */
  it('says nothing about AI on a server that has none', async () => {
    await mountAccount()
    await screen.findByRole('button', { name: 'Save name' })
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
    expect(screen.queryByText(/Photos and questions are sent to/i)).not.toBeInTheDocument()
  })

  it('links the privacy policy', async () => {
    await mountAccount()
    await expectLegalLinks()
  })

  // Mutation: drop `<FeedbackLink />` from the page, or its href -> red.
  it('offers Help & feedback as a mail the reader writes, prefilled with the version', async () => {
    await mountAccount()
    const link = await screen.findByRole('link', { name: 'Help & feedback' })
    const href = link.getAttribute('href') ?? ''
    expect(href).toMatch(/^mailto:taldro@schauer\.to\?subject=taldro%20feedback&body=/)
    const body = decodeURIComponent(href.split('&body=')[1] ?? '')
    expect(body).toContain('Version: dev')
    expect(body).toMatch(/Platform: web \(.+\)/)
  })
})

/** Survivors of the nightly Stryker run (#77) on AccountPage.tsx; each test names its mutations. */
describe('AccountPage, at its edges', () => {
  const SHED = '22222222-2222-7222-8222-000000000077'

  function lastOwner(details: unknown) {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([inventory, { ...inventory, id: SHED, name: 'Shed' }]),
      ),
      http.delete(`${base}/me`, () =>
        HttpResponse.json(envelope('last_owner', 'an inventory must keep an owner', details), {
          status: 409,
        }),
      ),
    )
  }

  /**
   * A last_owner refusal without ids still says what to do, in the general sentence.
   * Mutations: `objectDetail()?.` -> `objectDetail().` (AccountPage.tsx:44); `!Array.isArray`
   * -> `false`, `[]` -> a made-up entry (:45); `entries.length === 0` -> `false` (:63).
   */
  it('says the general rule when a last_owner refusal names nothing', async () => {
    lastOwner(null)
    await mountAccount()
    await userEvent.click(await armDelete('hunter2'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'An inventory always has to keep at least one owner. Make somebody else an owner, then try again.',
    )
  })

  /**
   * One inventory is "it", several are "them", named in a comma list after a space.
   * Mutations: `entries.length === 1` -> `true`/`false`/`!==`, `'it'`/`'them'` -> `''` (:72); the
   * `' '` after "only owner of" -> `''` (:76); `i === 0` -> `true`/`false`/`!==`, `', '` -> `''`
   * (:79).
   */
  it('names one inventory as it, and several as them, in a list', async () => {
    lastOwner({ inventory_ids: [inventory.id] })
    const first = await mountAccount()
    await userEvent.click(await armDelete('hunter2'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'You are the only owner of Kitchen. Make somebody else an owner there, or delete it, then try again.',
    )
    first.unmount()

    lastOwner({ inventory_ids: [inventory.id, SHED] })
    await mountAccount()
    await userEvent.click(await armDelete('hunter2'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'You are the only owner of Kitchen, Shed. Make somebody else an owner there, or delete them, then try again.',
    )
  })

  /**
   * Before the account has loaded the name box is empty and Save is off; a name differing only by
   * trailing spaces is no change; nothing reads as a mismatch or a wrong password before anything
   * was sent.
   * Mutations: `useState('')` -> a word (:102); `serverName !== undefined` -> `true` (:126);
   * `displayName.trim()` -> `displayName` (:126); `useState(false)` -> `true` for the mismatch
   * (:107); `wrongCurrent` -> `true` (:137).
   */
  it('starts empty and quiet, and ignores trailing spaces in the name', async () => {
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.get(`${base}/me`, async () => {
        await held
        return HttpResponse.json(user)
      }),
    )
    await mountAccount()
    const input = screen.getByLabelText(/^display name$/i)
    expect(input).toHaveValue('')
    expect(screen.getByRole('button', { name: 'Save name' })).toBeDisabled()
    expect(screen.queryByText(/do not match/i)).not.toBeInTheDocument()
    expect(screen.queryByText('That is not your current password.')).not.toBeInTheDocument()
    release()
    await screen.findByDisplayValue(user.display_name)
    await userEvent.type(input, '  ')
    expect(screen.getByRole('button', { name: 'Save name' })).toBeDisabled()
  })

  /**
   * Any of the three password boxes makes the form dirty.
   * Mutations: `next !== ''` -> `false`, `confirm !== ''` -> `false` (:128).
   */
  it('arms Change password from the new or the repeat box alone', async () => {
    await mountAccount()
    const change = await screen.findByRole('button', { name: 'Change password' })
    await userEvent.type(screen.getByLabelText(/^new password$/i), 'x')
    expect(change).toBeEnabled()
    await userEvent.clear(screen.getByLabelText(/^new password$/i))
    expect(change).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/^repeat the new password$/i), 'x')
    expect(change).toBeEnabled()
  })

  /**
   * Saving a name stays on the page, says it is saving, and says it saved; a refusal that is not
   * about the field is a banner.
   * Mutations: `preventDefault()` dropped (:164); the `onSuccess` option -> `{}`, its arrow ->
   * `() => undefined`, its words -> `''` (:165); `'Saving…'` -> `''` (:194);
   * `nameErrors.size === 0` -> `false` (:172).
   */
  it('saves a name, says so, and bannered a refusal it has no field for', async () => {
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    let refuse = false
    server.use(
      http.patch(`${base}/me`, async () => {
        if (refuse) {
          return HttpResponse.json(envelope('conflict', 'Names are frozen today'), { status: 409 })
        }
        await held
        return HttpResponse.json({ ...user, display_name: 'New Name' })
      }),
    )
    await mountAccount()
    const input = await screen.findByDisplayValue(user.display_name)
    await userEvent.clear(input)
    await userEvent.type(input, 'New Name')
    const save = screen.getByRole('button', { name: 'Save name' })
    expect(fireEvent.submit(save.closest('form')!)).toBe(false)
    expect(await screen.findByRole('button', { name: /Saving…/ })).toBeInTheDocument()
    release()
    expect(await screen.findByText('Name updated.')).toBeInTheDocument()

    refuse = true
    await userEvent.type(input, 'x')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))
    expect(await screen.findByText('Names are frozen today')).toBeInTheDocument()
  })

  /**
   * The password form stays on the page, says it is changing, forgets a fixed mismatch, puts a
   * field refusal on its field and anything else in a banner.
   * Mutations: `preventDefault()` dropped (:210); `setMismatch(false)` -> `true` (:217);
   * `'Changing…'` -> `''` (:297); `pwErrors.size === 0` -> `true`/`false`/`!==` (:239);
   * `'current_password'` -> `''` (:255).
   */
  it('changes a password after a fixed mismatch, and places its refusals', async () => {
    let mode: 'slow' | 'field' | 'other' = 'slow'
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.post(`${base}/me/password`, async () => {
        if (mode === 'field') {
          return HttpResponse.json(
            envelope('validation_failed', 'no', [
              { field: 'current_password', message: 'is required here' },
            ]),
            { status: 422 },
          )
        }
        if (mode === 'other') {
          return HttpResponse.json(envelope('conflict', 'Passwords are frozen today'), {
            status: 409,
          })
        }
        await held
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await mountAccount()
    await typePassword(NEW, `${NEW}-typo`)
    expect(await screen.findByText(/do not match/i)).toBeInTheDocument()
    const repeat = screen.getByLabelText(/^repeat the new password$/i)
    await userEvent.clear(repeat)
    await userEvent.type(repeat, NEW)
    const button = screen.getByRole('button', { name: 'Change password' })
    expect(fireEvent.submit(button.closest('form')!)).toBe(false)
    expect(await screen.findByRole('button', { name: /Changing…/ })).toBeInTheDocument()
    expect(screen.queryByText(/do not match/i)).not.toBeInTheDocument()
    release()
    await waitFor(() => expect(screen.getByLabelText(/^current password$/i)).toHaveValue(''))

    mode = 'field'
    await typePassword(NEW)
    await waitFor(() =>
      expect(screen.getByLabelText(/^current password$/i)).toHaveAccessibleDescription(
        /is required here/,
      ),
    )
    expect(screen.queryByText('no')).not.toBeInTheDocument()

    mode = 'other'
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }))
    expect(await screen.findByText('Passwords are frozen today')).toBeInTheDocument()
  })

  /**
   * Every password box has a named reveal toggle: three in the password card, one in the email
   * card, and one more in the delete dialog.
   * Mutations: the toggle props -> `{}` or the name -> `''` (:249, :264, :282, :366).
   */
  it('names every reveal toggle', async () => {
    await mountAccount()
    await screen.findByDisplayValue(user.display_name)
    expect(screen.getAllByRole('button', { name: 'Reveal what is typed' })).toHaveLength(4)
    await userEvent.click(screen.getByRole('button', { name: /^delete my account$/i }))
    await screen.findByLabelText(/^your password$/i)
    expect(screen.getAllByRole('button', { name: 'Reveal what is typed' })).toHaveLength(5)
  })

  /** Mutation: the `' '` before the Devices link -> `''` (:306). */
  it('points to Devices in a sentence with its spaces', async () => {
    await mountAccount()
    const link = await screen.findByRole('link', { name: 'Devices' })
    expect(link.parentElement).toHaveTextContent(/revoke it on Devices\.$/)
  })

  /**
   * Cancel closes the dialog and forgets the password typed into it; a deletion that went through
   * empties the box too.
   * Mutations: `setDeleting(false)` -> `true` (:381); `setDeletePassword('')` -> a word (:382,
   * :390).
   */
  it('closes the delete dialog on cancel and forgets its password', async () => {
    const onDeleted = vi.fn()
    await mountAccount(onDeleted)
    await armDelete('hunter2')
    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))
    await waitFor(() => expect(screen.queryByLabelText(/^your password$/i)).not.toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: /^delete my account$/i }))
    expect(await screen.findByLabelText(/^your password$/i)).toHaveValue('')

    await userEvent.type(screen.getByLabelText(/^your password$/i), 'hunter2')
    await userEvent.type(screen.getByLabelText(/type .* to confirm/i), user.email)
    await userEvent.click(screen.getByRole('button', { name: /^delete account$/i }))
    await waitFor(() => expect(onDeleted).toHaveBeenCalled())
    expect(screen.getByLabelText(/^your password$/i)).toHaveValue('')
  })

  /**
   * The nightly Stryker survivors of #196 in this file.
   * Mutation: `tabIndex={-1}` -> `+1` -> the heading joins the tab order, ahead of the form.
   */
  it('lets the router focus its heading without putting it in the tab order', async () => {
    await mountAccount()
    expect(await screen.findByRole('heading', { name: 'Your account', level: 1 })).toHaveAttribute(
      'tabindex',
      '-1',
    )
  })

  /** Mutation: `fieldError(pwErrors, 'new_password')` -> `fieldError(pwErrors, '')`. */
  it('binds a validation_failed on new_password to the new password box', async () => {
    server.use(
      http.post(`${base}/me/password`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'invalid request', [
            { field: 'new_password', message: 'is on a list of breached passwords' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await mountAccount()
    await typePassword(NEW)
    const box = screen.getByLabelText(/^new password$/i)
    await vi.waitFor(() =>
      expect(box).toHaveAccessibleDescription(/is on a list of breached passwords/),
    )
    expect(box).toHaveAttribute('aria-invalid', 'true')
  })
})
