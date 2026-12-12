import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary } from '@/api/types'
import { inventory, printer, printJob, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import * as copy from './printCopy'
import { PrintersPage } from './PrintersPage'

function mount(node: ReactNode, inv: InventorySummary = inventory) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: inv, caps: caps(inv.role) }}>
      {node}
    </InventoryContext.Provider>,
  )
}

const agent = {
  id: '55555555-5555-7555-8555-000000000001',
  name: 'werkstatt-pi',
  version: '0.18.0',
  online: true,
  last_seen_at: '2026-09-28T10:00:00Z',
  queues: [
    {
      queue: 'QL700',
      make_model: 'Brother QL-700',
      media: null,
      media_source: null,
      printer_id: printer().id,
    },
    {
      queue: 'Dymo',
      make_model: 'DYMO LabelWriter 450',
      media: null,
      media_source: null,
      printer_id: null,
    },
  ],
}

describe('PrintersPage', () => {
  it('shows the pairing code and the command to run', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/printers/pairings`, () =>
        HttpResponse.json(
          {
            code: 'ABCD2345',
            expires_at: '2026-09-28T10:10:00Z',
            api_url: 'https://api.taldro.com',
          },
          { status: 201 },
        ),
      ),
    )
    await mount(<PrintersPage />)
    // An empty state, as on the apps: the heading, then what would fill it.
    expect(
      await screen.findByRole('heading', { name: copy.PRINTERS_EMPTY_TITLE }),
    ).toBeInTheDocument()
    expect(screen.getByText(copy.PRINTERS_EMPTY_BODY)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: copy.ADD_PRINTER }))
    expect(
      await screen.findByText('taldro-print pair https://api.taldro.com ABCD2345'),
    ).toBeInTheDocument()
    expect(screen.getByText(copy.PAIRING_HELP)).toBeInTheDocument()
  })

  /**
   * Review r2, P3: the web's badges read DEFAULT and ONLINE in capitals (Mantine's `Badge`
   * uppercases by default) where the apps say "Default" and "Online".
   * Mutation: drop `tt="none"` from a badge -> its inline text-transform is not `none`.
   */
  it('writes its badges in title case, as the apps do', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer({ is_default: true, online: true })], [agent])),
      ),
    )
    await mount(<PrintersPage />)
    const badges = [
      await screen.findByText(copy.DEFAULT_BADGE),
      ...(await screen.findAllByText(copy.ONLINE)),
    ]
    expect(badges).toHaveLength(3)
    for (const b of badges) {
      expect(b.closest('.mantine-Badge-root')).toHaveStyle({ textTransform: 'none' })
    }
  })

  it('offers a reported queue and uses it', async () => {
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer()], [agent])),
      ),
      http.post(`${base}/inventories/:inv/printers`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(
          printer({ id: 'x', queue: 'Dymo', name: 'Dymo', is_default: false }),
          { status: 201 },
        )
      }),
    )
    await mount(<PrintersPage />)
    const dymo = await screen.findByTestId('printers.queue.Dymo')
    await userEvent.click(within(dymo).getByRole('button', { name: copy.USE_PRINTER }))
    expect(bodies).toEqual([{ agent_id: agent.id, queue: 'Dymo' }])
    expect(
      within(await screen.findByTestId(`printers.printer.${printer().id}`)).getByText(
        '62 mm continuous, read from the printer',
      ),
    ).toBeInTheDocument()
  })

  it('asks which labels are loaded when nothing says, and says when they are too small', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(
          printersView([printer({ media: null, media_source: null, fits: false })], [agent]),
        ),
      ),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.MEDIA_QUESTION)).toBeInTheDocument()
  })

  it('says when the loaded labels are too small', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(
          printersView(
            [
              printer({
                media: { width_mm: 12, length_mm: null, kind: 'continuous' },
                fits: false,
              }),
            ],
            [agent],
          ),
        ),
      ),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.TOO_SMALL)).toBeInTheDocument()
  })

  it('lists waiting labels with Cancel and Cancel all', async () => {
    const cancelled: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer({ waiting: 1 })], [agent])),
      ),
      http.get(`${base}/inventories/:inv/printers/:id/jobs`, () =>
        HttpResponse.json({ jobs: [printJob({ item_name: 'Drill' })] }),
      ),
      http.delete(`${base}/inventories/:inv/print-jobs/:job`, ({ params }) => {
        cancelled.push(String(params.job))
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.WAITING_JOBS)).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('button', { name: copy.CANCEL }))
    expect(cancelled).toEqual([printJob().id])
    expect(screen.getByRole('button', { name: copy.CANCEL_ALL })).toBeInTheDocument()
  })

  // Mutation (MW3, must-run): `caps.admin` -> `caps.write` in PrintersPage -> the editor sees Add
  // printer and the `toBeNull` fails. The page is the only place these controls exist.
  it('an editor sees the printers but cannot add one', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer()], [agent])),
      ),
    )
    await mount(<PrintersPage />, { ...inventory, role: 'editor' })
    expect(await screen.findByTestId(`printers.printer.${printer().id}`)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: copy.ADD_PRINTER })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.USE_PRINTER })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.REMOVE_AGENT })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.TEST_PRINT })).toBeNull()
  })
})
