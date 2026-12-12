import { QueryClientProvider } from '@tanstack/react-query'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary, Role } from '@/api/types'
import { ToastProvider } from '@/components/Toasts'
import { MembersPage, SOLE_OWNER, splitEmail } from '@/routes/members/MembersPage'

import { render } from '../../../test/render'

import { envelope, inventory, member, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrapAs(role: Role, onLeft = vi.fn(), queryClient = makeQueryClient()) {
  const inv: InventorySummary = { ...inventory, role }
  return {
    onLeft,
    queryClient,
    ...render(
      <QueryClientProvider client={queryClient}>
        <ToastProvider>
          <InventoryContext.Provider value={{ inventory: inv, caps: caps(role) }}>
            <MembersPage onLeft={onLeft} />
          </InventoryContext.Provider>
        </ToastProvider>
      </QueryClientProvider>,
    ),
  }
}

/** The signed-in account is one of the members, which is the state every real page is in. */
/** The reader is the viewer row: someone who may leave, unlike the only owner. */
function meIsTheViewer(): void {
  server.use(
    http.get(`${base}/inventories/:inv/members`, () =>
      HttpResponse.json([
        member(1, 'owner'),
        member(2, 'editor'),
        { ...member(3, 'viewer'), user_id: user.id },
      ]),
    ),
  )
}

function meIsPerson1(): void {
  server.use(
    http.get(`${base}/inventories/:inv/members`, () =>
      HttpResponse.json([
        { ...member(1, 'owner'), user_id: user.id },
        member(2, 'editor'),
        member(3, 'viewer'),
      ]),
    ),
  )
}

describe('MembersPage', () => {
  it('lists every member with email, display name, role and joined date', async () => {
    wrapAs('viewer')
    const rows = await screen.findAllByRole('listitem')
    expect(rows).toHaveLength(3)
    expect(within(rows[1]!).getByText('Person 2')).toBeInTheDocument()
    expect(within(rows[1]!).getByTestId('member-email')).toHaveTextContent('person2@taldro.test')
    expect(within(rows[1]!).getByText(/joined 5 Jan$/)).toBeInTheDocument()
    // A role a viewer cannot change is text, not a disabled control -- and it is the WORD,
    // never the wire value (row P3).
    expect(within(rows[1]!).getByText('Can edit')).toBeInTheDocument()
  })

  it('shows a role select and Remove only for an owner', async () => {
    wrapAs('editor')
    await screen.findByText('Person 1')
    expect(screen.queryByRole('combobox', { name: /role of Person 2/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^remove Person 2$/i })).not.toBeInTheDocument()
  })

  it('shows Leave this inventory to every role, including a viewer', async () => {
    // API spec section 6: any signed-in member may leave. Leaving is remove_member on your own
    // id, so gating it behind `caps.admin` would trap a viewer in an inventory for good.
    wrapAs('viewer')
    expect(await screen.findByRole('button', { name: /leave this inventory/i })).toBeInTheDocument()
  })

  /**
   * Review r1, #17: the only owner was offered an Owner dropdown on their own row and a red Leave
   * button, both of which the API can only refuse. Both are disabled and the reason is said.
   * Mutation: `const soleOwner = false` -> the Leave button is enabled.
   */
  it('tells the only owner why they cannot leave or change their own role', async () => {
    meIsPerson1()
    wrapAs('owner')
    expect(await screen.findByText(SOLE_OWNER)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /leave this inventory/i })).toBeDisabled()
    expect(screen.getByRole('combobox', { name: /role of Person 1/i })).toBeDisabled()
    // Everybody else's role is still the owner's to change.
    expect(screen.getByRole('combobox', { name: /role of Person 2/i })).toBeEnabled()
  })

  it('changes a role and sends only { role }', async () => {
    const bodies: unknown[] = []
    const users: string[] = []
    server.use(
      http.patch(`${base}/inventories/:inv/members/:user`, async ({ params, request }) => {
        users.push(String(params.user))
        bodies.push(await request.json())
        return HttpResponse.json({ ...member(2, 'owner') })
      }),
    )
    wrapAs('owner')

    await userEvent.selectOptions(
      await screen.findByRole('combobox', { name: /role of Person 2/i }),
      'owner',
    )

    await vi.waitFor(() => expect(bodies[0]).toEqual({ role: 'owner' }))
    expect(users[0]).toBe(member(2, 'editor').user_id)
  })

  it('marks your own row and does not offer to remove yourself twice', async () => {
    // Removing yourself IS leaving, and Leave is its own control below the list. Two buttons
    // doing the same thing with different wording is how a reader ends up not trusting either.
    meIsPerson1()
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    expect(within(rows[0]!).getByText(/^you$/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^remove Person 1$/i })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^remove Person 2$/i })).toBeInTheDocument()
  })

  it('renders last_owner with its details rather than a generic conflict', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/members/:user`, () =>
        HttpResponse.json(
          envelope('last_owner', 'an inventory must keep an owner', {
            inventory_ids: [inventory.id],
          }),
          { status: 409 },
        ),
      ),
    )
    wrapAs('owner')
    await userEvent.selectOptions(
      await screen.findByRole('combobox', { name: /role of Person 1/i }),
      'viewer',
    )

    const note = await screen.findByText(/keep at least one owner/i)
    // Naming this inventory is the difference between "something went wrong" and an instruction.
    expect(note).toHaveTextContent(inventory.name)
    expect(note).toHaveTextContent(/make somebody else an owner/i)
    // And the generic banner the API's own message would have produced is NOT also on screen.
    expect(screen.queryByText('an inventory must keep an owner')).not.toBeInTheDocument()
  })

  it('confirms a removal by typing the member display name', async () => {
    let removed = 0
    let removedUser = ''
    server.use(
      http.delete(`${base}/inventories/:inv/members/:user`, ({ params }) => {
        removed += 1
        removedUser = String(params.user)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    wrapAs('owner')

    await userEvent.click(await screen.findByRole('button', { name: /^remove Person 2$/i }))
    const confirm = screen.getByRole('button', { name: /^remove member$/i })
    expect(confirm).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/type Person 2 to confirm/i), 'Person 2')
    await userEvent.click(confirm)

    await vi.waitFor(() => expect(removed).toBe(1))
    // The waitFor above passes the moment the counter first reaches 1; this fails if a second
    // DELETE arrives a tick later.
    expect(removed).toBe(1)
    expect(removedUser).toBe(member(2, 'editor').user_id)
  })

  it('leaves by removing your own membership and tells the route', async () => {
    meIsTheViewer()
    let removedUser = ''
    server.use(
      http.delete(`${base}/inventories/:inv/members/:user`, ({ params }) => {
        removedUser = String(params.user)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { onLeft } = wrapAs('viewer')

    await userEvent.click(await screen.findByRole('button', { name: /leave this inventory/i }))
    await userEvent.type(screen.getByLabelText(/type Kitchen to confirm/i), 'Kitchen')
    await userEvent.click(screen.getByRole('button', { name: /^leave$/i }))

    await vi.waitFor(() => expect(onLeft).toHaveBeenCalled())
    expect(removedUser).toBe(user.id)
  })

  it('drops this inventory from the cache on the way out rather than asking for it again', async () => {
    // Invalidating would ask the API for members, items and the inventory itself the instant
    // after losing access to all three. `useDeleteInventory` removes for the same reason.
    meIsTheViewer()
    const queryClient = makeQueryClient()
    queryClient.setQueryData(qk.inventory(inventory.id), inventory)
    queryClient.setQueryData(qk.invites(inventory.id), [])
    const { onLeft } = wrapAs('viewer', vi.fn(), queryClient)

    await userEvent.click(await screen.findByRole('button', { name: /leave this inventory/i }))
    await userEvent.type(screen.getByLabelText(/type Kitchen to confirm/i), 'Kitchen')
    await userEvent.click(screen.getByRole('button', { name: /^leave$/i }))

    await vi.waitFor(() => expect(onLeft).toHaveBeenCalled())
    expect(queryClient.getQueryData(qk.inventory(inventory.id))).toBeUndefined()
    expect(queryClient.getQueryData(qk.invites(inventory.id))).toBeUndefined()
  })

  it('explains a last_owner refusal inside the Leave dialog, where the reader is looking', async () => {
    // The page-level note is behind a modal while the dialog is open, so the one case that can
    // refuse a Leave has to say so in the dialog itself. Two owners on screen: the other one was
    // demoted under this tab, which is how a Leave the page offered can still meet `last_owner`.
    server.use(
      http.get(`${base}/inventories/:inv/members`, () =>
        HttpResponse.json([{ ...member(1, 'owner'), user_id: user.id }, member(2, 'owner')]),
      ),
      http.delete(`${base}/inventories/:inv/members/:user`, () =>
        HttpResponse.json(
          envelope('last_owner', 'an inventory must keep an owner', {
            inventory_ids: [inventory.id],
          }),
          { status: 409 },
        ),
      ),
    )
    const { onLeft } = wrapAs('owner')

    await userEvent.click(await screen.findByRole('button', { name: /leave this inventory/i }))
    await userEvent.type(screen.getByLabelText(/type Kitchen to confirm/i), 'Kitchen')
    await userEvent.click(screen.getByRole('button', { name: /^leave$/i }))

    // `[role="dialog"]`, not the `dialog` element: the confirm is a Mantine `Modal` now.
    const dialog = screen
      .getByRole('button', { name: /^leave$/i })
      .closest<HTMLElement>('[role="dialog"]')
    expect(await within(dialog!).findByText(/keep at least one owner/i)).toBeInTheDocument()
    expect(onLeft).not.toHaveBeenCalled()
  })

  it('does not carry a failed removal into the next dialog', async () => {
    // A mutation error outlives the dialog that produced it, so a fresh dialog would open
    // already showing the previous attempt's banner, request id and all.
    server.use(
      http.delete(`${base}/inventories/:inv/members/:user`, () =>
        HttpResponse.json(envelope('forbidden', 'nope'), { status: 403 }),
      ),
    )
    wrapAs('owner')

    await userEvent.click(await screen.findByRole('button', { name: /^remove Person 2$/i }))
    await userEvent.type(screen.getByLabelText(/type Person 2 to confirm/i), 'Person 2')
    await userEvent.click(screen.getByRole('button', { name: /^remove member$/i }))
    expect(await screen.findByText('nope')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))
    await userEvent.click(screen.getByRole('button', { name: /^remove Person 3$/i }))
    expect(screen.queryByText('nope')).not.toBeInTheDocument()
  })

  /**
   * A promotion that would take a seat the plan does not have. The owner is told the numbers
   * and the three ways out; nobody is demoted and nothing else changed.
   * Mutation: drop `planContext="promote"` from the role-change banner -> it reads the generic
   * "Every seat on this inventory’s plan is taken." and the "(8 of 8)" assertion fails.
   */
  it('says every seat is taken when a promotion would need one', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/members/:user`, () =>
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
    wrapAs('owner')
    await userEvent.selectOptions(
      await screen.findByRole('combobox', { name: /role of Person 3/i }),
      'editor',
    )
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Every seat on this inventory’s plan is taken (8 of 8).')
    expect(alert).not.toHaveTextContent('every seat of the plan is taken')
  })
})

