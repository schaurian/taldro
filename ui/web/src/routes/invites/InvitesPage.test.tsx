import { QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary, Role } from '@/api/types'
import { ToastProvider } from '@/components/Toasts'
import { qrSvgPath } from '@/lib/qrcode'
import { InvitesPage } from '@/routes/invites/InvitesPage'

import { render } from '../../../test/render'

import { envelope, invite, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrapAs(role: Role) {
  const inv: InventorySummary = { ...inventory, role }
  return render(
    <QueryClientProvider client={makeQueryClient()}>
      <ToastProvider>
        <InventoryContext.Provider value={{ inventory: inv, caps: caps(role) }}>
          <InvitesPage />
        </InventoryContext.Provider>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

/**
 * jsdom has no Clipboard API at all, and a real browser has none on an insecure origin. Both
 * arms of the copy have to be exercised, so the stub is installed per test and replaced where a
 * test wants the refusal.
 */
function stubClipboard(writeText: (text: string) => Promise<void>): void {
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
}

/**
 * An ISO instant exactly `n` calendar days out, anchored at local midday.
 *
 * `Date.now() + n * 86_400_000` is not that: run at 23:50 it lands on day n+1, and
 * `formatRelative` counts CALENDAR days, so a fixture built that way reads "in 7 days" for half
 * the day and hands over to a date for the rest.
 */
function inCalendarDays(n: number): string {
  const d = new Date()
  d.setHours(12, 0, 0, 0)
  d.setDate(d.getDate() + n)
  return d.toISOString()
}

beforeEach(() => {
  stubClipboard(() => Promise.resolve())
})

describe('InvitesPage', () => {
  it('lists invites with role, uses, cap and expiry, saying "never" where the field is null', async () => {
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    expect(rows).toHaveLength(2)
    expect(within(rows[0]!).getByText(/^Can edit · 0 of 1 uses · expires /)).toBeInTheDocument()
    // `max_uses: null` and `expires_at: null` are words, not blanks and not "Invalid Date".
    expect(within(rows[1]!).getByText('Can view · 0 uses · never expires')).toBeInTheDocument()
  })

  it('creates an invite with the chosen role, expiry and cap', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/invites`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(invite(9), { status: 201 })
      }),
    )
    wrapAs('owner')

    await userEvent.selectOptions(await screen.findByLabelText(/^role$/i), 'editor')
    await userEvent.selectOptions(screen.getByLabelText(/expires/i), '24')
    await userEvent.selectOptions(screen.getByLabelText(/uses/i), '5')
    await userEvent.click(screen.getByRole('button', { name: 'Create the code' }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ role: 'editor', expires_in_hours: 24, max_uses: 5 })

    // "Never" and "unlimited" OMIT the field rather than sending null: the schema says
    // 1..8760 and 1..1000 when given, and that absent is what means "no limit".
    await userEvent.selectOptions(screen.getByLabelText(/^role$/i), 'viewer')
    await userEvent.selectOptions(screen.getByLabelText(/expires/i), 'never')
    await userEvent.selectOptions(screen.getByLabelText(/uses/i), 'unlimited')
    await userEvent.click(screen.getByRole('button', { name: 'Create the code' }))
    await vi.waitFor(() => expect(bodies).toHaveLength(2))
    expect(bodies[1]).toEqual({ role: 'viewer' })
  })

  /**
   * Review r1, P3: the options read "in 7 days", "never", "unlimited" beside the role's "Can
   * edit". Every option starts with a capital, like every other choice in the app.
   * Mutation: put back `label: 'never'` -> the expiry assertion fails.
   */
  it('writes its options in sentence case', async () => {
    wrapAs('owner')
    const optionsOf = (label: RegExp) =>
      Array.from(screen.getByLabelText(label).querySelectorAll('option')).map((o) => o.textContent)
    await screen.findByLabelText(/expires/i)
    expect(optionsOf(/expires/i)).toEqual(['In 24 hours', 'In 7 days', 'In 30 days', 'Never'])
    expect(optionsOf(/uses/i)).toEqual(['1 use', '5 uses', '25 uses', 'Unlimited'])
  })

  it('renders the invite link against the public origin and offers a copy button', async () => {
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    const link = `${window.location.origin}/invite/code1`
    expect(within(rows[0]!).getByText(link)).toBeInTheDocument()

    fireEvent.click(within(rows[0]!).getByRole('button', { name: /copy link/i }))
    expect(await screen.findByText(/copied/i)).toBeInTheDocument()
  })

  it('says so when the clipboard refuses, rather than failing silently', async () => {
    // An insecure context, a denied permission and Firefox without a user gesture all reject,
    // and an unhandled rejection means a link the reader believes was copied.
    stubClipboard(() => Promise.reject(new Error('denied')))
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')

    fireEvent.click(within(rows[0]!).getByRole('button', { name: /copy link/i }))
    expect(await screen.findByText(/could not copy/i)).toBeInTheDocument()
  })

  it('renders a QR of the invite link, labelled for the inventory', async () => {
    wrapAs('owner')
    const codes = await screen.findAllByRole('img', {
      name: /QR code for the invite to Kitchen/i,
    })
    expect(codes).toHaveLength(2)
    // The same symbol `qrcode.test.ts` pins module for module against libqrencode, so this is
    // a QR that scans rather than merely a QR that renders.
    expect(codes[0]!.querySelector('path')?.getAttribute('d')).toBe(
      qrSvgPath(`${window.location.origin}/invite/code1`).d,
    )
  })

  it('revokes an invite by id after a confirm', async () => {
    // By id, not by code: the route parses the segment as a uuid, so a code is a 400.
    let revoked = 0
    let revokedId = ''
    server.use(
      http.delete(`${base}/inventories/:inv/invites/:id`, ({ params }) => {
        revoked += 1
        revokedId = String(params.id)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')

    await userEvent.click(within(rows[0]!).getByRole('button', { name: /^revoke$/i }))
    await userEvent.click(screen.getByRole('button', { name: /^revoke invite$/i }))

    await vi.waitFor(() => expect(revoked).toBe(1))
    // The waitFor passes the moment the counter first reaches 1; this fails on a duplicate.
    expect(revoked).toBe(1)
    expect(revokedId).toBe(invite(1).id)
  })

  it('shows a spent invite as spent rather than hiding it', async () => {
    // The API keeps returning it, and a row that silently disappears looks like a revocation
    // nobody performed.
    server.use(
      http.get(`${base}/inventories/:inv/invites`, () =>
        HttpResponse.json([invite(1, { uses: 1, max_uses: 1 })]),
      ),
    )
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    expect(rows).toHaveLength(1)
    expect(within(rows[0]!).getByText(/spent/)).toBeInTheDocument()
  })

  it('renders nothing for an editor, because invites are owner-only', async () => {
    wrapAs('editor')
    expect(await screen.findByText(/only an owner/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Create the code' })).not.toBeInTheDocument()
    expect(screen.queryByRole('listitem')).not.toBeInTheDocument()
  })
})

/** Rows V1, V2, V3 and V5 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android invite block', () => {
  it('says what a code is for when there are none (row V2)', async () => {
    server.use(http.get(`${base}/inventories/:inv/invites`, () => HttpResponse.json([])))
    wrapAs('owner')
    expect(await screen.findByText('No open invite codes')).toBeInTheDocument()
    expect(
      screen.getByText('Create a code to let someone into this inventory.'),
    ).toBeInTheDocument()
  })

  it('describes a code in three clauses (row V3)', async () => {
    const inSixDays = inCalendarDays(6)
    server.use(
      http.get(`${base}/inventories/:inv/invites`, () =>
        HttpResponse.json([
          invite(1, { role: 'editor', uses: 2, max_uses: 5, expires_at: inSixDays }),
        ]),
      ),
    )
    wrapAs('owner')
    expect(
      await screen.findByText('Can edit · 2 of 5 uses · expires in 6 days'),
    ).toBeInTheDocument()
  })

  it('says a code with no cap and no expiry plainly (row V3)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/invites`, () =>
        HttpResponse.json([
          invite(2, { role: 'viewer', uses: 3, max_uses: null, expires_at: null }),
        ]),
      ),
    )
    wrapAs('owner')
    expect(await screen.findByText('Can view · 3 uses · never expires')).toBeInTheDocument()
  })

  it('names the primary the way the app does (row V5)', async () => {
    wrapAs('owner')
    expect(await screen.findByRole('button', { name: 'Create the code' })).toBeInTheDocument()
  })

  it('offers the roles as words (row V5)', async () => {
    wrapAs('owner')
    const select = await screen.findByLabelText('Role')
    expect([...select.querySelectorAll('option')].map((o) => o.textContent)).toEqual([
      'Can view',
      'Can edit',
      'Owner',
    ])
  })
})

