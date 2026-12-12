import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { IndexPage } from '@/routes/inventories/IndexPage'
import { INVITE_CODE, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

describe('IndexPage', () => {
  it('lists every inventory with its role and item count', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Kitchen')).toBeInTheDocument()
    expect(screen.getByText(/Owner/)).toBeInTheDocument()
    expect(screen.getByText(/3 items/)).toBeInTheDocument()
  })

  it('creates one and shows it without a manual reload', async () => {
    const made: unknown[] = []
    server.use(
      http.post(`${base}/inventories`, async ({ request }) => {
        made.push(await request.json())
        return HttpResponse.json({ ...inventory, id: 'new-id', name: 'Shed' }, { status: 201 })
      }),
      http.get(`${base}/inventories`, () =>
        HttpResponse.json(
          made.length === 0
            ? [inventory]
            : [inventory, { ...inventory, id: 'new-id', name: 'Shed' }],
        ),
      ),
    )
    await renderWithRouter(<IndexPage />)
    await screen.findByText('Kitchen')
    await userEvent.type(screen.getByLabelText(/new inventory/i), 'Shed')
    await userEvent.click(screen.getByRole('button', { name: /create/i }))
    expect(await screen.findByText('Shed')).toBeInTheDocument()
    expect(made[0]).toEqual({ name: 'Shed' })
  })

  it('offers importing beside creating, because both make an inventory', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByRole('heading', { name: 'Import' })).toBeInTheDocument()
    expect(
      screen.getByText(
        'Restore a zip made by Export inventory, from this server or another one. It becomes a new inventory that only you are in.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.getByText('Other members are not brought across; you become the owner.'),
    ).toBeInTheDocument()
  })

  /**
   * Review r2: the list was big underlined teal links with nothing marking where the reader is.
   * Each card is one target with its name in the ink, and the current one carries a checkmark and
   * `aria-current`, as on the apps.
   * Mutation: compare against an id that is never the current one -> no checkmark, no
   * aria-current; put the default underline back -> the stretched link loses `taldro-stretch`.
   */
  it('marks the inventory the reader is in, and makes every card one target', async () => {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([inventory, { ...inventory, id: 'other-id', name: 'Shed' }]),
      ),
    )
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      await renderWithRouter(<IndexPage />)
      const kitchen = await screen.findByRole('link', { name: 'Kitchen' })
      const shed = screen.getByRole('link', { name: 'Shed' })
      expect(kitchen).toHaveAttribute('aria-current', 'true')
      expect(shed).not.toHaveAttribute('aria-current')
      expect(kitchen.closest('li')?.querySelector('svg[data-icon="check"]')).not.toBeNull()
      expect(shed.closest('li')?.querySelector('svg[data-icon="check"]')).toBeNull()
      for (const a of [kitchen, shed]) {
        expect(a).toHaveClass('taldro-stretch')
        expect(a.closest('li')).toHaveClass('taldro-tile')
      }
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })

  /**
   * Review r2, P1-5: native has **Join with a code** and the web did not. The code previews what
   * it opens in the apps' words ("Garage · Can edit"), and Join accepts it and opens the
   * inventory.
   * Mutation: drop the `accept.mutate` call -> nothing is posted and the location stays `/`;
   * render `preview.data.role` raw -> the preview reads "Garage · editor".
   */
  it('joins with a code, previewing what it opens', async () => {
    let accepted: string | null = null
    server.use(
      http.post(`${base}/invites/:code/accept`, ({ params }) => {
        accepted = String(params['code'])
        return HttpResponse.json({ ...inventory, id: 'joined-id', name: 'Garage' })
      }),
    )
    const { router } = await renderWithRouter(<IndexPage />)
    expect(await screen.findByRole('heading', { name: 'Join with a code' })).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Invite code'), INVITE_CODE)
    expect(await screen.findByText('Garage · Can edit')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Join' }))
    await waitFor(() => expect(accepted).toBe(INVITE_CODE))
    await waitFor(() => expect(router.state.location.pathname).toBe('/inv/joined-id'))
  })

  it('says why a code does not open anything', async () => {
    await renderWithRouter(<IndexPage />)
    await userEvent.type(await screen.findByLabelText('Invite code'), 'nope1234')
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.queryByTestId('join.preview')).not.toBeInTheDocument()
  })

  it('offers an empty state rather than a blank page', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText(/no inventories yet/i)).toBeInTheDocument()
  })
})

/** Row S14 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android Inventories screen', () => {
  it('says the role as a word on every card (row S14)', async () => {
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Owner · 3 items')).toBeInTheDocument()
  })

  it('counts one item in the singular (row S14)', async () => {
    server.use(
      http.get(`${base}/inventories`, () =>
        HttpResponse.json([{ ...inventory, role: 'editor', item_count: 1 }]),
      ),
    )
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('Can edit · 1 item')).toBeInTheDocument()
  })

  it('says how to get into somebody else’s when there are none (row S14)', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    await renderWithRouter(<IndexPage />)
    expect(await screen.findByText('No inventories yet')).toBeInTheDocument()
    expect(screen.getByText("Create one, or join someone else's with a code.")).toBeInTheDocument()
  })
})
