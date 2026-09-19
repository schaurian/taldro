import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { IndexPage } from '@/routes/inventories/IndexPage'
import { inventory } from '../../../test/fixtures'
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