/** Survivors of the nightly Stryker run (#77) on InvitesPage.tsx; each test names its mutations. */
describe('InvitesPage, at its edges', () => {
  /** Mutation: either title's `tabIndex={-1}` -> `+1` (InvitesPage.tsx:58, :98). */
  it('lets the title take focus without a stop in the tab order', async () => {
    const owner = wrapAs('owner')
    expect(await screen.findByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
    owner.unmount()
    wrapAs('editor')
    expect(await screen.findByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
  })

  /**
   * Untouched, the form makes a one-use editor code for 7 days, and says it did.
   * Mutations: the defaults `'editor'`, `'168'`, `'1'` -> `''` (:79-81); `preventDefault()`
   * dropped (:107); the `onSuccess` option -> `{}`, its arrow -> `() => undefined`, its words ->
   * `''` (:108-109).
   */
  it('creates a one-use editor code for 7 days by default, and says so', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/invites`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(invite(9), { status: 201 })
      }),
    )
    wrapAs('owner')
    const button = await screen.findByRole('button', { name: 'Create the code' })
    const form = button.closest('form')!
    // `false` is "the default was prevented": the page does not navigate away on submit.
    expect(fireEvent.submit(form)).toBe(false)
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ role: 'editor', expires_in_hours: 168, max_uses: 1 })
    expect(await screen.findByText('Invite created.')).toBeInTheDocument()
  })

  /**
   * Every option sends the number its words say, chosen by its words.
   * Mutations: the option values `'viewer'`, `'24'`, `'168'`, `'1'`, `'25'` -> `''`
   * (:127, :137, :138, :148, :150).
   */
  it('sends what each option says', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/invites`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(invite(9), { status: 201 })
      }),
    )
    wrapAs('owner')
    const pick = async (label: RegExp, option: string) => {
      const select = screen.getByLabelText(label)
      await userEvent.selectOptions(
        select,
        within(select).getByRole<HTMLOptionElement>('option', { name: option }),
      )
    }
    await screen.findByLabelText(/^role$/i)
    const send = async (n: number) => {
      await userEvent.click(screen.getByRole('button', { name: 'Create the code' }))
      await vi.waitFor(() => expect(bodies).toHaveLength(n))
    }
    await pick(/^role$/i, 'Can view')
    await pick(/expires/i, 'In 24 hours')
    await pick(/uses/i, '25 uses')
    await send(1)
    expect(bodies[0]).toEqual({ role: 'viewer', expires_in_hours: 24, max_uses: 25 })

    await pick(/expires/i, 'In 30 days')
    await pick(/expires/i, 'In 7 days')
    await pick(/uses/i, '5 uses')
    await pick(/uses/i, '1 use')
    await send(2)
    expect(bodies[1]).toEqual({ role: 'viewer', expires_in_hours: 168, max_uses: 1 })

    // The two options no send above ends on. Mutations: `'owner'` -> `''` (:127), `'720'` -> `''`
    // (:138) -> the body carries `role: ''` / no `expires_in_hours` of 720.
    await pick(/^role$/i, 'Owner')
    await pick(/expires/i, 'In 30 days')
    await send(3)
    expect(bodies[2]).toEqual({ role: 'owner', expires_in_hours: 720, max_uses: 1 })
  })

  /** Mutation: `'Creating…'` -> `''` (:155) -> the button goes blank while it works. */
  it('says it is creating while the request is out', async () => {
    let release: () => void = () => undefined
    // Up front, not in the handler: msw 3 can run the handler after release() was called.
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.post(`${base}/inventories/:inv/invites`, async () => {
        await held
        return HttpResponse.json(invite(9), { status: 201 })
      }),
    )
    wrapAs('owner')
    await userEvent.click(await screen.findByRole('button', { name: 'Create the code' }))
    expect(await screen.findByRole('button', { name: /Creating…/ })).toBeInTheDocument()
    release()
    expect(await screen.findByRole('button', { name: 'Create the code' })).toBeInTheDocument()
  })

  /**
   * Web audit 2026-12-25, #4: Create the code was `disabled` while the request was out, which
   * dropped focus to the body; afterwards nothing took it. Now the button stays focusable and the
   * new code's Copy link takes focus. Mutation: put back `disabled`/`loading` on a plain `Button`
   * -> it is disabled while creating. Mutation: drop the `shown` effect -> focus stays on Create.
   */
  it('keeps Create focusable while it works, then focuses the new code', async () => {
    let release: () => void = () => undefined
    const held = new Promise<void>((r) => {
      release = r
    })
    let made = false
    server.use(
      http.post(`${base}/inventories/:inv/invites`, async () => {
        await held
        made = true
        return HttpResponse.json(invite(9), { status: 201 })
      }),
      http.get(`${base}/inventories/:inv/invites`, () =>
        HttpResponse.json(made ? [invite(1), invite(9)] : [invite(1)]),
      ),
    )
    wrapAs('owner')
    await userEvent.click(await screen.findByRole('button', { name: 'Create the code' }))
    const busy = await screen.findByRole('button', { name: /Creating…/ })
    expect(busy).not.toBeDisabled()
    expect(busy).toHaveAttribute('aria-disabled', 'true')
    expect(busy).toHaveFocus()
    release()
    await vi.waitFor(() => expect(screen.getAllByRole('listitem')).toHaveLength(2))
    const row = screen.getAllByRole('listitem')[1]!
    await vi.waitFor(() =>
      expect(within(row).getByRole('button', { name: 'Copy link' })).toHaveFocus(),
    )
  })

  /**
   * A copy that failed is an error toast, not an info one.
   * Mutation: the tone `'error'` -> `''` (:87).
   */
  it('marks a failed copy as an error', async () => {
    stubClipboard(() => Promise.reject(new Error('denied')))
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    fireEvent.click(within(rows[0]!).getByRole('button', { name: /copy link/i }))
    const toast = await screen.findByText(/could not copy/i)
    expect(toast.closest('[data-tone]')).toHaveAttribute('data-tone', 'error')
  })

  /**
   * The empty state is for an empty list only: not beside codes, not before the list arrives.
   * Mutations: `list.isSuccess` -> `true`, `list.data.length === 0` -> `true` (:162). The list
   * carries no bullets: `{ listStyle: 'none' }` -> `{}` or `''` (:169).
   */
  it('shows the empty state only for an empty list, and the list without bullets', async () => {
    wrapAs('owner')
    expect(screen.queryByText('No open invite codes')).not.toBeInTheDocument()
    await screen.findAllByRole('listitem')
    expect(screen.queryByText('No open invite codes')).not.toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Invite codes' }).style.listStyle).toBe('none')
  })

  /** Mutation: the banner's `onRetry` -> `() => undefined` (:101). */
  it('retries a list that failed to load', async () => {
    let fail = true
    server.use(
      http.get(`${base}/inventories/:inv/invites`, () =>
        fail
          ? HttpResponse.json(envelope('not_found', 'No list here'), { status: 404 })
          : HttpResponse.json([invite(1)]),
      ),
    )
    wrapAs('owner')
    const banner = await screen.findByRole('alert')
    fail = false
    await userEvent.click(within(banner).getByRole('button', { name: 'Retry' }))
    expect(await screen.findAllByRole('listitem')).toHaveLength(1)
  })

  /**
   * The revoke dialog is closed until a row asks for it, names the inventory, closes on Cancel
   * forgetting a failure, and closes with a toast once the revoke went through.
   * Mutations: `revoking !== null` -> `true` (:216); the body -> `` (:218); `closeRevoke`'s body
   * -> `{}`, `setRevoking(null)` or `revoke.reset()` dropped (:91-93); the `onSuccess` option ->
   * `{}`, its body -> `{}`, `setRevoking(null)` dropped, its words -> `''` (:227-230).
   */
  it('opens, cancels and completes a revoke', async () => {
    let fail = true
    server.use(
      http.delete(`${base}/inventories/:inv/invites/:id`, () =>
        fail
          ? HttpResponse.json(envelope('not_found', 'That code is gone'), { status: 404 })
          : new HttpResponse(null, { status: 204 }),
      ),
    )
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    expect(screen.queryByText('Revoke this invite')).not.toBeInTheDocument()

    await userEvent.click(within(rows[0]!).getByRole('button', { name: /^revoke$/i }))
    expect(
      await screen.findByText(
        'Nobody will be able to join Kitchen with this link any more. People who already joined stay members.',
      ),
    ).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /^revoke invite$/i }))
    expect(await screen.findByText('That code is gone')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    await vi.waitFor(() => expect(screen.queryByText('Revoke this invite')).not.toBeInTheDocument())

    fail = false
    await userEvent.click(within(rows[0]!).getByRole('button', { name: /^revoke$/i }))
    await screen.findByText('Revoke this invite')
    // The failure of the first attempt was forgotten on Cancel.
    expect(screen.queryByText('That code is gone')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /^revoke invite$/i }))
    expect(await screen.findByText('Invite revoked.')).toBeInTheDocument()
    await vi.waitFor(() => expect(screen.queryByText('Revoke this invite')).not.toBeInTheDocument())
  })
})
