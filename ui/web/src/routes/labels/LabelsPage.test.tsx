import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { ItemDto } from '@/api/types'
import { LabelsPage, makeLabels } from '@/routes/labels/LabelsPage'
import { MAX_LABELS } from '@/routes/labels/layout'

import { inventory, item } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/** `GET /items/{id}` answers an `ItemDetail`, which is the `ItemDto` plus its ancestor path. */
function asDetail(i: ItemDto) {
  return { ...i, path: [] }
}

function inInventory(node: ReactNode) {
  return (
    <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
      {node}
    </InventoryContext.Provider>
  )
}

/** One `tags/generate` answer per item, recording what was asked for. */
function generates(asked: string[], url: string | null = 'https://ui.example') {
  server.use(
    http.post(`${base}/inventories/:inv/items/:id/tags/generate`, ({ params }) => {
      const id = params.id as string
      asked.push(id)
      const tag = `tt-${id
        .replace(/[^a-z2-7]/g, 'a')
        .slice(0, 16)
        .padEnd(16, 'a')}`
      return HttpResponse.json(
        { tag, url: url === null ? null : `${url}/t/${tag}` },
        { status: 201 },
      )
    }),
  )
}

describe('LabelsPage', () => {
  it('prints the logo only when selected, without regenerating the tag', async () => {
    const asked: string[] = []
    generates(asked)
    const only = item(4, { number: '000-004' })
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(asDetail(only))),
    )
    const { container } = await renderWithRouter(inInventory(<LabelsPage items={[only.id]} />))
    await userEvent.click(await screen.findByRole('button', { name: 'Make 1 label' }))
    const toggle = await screen.findByRole('checkbox', { name: 'Show logo' })
    expect(toggle).not.toBeChecked()
    expect(container.querySelector('.taldro-mark-print')).toBeNull()
    await vi.waitFor(() => expect(asked).toEqual([only.id]))
    const qr = container.querySelector('.qr')?.outerHTML
    await userEvent.click(toggle)
    expect(container.querySelector('.taldro-mark-print')).not.toBeNull()
    expect(container.querySelector('.qr')?.outerHTML).toBe(qr)
    expect(asked).toEqual([only.id])
    await userEvent.click(toggle)
    expect(container.querySelector('.taldro-mark-print')).toBeNull()
  })

  it('draws one 25 mm label per id, with its number and its name', async () => {
    const asked: string[] = []
    generates(asked)
    const a = item(1, { number: '000-001' })
    const b = item(2, { number: '000-002' })
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, ({ params }) =>
        HttpResponse.json(asDetail(params.id === a.id ? a : b)),
      ),
    )

    await renderWithRouter(inInventory(<LabelsPage items={[a.id, b.id]} />))
    await userEvent.click(await screen.findByRole('button', { name: 'Make 2 labels' }))

    const boxes = await screen.findAllByTestId(/^label-/)
    expect(boxes).toHaveLength(2)
    for (const box of boxes) {
      expect(box.style.width).toBe('25mm')
      expect(box.style.height).toBe('25mm')
    }
    // One generate per item, and no second round trip for a sheet that has not changed.
    await vi.waitFor(() => expect(asked).toEqual([a.id, b.id]))
    expect(await screen.findByText('000-001')).toBeInTheDocument()
    expect(await screen.findByText(a.name)).toBeInTheDocument()

    // The QR carries the LINK the API composed, which is what a phone camera can open.
    const codes = await screen.findAllByRole('img')
    expect(codes.length).toBeGreaterThanOrEqual(2)
    expect(
      codes.some((c) =>
        (c.getAttribute('aria-label') ?? '').startsWith('https://ui.example/t/tt-'),
      ),
    ).toBe(true)
  })

  it('shows the name alone when the inventory numbers off', async () => {
    generates([])
    const unnumbered = item(3, { number: null })
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(asDetail(unnumbered))),
    )

    await renderWithRouter(inInventory(<LabelsPage items={[unnumbered.id]} />))

    // The box renders before its item query answers; msw 3 answers a tick later than msw 2 did.
    const box = await screen.findByTestId(`label-${unnumbered.id}`)
    await vi.waitFor(() => expect(box).toHaveTextContent(unnumbered.name))
  })

  /**
   * Web audit 2026-12-25, #14: axe's page-has-heading-one failed on `/labels` with nothing picked.
   * Mutation: render the bare `EmptyState` again -> there is no level-one heading.
   */
  it('says there is nothing to print rather than drawing an empty sheet, under an h1', async () => {
    await renderWithRouter(inInventory(<LabelsPage items={[]} />))
    expect(await screen.findByText('Nothing to print')).toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1, name: 'Print labels' })).toBeInTheDocument()
  })

  /**
   * jsdom neither applies a print stylesheet nor computes a millimetre, and vitest hands back an EMPTY
   * module for a `.css` import (`?raw` included), so the `@page` block itself cannot be read here — the
   * pixels are pinned on-device by `LabelPdfTest` instead. What this holds is the two hooks the stylesheet
   * keys on: every label box carries its own 25 mm inline geometry, and the controls are inside the element
   * `@media print` hides.
   */
  it('keeps the sheet in millimetres and the controls out of the print', async () => {
    generates([])
    const only = item(4, { number: '000-004' })
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(asDetail(only))),
    )

    const { container } = await renderWithRouter(inInventory(<LabelsPage items={[only.id]} />))

    const box = await screen.findByTestId(`label-${only.id}`)
    expect(box.style.width).toBe('25mm')
    expect(box.style.height).toBe('25mm')
    await userEvent.click(screen.getByRole('button', { name: 'Make 1 label' }))
    expect(box.closest('.taldro-labels')).not.toBeNull()
    // The controls are inside the element `@media print { .taldro-print-hidden { display: none } }` hides.
    const print = screen.getByRole('button', { name: 'Print' })
    expect(print.closest('.taldro-print-hidden')).not.toBeNull()
    expect(container.querySelectorAll('.taldro-labels')).toHaveLength(1)
  })

  it('mints nothing on opening the link, only when the button is pressed', async () => {
    const asked: string[] = []
    generates(asked)
    const only = item(5, { number: '000-005' })
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(asDetail(only))),
    )

    await renderWithRouter(inInventory(<LabelsPage items={[only.id]} />))

    // The label is drawn — its name has been read — and still no tag has been asked for.
    expect(await screen.findByText('000-005')).toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(asked).toEqual([])
    expect(screen.queryByRole('button', { name: 'Print' })).toBeNull()

    await userEvent.click(screen.getByRole('button', { name: 'Make 1 label' }))
    await vi.waitFor(() => expect(asked).toEqual([only.id]))
    expect(await screen.findByRole('button', { name: 'Print' })).toBeInTheDocument()
  })

  it('refuses more labels than the largest sheet holds, and mints nothing', async () => {
    expect(MAX_LABELS).toBe(88)
    const asked: string[] = []
    generates(asked)
    const ids = Array.from({ length: MAX_LABELS + 1 }, (_, n) => item(n + 1).id)

    await renderWithRouter(inInventory(<LabelsPage items={ids} />))

    expect(await screen.findByText('Too many labels')).toBeInTheDocument()
    expect(screen.getByText(/at most 88 labels, and this link asks for 89/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Make / })).toBeNull()
    expect(asked).toEqual([])
  })

  it('draws a full sheet of 88', async () => {
    const ids = Array.from({ length: MAX_LABELS }, (_, n) => item(n + 1).id)
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, ({ params }) =>
        HttpResponse.json(asDetail(item(Number(String(params.id).slice(-12))))),
      ),
    )
    await renderWithRouter(inInventory(<LabelsPage items={ids} />))
    expect(await screen.findByRole('button', { name: 'Make 88 labels' })).toBeInTheDocument()
  })

  /**
   * Each success used to invalidate the whole inventory, which refetched every item query on the sheet —
   * one per label — per success: 20 labels cost 20 POSTs and 230 item GETs. A success now writes its tag
   * into its own item's cache and nothing else is refetched.
   */
  it('costs one POST and at most one GET per label', async () => {
    const posts: string[] = []
    const gets: string[] = []
    const items = Array.from({ length: 20 }, (_, n) => item(n + 1, { number: `000-${n + 1}` }))
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/tags/generate`, ({ params }) => {
        const id = params.id as string
        posts.push(id)
        const tag = `tt-${'a'.repeat(4)}${id.slice(-12).replace(/\d/g, (d) => 'bcdefghijk'[Number(d)] ?? 'a')}`
        return HttpResponse.json({ tag, url: `https://ui.example/t/${tag}` }, { status: 201 })
      }),
      http.get(`${base}/inventories/:inv/items/:id`, ({ params }) => {
        const id = params.id as string
        gets.push(id)
        const found = items.find((i) => i.id === id)
        return found === undefined
          ? HttpResponse.json({ code: 'not_found', message: 'no' }, { status: 404 })
          : HttpResponse.json(asDetail(found))
      }),
    )

    const { container } = await renderWithRouter(
      inInventory(<LabelsPage items={items.map((i) => i.id)} />),
    )
    await userEvent.click(await screen.findByRole('button', { name: 'Make 20 labels' }))

    await vi.waitFor(() => expect(container.querySelectorAll('.qr')).toHaveLength(20))
    await vi.waitFor(() => expect(posts).toHaveLength(20))
    // Let any refetch a success would have set off land before counting.
    await new Promise((resolve) => setTimeout(resolve, 200))
    expect(posts).toHaveLength(20)
    expect(gets.length).toBeLessThanOrEqual(21)
  })
})

/**
 * The first press says what the page is about, labels, and not what it prints nothing of yet
 * (design review r2: "Create the tag" under a "1 label" title). Mutation: return the old
 * 'Create the tag' / `Create ${n} tags` -> this fails.
 */
describe('makeLabels', () => {
  it('counts labels, one and many', () => {
    expect(makeLabels(1)).toBe('Make 1 label')
    expect(makeLabels(3)).toBe('Make 3 labels')
  })
})
