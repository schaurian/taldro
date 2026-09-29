import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { printJob, printer, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import * as copy from './printCopy'
import { SendToPanel } from './SendToPanel'

const INV = '11111111-1111-7111-8111-000000000001'

describe('SendToPanel', () => {
  it('is not there without a printer', async () => {
    await renderWithRouter(<SendToPanel inv={INV} items={['a']} />)
    expect(screen.queryByRole('button', { name: copy.sendTo('Werkstatt') })).toBeNull()
  })

  // Mutation (MW7): drop `show_name: showName` from the body -> the posted body lacks it and
  // `toEqual` fails.
  it('sends the one-off choices', async () => {
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer()])),
      ),
      http.post(`${base}/inventories/:inv/items/:id/print`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ job: printJob() }, { status: 202 })
      }),
    )
    await renderWithRouter(<SendToPanel inv={INV} items={['a', 'b']} />)
    await userEvent.click(await screen.findByRole('switch', { name: copy.SHOW_NAME }))
    await userEvent.click(screen.getByRole('switch', { name: copy.LARGE }))
    await userEvent.click(screen.getByRole('button', { name: copy.sendTo('Werkstatt') }))
    expect(await screen.findByText(copy.sentCount(2, 'Werkstatt'))).toBeInTheDocument()
    const expected = {
      printer_id: printer().id,
      content: 'qr_and_number',
      show_name: false,
      large: true,
    }
    expect(bodies).toEqual([expected, expected])
  })
})
