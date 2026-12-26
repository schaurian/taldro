import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { CsvImport } from '@/routes/inventories/CsvImport'
import * as copy from '@/routes/inventories/csvImportCopy'
import type { CsvImportReport } from '@/routes/inventories/useCsvImport'
import { envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const NEW_INV = '55555555-5555-7555-8555-555555555555'
const HOMEBOX = [
  'HB.name,HB.location,HB.quantity,HB.labels',
  'Cordless Drill,Home / Garage / Shelf 2,1,Tools',
  'AA Batteries,Home / Study,24,',
].join('\n')

function report(over: Partial<CsvImportReport> = {}): CsvImportReport {
  return {
    dry_run: true,
    format: 'homebox',
    columns: [
      { header: 'HB.name', target: 'name' },
      { header: 'HB.location', target: 'location' },
      { header: 'HB.quantity', target: 'quantity' },
      { header: 'HB.labels', target: 'labels' },
    ],
    rows: 2,
    items: 2,
    containers: 4,
    skipped: 0,
    errors_total: 0,
    errors: [],
    preview: [
      {
        row: 2,
        name: 'Cordless Drill',
        location: ['Home', 'Garage', 'Shelf 2'],
        inside: null,
        quantity: 1,
        number: null,
      },
      {
        row: 3,
        name: 'AA Batteries',
        location: ['Home', 'Study'],
        inside: null,
        quantity: 24,
        number: null,
      },
    ],
    inventory: null,
    ...over,
  }
}

interface Sent {
  query: URLSearchParams
  type: string | null
  body: string
}

/** The API, recording every request: a dry run answers `dry`, an import answers 201. */
function fakeApi(dry: () => CsvImportReport = () => report()) {
  const sent: Sent[] = []
  server.use(
    http.get(`${base}/inventories`, () => HttpResponse.json([inventory])),
    http.post(`${base}/inventories/import/csv`, async ({ request }) => {
      const url = new URL(request.url)
      sent.push({
        query: url.searchParams,
        type: request.headers.get('content-type'),
        body: await request.text(),
      })
      if (url.searchParams.get('dry_run') === 'true') return HttpResponse.json(dry())
      const r = dry()
      return HttpResponse.json(
        { ...r, dry_run: false, inventory: { ...inventory, id: NEW_INV, name: 'Homebox' } },
        { status: 201 },
      )
    }),
  )
  return sent
}

/** A `File` in Node's realm, so its bytes reach the handler (see `nodeFile` in exportFixture). */
async function csvFile(text: string, name: string): Promise<File> {
  const nodeBuffer = 'node:buffer'
  const { File: NodeFile } = (await import(/* @vite-ignore */ nodeBuffer)) as unknown as {
    File: typeof File
  }
  return new NodeFile([text], name, { type: 'text/csv' })
}

async function choose(text = HOMEBOX, name = 'homebox-export.csv') {
  await userEvent.upload(await screen.findByLabelText(copy.PICK), await csvFile(text, name))
}

describe('CsvImport', () => {
  /**
   * MUST-RUN (data). Preview is a dry run and Import is not; both send the file as text/csv.
   * Mutation: drop `dry_run: dryRun` from `query()` -> the first request carries no dry_run and
   * the first assertion on `sent[0]` fails (and the preview would have imported).
   */
  it('previews a Homebox export, then imports it and opens the new inventory', async () => {
    const sent = fakeApi()
    const { router } = await renderWithRouter(<CsvImport />)
    await choose()
    expect(screen.getByLabelText(copy.NAME)).toHaveValue('homebox-export')

    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW }))
    expect(await screen.findByText(copy.summary('homebox', 2, 4))).toBeInTheDocument()
    expect(sent).toHaveLength(1)
    expect(sent[0]?.query.get('dry_run')).toBe('true')
    expect(sent[0]?.query.get('currency')).toBe('EUR')
    expect(sent[0]?.query.get('name')).toBe('homebox-export')
    expect(sent[0]?.type).toBe('text/csv')
    expect(sent[0]?.body).toBe(HOMEBOX)
    const table = screen.getByRole('table', { name: 'Preview' })
    expect(within(table).getByText('Home › Garage › Shelf 2')).toBeInTheDocument()
    expect(within(table).getByText('24')).toBeInTheDocument()
    expect(screen.queryByRole('combobox')).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: copy.importAction(2) }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${NEW_INV}`))
    expect(sent).toHaveLength(2)
    expect(sent[1]?.query.get('dry_run')).toBe('false')
    expect(sent[1]?.query.get('skip_invalid')).toBeNull()
  })

  /**
   * What is imported is what was last previewed. Mutation: drop `!stale` from `canImport` ->
   * Import stays enabled after the name changes.
   */
  it('waits for a fresh preview after a setting changes', async () => {
    fakeApi()
    await renderWithRouter(<CsvImport />)
    await choose()
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW }))
    const action = await screen.findByRole('button', { name: copy.importAction(2) })
    expect(action).toBeEnabled()
    await userEvent.type(screen.getByLabelText(copy.NAME), ' 2')
    expect(action).toBeDisabled()
    expect(screen.getByText(copy.STALE)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW_AGAIN }))
    await waitFor(() => expect(action).toBeEnabled())
  })

  /**
   * MUST-RUN (data). Rows with problems block the import until the person chooses to skip them,
   * and only then does the request say so. Mutation: drop `(report.errors_total === 0 || skip)`
   * from `canImport` -> Import is enabled with problems on screen.
   */
  it('lists row problems and imports only after skipping them', async () => {
    const withErrors = () =>
      report({
        items: 1,
        skipped: 1,
        errors_total: 1,
        errors: [{ row: 3, column: 'HB.quantity', message: 'must be a whole number' }],
      })
    const sent = fakeApi(withErrors)
    await renderWithRouter(<CsvImport />)
    await choose()
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW }))
    const list = await screen.findByRole('list', { name: 'Rows with problems' })
    expect(
      within(list).getByText(copy.rowProblem(3, 'HB.quantity', 'must be a whole number')),
    ).toBeInTheDocument()
    const action = screen.getByRole('button', { name: copy.importAction(1) })
    expect(action).toBeDisabled()
    await userEvent.click(screen.getByLabelText(copy.SKIP))
    expect(action).toBeEnabled()
    await userEvent.click(action)
    await waitFor(() => expect(sent).toHaveLength(2))
    expect(sent[1]?.query.get('skip_invalid')).toBe('true')
  })

  /**
   * A plain spreadsheet's columns can be re-pointed, and the choice travels as `columns`.
   * Mutation: drop `if (targets !== null) q.columns = ...` -> the second preview carries no
   * columns.
   */
  it('sends the chosen column targets for a generic spreadsheet', async () => {
    const generic = () =>
      report({
        format: 'generic',
        columns: [
          { header: 'Item', target: 'name' },
          { header: 'NFC', target: 'property' },
        ],
        containers: 0,
      })
    const sent = fakeApi(generic)
    await renderWithRouter(<CsvImport />)
    await choose('Item,NFC\nLamp,04a1\n', 'things.csv')
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW }))
    const nfc = await screen.findByRole('combobox', { name: 'NFC' })
    await userEvent.selectOptions(nfc, 'tags')
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW_AGAIN }))
    await waitFor(() => expect(sent).toHaveLength(2))
    expect(sent[0]?.query.get('columns')).toBeNull()
    expect(sent[1]?.query.get('columns')).toBe('name,tags')
  })

  it('says why a file was refused', async () => {
    server.use(
      http.post(`${base}/inventories/import/csv`, () =>
        HttpResponse.json(
          envelope('forbidden', 'too many', { reason: 'plan_item_limit', limit: 3, items: 9 }),
          { status: 403 },
        ),
      ),
    )
    await renderWithRouter(<CsvImport />)
    await choose()
    await userEvent.click(screen.getByRole('button', { name: copy.PREVIEW }))
    expect(await screen.findByRole('alert')).toHaveTextContent(copy.TOO_MANY)
  })
})