/** Rows P1, P2 and P3 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android Members screen', () => {
  it('says what the screen is (row P1)', async () => {
    wrapAs('owner')
    expect(await screen.findByRole('heading', { name: 'People' })).toBeInTheDocument()
  })

  it('counts the people and says who you are (row P2)', async () => {
    wrapAs('owner')
    expect(await screen.findByText('3 people · you are the owner')).toBeInTheDocument()
  })

  it('tells a reader who cannot change it so (row P2)', async () => {
    wrapAs('viewer')
    expect(await screen.findByText('3 people · only an owner can change this')).toBeInTheDocument()
  })

  it('dates a membership the way the app does (row P3)', async () => {
    wrapAs('owner')
    // `member()` joins on 2026-01-05, and `formatDate` drops the year inside the current one.
    // Three members, three identical join dates in the fixture, so this is scoped to one row.
    const rows = await screen.findAllByRole('listitem')
    expect(within(rows[0]!).getByText(/joined 5 Jan$/)).toBeInTheDocument()
  })

  it('offers the roles as words (row P3)', async () => {
    wrapAs('owner')
    const select = await screen.findByLabelText('Role of Person 1')
    expect([...select.querySelectorAll('option')].map((o) => o.textContent)).toEqual([
      'Can view',
      'Can edit',
      'Owner',
    ])
  })

  it('reads a role a viewer cannot change as a word too (row P3)', async () => {
    wrapAs('viewer')
    await screen.findByText('Person 1')
    // Three rows, three words, and not one `viewer` / `editor` / `owner` among them.
    expect(screen.getByText('Owner')).toBeInTheDocument()
    expect(screen.getByText('Can edit')).toBeInTheDocument()
    expect(screen.getByText('Can view')).toBeInTheDocument()
  })
})

/**
 * The address is cut in the middle, never at its end: the domain is a part of its own that does
 * not shrink. Mutation: render the address as one `<Text>` again (or drop the domain part's
 * `flexShrink: 0`) -> the domain part is missing or shrinkable and this fails.
 */
