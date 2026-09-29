import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { PRINT_AGAIN, labelSent } from '@/routes/printers/printCopy'
import { PrintNote } from '@/routes/printers/PrintNote'
import { clearNote, setNote } from '@/routes/printers/printNotes'
import { printJob } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const INV = '11111111-1111-7111-8111-000000000001'
const ITEM = '22222222-2222-7222-8222-000000000001'

afterEach(() => clearNote(ITEM))

describe('PrintNote', () => {
  it('says the label was sent', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/print-jobs/:job`, () => HttpResponse.json(printJob())),
    )
    setNote(ITEM, { job: printJob().id, printer: 'Werkstatt', sentAt: Date.now() })
    await renderWithRouter(<PrintNote inv={INV} item={ITEM} />)
    expect(await screen.findByText(labelSent('Werkstatt'))).toBeInTheDocument()
  })

  // Mutation (MW6): `onPrintAgain` calls nothing -> no second POST and `toHaveLength(1)` fails.
  it('Print again sends a new job', async () => {
    const posts: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/print-jobs/:job`, () =>
        HttpResponse.json(printJob({ state: 'failed', reason: 'media-empty' })),
      ),
      http.post(`${base}/inventories/:inv/items/:id/print`, ({ params }) => {
        posts.push(params.id)
        return HttpResponse.json({ job: printJob({ id: 'next' }) }, { status: 202 })
      }),
    )
    setNote(ITEM, { job: printJob().id, printer: 'Werkstatt', sentAt: Date.now() })
    await renderWithRouter(<PrintNote inv={INV} item={ITEM} />)
    expect(await screen.findByText('Label not printed: out of labels')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: PRINT_AGAIN }))
    await waitFor(() => expect(posts).toHaveLength(1))
  })
})
