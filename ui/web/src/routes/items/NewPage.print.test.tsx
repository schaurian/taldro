import { act, renderHook, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import { NewPage } from '@/routes/items/NewPage'
import { PRINT_SWITCH, notPrinted, reasonWords } from '@/routes/printers/printCopy'
import { clearNote, useNote } from '@/routes/printers/printNotes'
import { writePrintOnSave } from '@/routes/printers/printPrefs'
import { inventory, item, printJob, printer, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const MADE = item(999)

function withPrinter(prints: unknown[]) {
  server.use(
    http.get(`${base}/inventories/:inv/printers`, () =>
      HttpResponse.json(printersView([printer()])),
    ),
    http.post(`${base}/inventories/:inv/items`, () => HttpResponse.json(MADE, { status: 201 })),
    http.post(`${base}/inventories/:inv/items/:id/print`, async ({ request, params }) => {
      prints.push({ id: params.id, body: await request.json() })
      return HttpResponse.json({ job: printJob({ item_id: MADE.id }) }, { status: 202 })
    }),
  )
}

async function mountAndSave() {
  await renderWithRouter(
    <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
      <NewPage />
    </InventoryContext.Provider>,
  )
  await userEvent.type(await screen.findByLabelText(/^name/i), 'Akkuschrauber')
}

/**
 * Lets a print that the save WOULD have posted reach the handler before the test says none did:
 * the POST starts a few microtasks after the toast, so asserting on the toast alone could pass
 * against a form that prints with the switch off.
 */
async function settle() {
  await act(() => new Promise((r) => setTimeout(r, 200)))
}

afterEach(() => window.localStorage.clear())

describe('NewPage and label printers', () => {
  // Mutation (MW1, must-run): `printers.length > 0` -> `true` in PrintSwitch -> the switch shows
  // for an inventory without printers and `toBeNull` fails. The switch is the only print control
  // on the form.
  it('shows no switch when the inventory has no printer', async () => {
    await mountAndSave()
    expect(screen.queryByRole('switch', { name: PRINT_SWITCH })).toBeNull()
  })

  it('prints after the save when the switch is on, which it is by default', async () => {
    const prints: unknown[] = []
    withPrinter(prints)
    await mountAndSave()
    expect(await screen.findByRole('switch', { name: PRINT_SWITCH })).toBeChecked()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    await waitFor(() => expect(prints).toEqual([{ id: MADE.id, body: {} }]))
  })

  // Mutation (MW2, must-run): `if (printOn)` -> `if (true)` in NewPage's onSuccess -> a print is
  // posted with the switch off and `toEqual([])` fails. Nothing else stands between a save and a
  // print.
  it('prints nothing when the switch is off', async () => {
    const prints: unknown[] = []
    withPrinter(prints)
    writePrintOnSave(false)
    await mountAndSave()
    expect(await screen.findByRole('switch', { name: PRINT_SWITCH })).not.toBeChecked()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    await settle()
    expect(prints).toEqual([])
  })

  it('never lets a failed print undo the save', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer()])),
      ),
      http.post(`${base}/inventories/:inv/items`, () => HttpResponse.json(MADE, { status: 201 })),
      http.post(`${base}/inventories/:inv/items/:id/print`, () =>
        HttpResponse.json(
          {
            error: {
              code: 'conflict',
              message: 'm',
              details: { reason: 'label_too_small' },
              request_id: 'r',
            },
          },
          { status: 409 },
        ),
      ),
    )
    await mountAndSave()
    await userEvent.click(await screen.findByRole('button', { name: /create item/i }))
    expect(await screen.findByText(`${MADE.name} created.`)).toBeInTheDocument()
    expect(await screen.findByText(notPrinted(reasonWords('label_too_small')))).toBeInTheDocument()
  })

  // Mutation: `defaultPrinter !== null` -> `true` -> a save with the switch on (the default) but
  // no printer posts a print anyway.
  it('prints nothing when the inventory has no printer', async () => {
    const prints: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/items`, () => HttpResponse.json(MADE, { status: 201 })),
      http.post(`${base}/inventories/:inv/items/:id/print`, ({ params }) => {
        prints.push(params.id)
        return HttpResponse.json({ job: printJob({ item_id: MADE.id }) }, { status: 202 })
      }),
    )
    await mountAndSave()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    await settle()
    expect(prints).toEqual([])
  })

  // Mutations: the print's `.then` -> `() => undefined`; the note -> `{}`. The note is what the
  // item's screen reads to say the label is on its way.
  it('leaves a note on the item naming the job and the printer', async () => {
    clearNote(MADE.id)
    withPrinter([])
    await mountAndSave()
    await userEvent.click(await screen.findByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    const job = printJob({ item_id: MADE.id })
    const note = renderHook(() => useNote(MADE.id))
    await waitFor(() =>
      expect(note.result.current).toMatchObject({
        job: job.id,
        printer: job.printer_name,
        printerId: job.printer_id,
      }),
    )
    expect(typeof note.result.current?.sentAt).toBe('number')
  })
})
