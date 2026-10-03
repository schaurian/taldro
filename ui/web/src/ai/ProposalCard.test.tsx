import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ProposalCard } from '@/ai/ProposalCard'
import type { ChangeView, ConfirmRequest, ProposalView } from '@/api/types'

import { CHANGE_ID, askItem, drill, inventory, opView, proposalView } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const inv = inventory.id
const drill2 = askItem('a2000000-0000-7000-8000-000000000000', 'Cordless drill', 'Basement')
const router = askItem('e0000000-0000-7000-8000-000000000000', 'Old router', 'Office')

const change = (over: Partial<ChangeView> = {}): ChangeView => ({
  change_id: CHANGE_ID,
  count: 1,
  undo_until: '2099-01-01T00:00:00Z',
  undone_at: null,
  left: [],
  ...over,
})

function render(proposal: ProposalView) {
  return renderWithRouter(<ProposalCard inv={inv} proposal={proposal} />)
}

/** Answers confirm with `answer` and records every body it was sent. */
function onConfirm(answer: (body: ConfirmRequest) => Response) {
  const bodies: ConfirmRequest[] = []
  server.use(
    http.post(`${base}/inventories/:inv/ai/proposals/:id/confirm`, async ({ request }) => {
      const body = (await request.json()) as ConfirmRequest
      bodies.push(body)
      return answer(body)
    }),
  )
  return bodies
}

const doIt = (name: string | RegExp = 'Do it') => screen.getByRole('button', { name })

