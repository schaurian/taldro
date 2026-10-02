import { act, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { envelope, printJob, printer } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import { PrintNote } from './PrintNote'
import { clearNote, setNote } from './printNotes'

const INV = '11111111-1111-7111-8111-000000000001'
const ITEM = 'item-1'

describe('PrintNote', () => {
  /**
   * Parity #6: Print again asks the failed job's printer, and a refused Print again replaces the
   * note in the table's words ("unknown" without a reason), as Android does.
   * Mutation (MW9): drop the `onError` setNote -> the note keeps "out of labels" and the
   * `findByText('Label not printed: unknown')` fails.
   */
  it('a refused Print again says so on the note, on the same printer', async () => {
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/print-jobs/:job`, () =>
        HttpResponse.json(printJob({ state: 'failed', reason: 'media-empty' })),
      ),
      http.post(`${base}/inventories/:inv/items/:id/print`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(envelope('conflict', 'server words'), { status: 409 })
      }),
    )
    act(() => setNote(ITEM, { job: printJob().id, printer: 'Werkstatt', sentAt: Date.now() }))
    await renderWithRouter(<PrintNote inv={INV} item={ITEM} />)
    expect(await screen.findByText('Label not printed: out of labels')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Print again' }))
    expect(await screen.findByText('Label not printed: unknown')).toBeInTheDocument()
    expect(screen.queryByText(/server words/)).toBeNull()
    expect(bodies).toEqual([{ printer_id: printer().id }])
    act(() => clearNote(ITEM))
  })
})
