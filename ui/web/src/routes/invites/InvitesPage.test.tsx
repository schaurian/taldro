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

import { invite, inventory } from '../../../test/fixtures'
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
    expect(within(rows[0]!).getByText(/^can edit · 0 of 1 uses · expires /)).toBeInTheDocument()
    // `max_uses: null` and `expires_at: null` are words, not blanks and not "Invalid Date".
    expect(within(rows[1]!).getByText('can view · 0 uses · never expires')).toBeInTheDocument()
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
      await screen.findByText('can edit · 2 of 5 uses · expires in 6 days'),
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
    expect(await screen.findByText('can view · 3 uses · never expires')).toBeInTheDocument()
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