describe('the address line', () => {
  it('splits at the last @, and keeps a string without one whole', () => {
    expect(splitEmail('final5-robin@taldro.test')).toEqual({
      local: 'final5-robin',
      domain: '@taldro.test',
    })
    expect(splitEmail('odd@name@example.com')).toEqual({
      local: 'odd@name',
      domain: '@example.com',
    })
    expect(splitEmail('nobody')).toEqual({ local: 'nobody', domain: '' })
  })

  it('draws the address on its own line, the domain never cut, the date on the next', async () => {
    wrapAs('owner')
    const rows = await screen.findAllByRole('listitem')
    const email = within(rows[1]!).getByTestId('member-email')
    expect(email).toHaveAttribute('title', 'person2@taldro.test')
    const local = email.querySelector('[data-part="local"]') as HTMLElement
    const domain = email.querySelector('[data-part="domain"]') as HTMLElement
    expect(local.textContent).toBe('person2')
    expect(local.style.textOverflow).toBe('ellipsis')
    expect(domain.textContent).toBe('@taldro.test')
    expect(domain.style.flexShrink).toBe('0')
    // The date is not on the address's line, so the cut can never eat it.
    expect(email.textContent).not.toMatch(/joined/)
    expect(within(rows[1]!).getByText(/^joined 5 Jan$/)).toBeInTheDocument()
  })

  it('draws no address line for a member the API sends without one (security audit L7)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/members`, () =>
        HttpResponse.json([{ ...member(1, 'owner'), email: null }]),
      ),
    )
    wrapAs('viewer')
    const rows = await screen.findAllByRole('listitem')
    expect(within(rows[0]!).queryByTestId('member-email')).not.toBeInTheDocument()
    expect(within(rows[0]!).getByText(/^joined /)).toBeInTheDocument()
  })
})