describe('ProposalCard', () => {
  /**
   * **MUST-RUN mutation MW2.** An op the model could not decide -- two drills -- is not sent until
   * the person picks one, and the button says so by being disabled. Picking is local.
   * Mutation: `canConfirm` ignores unpicked choices -> the button is enabled on first paint and
   * the first assertion fails.
   */
  it('Do it is disabled until the drill is picked', async () => {
    const bodies = onConfirm(() =>
      HttpResponse.json(proposalView({ state: 'confirmed', change: change() })),
    )
    await render(proposalView({ ops: [opView({ items: [], choices: [drill, drill2] })] }))
    expect(await screen.findByText('Move which one? → Attic')).toBeInTheDocument()
    expect(doIt()).toBeDisabled()
    await userEvent.click(screen.getByRole('radio', { name: 'Cordless drill · Basement' }))
    expect(doIt()).toBeEnabled()
    expect(bodies).toHaveLength(0)
    await userEvent.click(doIt())
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ picks: [{ index: 0, item_id: drill2.id }], skip: [] })
  })

  it('says what it proposes, and that nothing has changed yet', async () => {
    await render(proposalView())
    expect(await screen.findByText('AI suggestion — nothing has changed yet')).toBeInTheDocument()
    expect(screen.getByText('Move Cordless drill (Garage › Shelf A) → Attic')).toBeInTheDocument()
    expect(doIt()).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeEnabled()
    expect(doIt()).not.toHaveAttribute('data-danger')
  })

  /** Mutation: drop `op.op === 'trash'` from `isDanger` -> `data-danger` is absent. */
  it('takes the danger style for a trash', async () => {
    await render(proposalView({ ops: [opView({ op: 'trash', items: [router], to: null })] }))
    expect(await screen.findByText('Trash Old router (Office)')).toBeInTheDocument()
    expect(doIt()).toHaveAttribute('data-danger', 'true')
  })

  /**
   * MW3 through the card: the blocked op has no check box and is in the body's `skip`, the
   * unchecked one too.
   */
  it('sends blocked and unchecked ops as skip', async () => {
    const bodies = onConfirm(() =>
      HttpResponse.json(proposalView({ state: 'confirmed', change: change() })),
    )
    await render(
      proposalView({
        ops: [
          opView(),
          opView({ index: 1, op: 'rename', value: 'Drill', blocked: 'not_found' }),
          opView({ index: 2, op: 'trash', items: [router], to: null }),
        ],
      }),
    )
    expect(
      await screen.findByText('No longer here — it is in the trash or gone.'),
    ).toBeInTheDocument()
    expect(screen.getAllByRole('checkbox')).toHaveLength(2)
    await userEvent.click(screen.getByRole('checkbox', { name: 'Trash Old router (Office)' }))
    await userEvent.click(doIt())
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ picks: [], skip: [1, 2] })
  })

  it('turns into Done with Undo, then Undone', async () => {
    onConfirm(() => HttpResponse.json(proposalView({ state: 'confirmed', change: change() })))
    let undos = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, () => {
        undos += 1
        return HttpResponse.json({ undone: [drill.id], left: [] })
      }),
    )
    await render(proposalView())
    await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
    expect(await screen.findByText('Done — 1 change.')).toBeInTheDocument()
    expect(screen.queryByText('AI suggestion — nothing has changed yet')).not.toBeInTheDocument()
    // The item names become the links the answer already uses.
    expect(screen.getByRole('link', { name: 'Cordless drill' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items/${drill.id}`,
    )
    await userEvent.click(screen.getByRole('button', { name: 'Undo' }))
    expect(await screen.findByText('Undone.')).toBeInTheDocument()
    expect(undos).toBe(1)
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
  })

  it('names what an undo left behind', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, () =>
        HttpResponse.json({ undone: [], left: [{ item: drill, reason: 'changed_since' }] }),
      ),
    )
    await render(proposalView({ state: 'confirmed', change: change() }))
    await userEvent.click(await screen.findByRole('button', { name: 'Undo' }))
    expect(await screen.findByText('Undone, except:')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cordless drill — changed since' })).toBeInTheDocument()
  })

  /** Mutation: drop the `undo_until` comparison from `canUndo` -> Undo is still there. */
  it('hides Undo after its day', async () => {
    await render(
      proposalView({ state: 'confirmed', change: change({ undo_until: '2020-01-01T00:00:00Z' }) }),
    )
    expect(await screen.findByText('Done — 1 change.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
  })

  it('draws every ended state with no buttons', async () => {
    for (const [p, line] of [
      [proposalView({ state: 'cancelled' }), 'Cancelled'],
      [proposalView({ state: 'expired' }), 'Expired — ask again'],
      [
        proposalView({
          state: 'confirmed',
          change: change({ undone_at: '2026-10-03T10:00:00Z' }),
        }),
        'Undone.',
      ],
    ] as const) {
      const { unmount } = await render(p)
      expect(await screen.findByText(line)).toBeInTheDocument()
      expect(screen.queryByRole('button')).not.toBeInTheDocument()
      unmount()
    }
  })

  it('cancels', async () => {
    let cancels = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/proposals/:id/cancel`, () => {
        cancels += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await render(proposalView())
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
    expect(await screen.findByText('Cancelled')).toBeInTheDocument()
    expect(cancels).toBe(1)
  })

  /** Stale: the fresh view from `details.proposal` replaces the card, and the person taps again. */
  it('shows what changed when the confirm is stale', async () => {
    const fresh = proposalView({ ops: [opView({ blocked: 'place_gone' })] })
    onConfirm(() =>
      HttpResponse.json(
        {
          error: {
            code: 'proposal_stale',
            message: 'stale',
            details: { proposal: fresh },
            request_id: 'r',
          },
        },
        { status: 409 },
      ),
    )
    await render(proposalView())
    await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
    expect(
      await screen.findByText('Something changed since. Check and tap again.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Attic is no longer here.')).toBeInTheDocument()
  })

  it('reads the proposal again when it is closed', async () => {
    onConfirm(() =>
      HttpResponse.json(
        { error: { code: 'proposal_closed', message: 'closed', details: null, request_id: 'r' } },
        { status: 409 },
      ),
    )
    server.use(
      http.get(`${base}/inventories/:inv/ai/proposals/:id`, () =>
        HttpResponse.json(proposalView({ state: 'expired' })),
      ),
    )
    await render(proposalView())
    await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
    expect(
      await screen.findByText('Expired — ask again This suggestion is closed.'),
    ).toBeInTheDocument()
  })

  it('says a failure in one line and keeps the buttons', async () => {
    onConfirm(() =>
      HttpResponse.json(
        { error: { code: 'internal', message: 'x', details: null, request_id: 'r' } },
        { status: 500 },
      ),
    )
    await render(proposalView())
    await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
    expect(await screen.findByText('Not done. Try again.')).toBeInTheDocument()
    expect(doIt()).toBeEnabled()
  })

  it('lists five of a box’s contents and the rest behind “and k more”', async () => {
    const things = Array.from({ length: 14 }, (_, i) =>
      askItem(`a${i.toString().padStart(7, '0')}-0000-7000-8000-000000000001`, `Thing ${i + 1}`),
    )
    await render(
      proposalView({
        ops: [opView({ op: 'move_contents', contents: things, contents_count: 14 })],
      }),
    )
    expect(await screen.findByText('Thing 5')).toBeInTheDocument()
    expect(screen.queryByText('Thing 6')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'and 9 more' }))
    expect(screen.getByText('Thing 14')).toBeInTheDocument()
    expect(doIt(/Move 14 things/)).toBeEnabled()
  })
})
