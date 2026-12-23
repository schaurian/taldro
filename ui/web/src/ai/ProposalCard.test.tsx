import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { ProposalCard } from '@/ai/ProposalCard'
import type { ChangeView, ConfirmRequest, ProposalView } from '@/api/types'

import {
  CHANGE_ID,
  askItem,
  attic,
  drill,
  inventory,
  opView,
  proposalView,
} from '../../test/fixtures'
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

  /** The nightly Stryker survivors of #196 in this file. */
  describe('the rest of the card', () => {
    afterEach(() => {
      vi.useRealTimers()
    })

    const card = () => screen.getByTestId('proposal-card')
    // The first button is Do it, whatever its label says about the ops.
    const primary = () => screen.getAllByRole('button')[0] as HTMLElement
    const fail = (status: number, code: string, details: unknown = null) =>
      HttpResponse.json({ error: { code, message: 'x', details, request_id: 'r' } }, { status })
    const hang = async () => {
      await delay('infinite')
      return HttpResponse.json(null)
    }

    /**
     * Mutations: the `tag_taken` or `place_gone` arm of `leftLine` -> `case '':`; the left link's
     * `params` -> `{}`.
     */
    it('names every reason an undo can leave something behind, and links it', async () => {
      server.use(
        http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, () =>
          HttpResponse.json({
            undone: [],
            left: [
              { item: drill, reason: 'tag_taken' },
              { item: router, reason: 'place_gone' },
            ],
          }),
        ),
      )
      await render(proposalView({ state: 'confirmed', change: change() }))
      await userEvent.click(await screen.findByRole('button', { name: 'Undo' }))
      expect(
        await screen.findByRole('link', {
          name: 'Cordless drill — its tag is on another item now',
        }),
      ).toHaveAttribute('href', `/inv/${inv}/items/${drill.id}`)
      expect(
        screen.getByRole('link', { name: 'Old router — its old place is gone' }),
      ).toBeInTheDocument()
    })

    /**
     * Mutations: each conjunct of `isProposalView` -> `true`, or `&&` -> `||`; `?.['proposal']`
     * -> `['proposal']`; `isProposalView(fresh)` -> `true` -> a stale answer without a usable
     * view throws or draws nonsense instead of saying the tap did not work.
     */
    it.each([
      ['no details', null],
      ['a string', { proposal: 'gone' }],
      ['null', { proposal: null }],
      ['no ops', { proposal: { id: 'p', state: 'proposed' } }],
      ['no state', { proposal: { id: 'p', ops: [] } }],
      ['no id', { proposal: { ops: [], state: 'proposed' } }],
    ])('says a stale answer with %s in it did not work', async (_, details) => {
      onConfirm(() => fail(409, 'proposal_stale', details))
      await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
      expect(await screen.findByText('Not done. Try again.')).toBeInTheDocument()
      expect(screen.getByText('Move Cordless drill (Garage › Shelf A) → Attic')).toBeInTheDocument()
    })

    /** Mutation: `e.code === 'proposal_stale'` -> `true` -> any failure with a view replaces the card. */
    it('takes a fresh view only from a stale answer', async () => {
      onConfirm(() => fail(500, 'internal', { proposal: proposalView({ state: 'expired' }) }))
      await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
      expect(await screen.findByText('Not done. Try again.')).toBeInTheDocument()
      expect(screen.queryByText(/Expired/)).not.toBeInTheDocument()
    })

    /**
     * Mutations: `busy = confirming.isPending || cancelling.isPending || undoing.isPending` ->
     * `false` in either place, or either `||` -> `&&` -> a second tap while the first is on its
     * way.
     */
    it('takes no second tap while one is on its way', async () => {
      server.use(
        http.post(`${base}/inventories/:inv/ai/proposals/:id/confirm`, hang),
        http.post(`${base}/inventories/:inv/ai/proposals/:id/cancel`, hang),
        http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, hang),
      )
      const first = await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Do it' }))
      await waitFor(() => expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled())
      expect(doIt()).toBeDisabled()
      first.unmount()

      const second = await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
      await waitFor(() => expect(doIt()).toBeDisabled())
      second.unmount()

      await render(proposalView({ state: 'confirmed', change: change() }))
      await userEvent.click(await screen.findByRole('button', { name: 'Undo' }))
      await waitFor(() => expect(screen.getByRole('button', { name: /Undo/ })).toBeDisabled())
    })

    /** Mutation: `now < Date.parse(undo_until)` -> `<=` -> Undo offered at the very instant it ends. */
    it('offers no Undo at the instant it runs out', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2099-01-01T00:00:00Z'))
      await render(proposalView({ state: 'confirmed', change: change() }))
      expect(await screen.findByText('Done — 1 change.')).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Undo' })).not.toBeInTheDocument()
    })

    /**
     * Mutations: `outcome.current?.focus()` -> `() => undefined`; `tabIndex={-1}` -> `+1`;
     * the `.filter` of the line, or its `s !== null` -> `true` -> "Cancelled " with a space.
     */
    it('puts the focus on the outcome line, which says only the outcome', async () => {
      server.use(
        http.post(
          `${base}/inventories/:inv/ai/proposals/:id/cancel`,
          () => new HttpResponse(null, { status: 204 }),
        ),
      )
      await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
      const line = await screen.findByText('Cancelled')
      expect(line.textContent).toBe('Cancelled')
      expect(line).toHaveAttribute('tabindex', '-1')
      await waitFor(() => expect(line).toHaveFocus())
    })

    /**
     * Mutations: `setNotice(null)` at the start of Do it, Cancel or Undo dropped -> the last
     * failure is still said while the next tap is on its way; either `onError` -> `() =>
     * undefined` -> a failed Cancel or Undo says nothing.
     */
    it('says each failure, and forgets it at the next tap', async () => {
      let answer: () => Response | Promise<Response> = () => fail(500, 'internal')
      let release: () => void = () => undefined
      const gated = () => () =>
        new Promise<void>((r) => {
          release = r
        }).then(() => fail(500, 'internal'))
      server.use(
        http.post(`${base}/inventories/:inv/ai/proposals/:id/confirm`, () => answer()),
        http.post(`${base}/inventories/:inv/ai/proposals/:id/cancel`, () => answer()),
        http.post(`${base}/inventories/:inv/ai/changes/:change/undo`, () => answer()),
      )
      // On a done card the line reads "Done — 1 change. Not done. Try again.", so by pattern.
      const failed = () => screen.findByText(/Not done\. Try again\./)
      const gone = () =>
        waitFor(() => expect(screen.queryByText(/Not done\. Try again\./)).not.toBeInTheDocument())

      const first = await render(proposalView())
      await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
      await failed()
      answer = gated()
      await userEvent.click(doIt())
      await gone()
      release()
      await failed()
      await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
      await gone()
      release()
      first.unmount()

      answer = () => fail(500, 'internal')
      await render(proposalView({ state: 'confirmed', change: change() }))
      await userEvent.click(await screen.findByRole('button', { name: 'Undo' }))
      await failed()
      answer = gated()
      await userEvent.click(screen.getByRole('button', { name: 'Undo' }))
      await gone()
      release()
    })

    /** Mutation: `if (on) next.delete(index)` -> `false` -> a box ticked again stays skipped. */
    it('sends an op that was unticked and ticked again', async () => {
      const bodies = onConfirm(() =>
        HttpResponse.json(proposalView({ state: 'confirmed', change: change() })),
      )
      await render(
        proposalView({
          ops: [opView(), opView({ index: 1, op: 'trash', items: [router], to: null })],
        }),
      )
      const box = await screen.findByRole('checkbox', { name: 'Trash Old router (Office)' })
      await userEvent.click(box)
      await userEvent.click(box)
      await userEvent.click(primary())
      await waitFor(() => expect(bodies).toHaveLength(1))
      expect(bodies[0]).toEqual({ picks: [], skip: [] })
    })

    /**
     * Mutations: `(change.undone_at ?? null) !== null` -> `true` -> what an undo would leave is
     * listed before anybody undid anything; `left.length > 0` -> `true` or `>= 0` -> an empty
     * list after an undo that left nothing.
     */
    it('lists what an undo left only after an undo, and only when it left something', async () => {
      const first = await render(
        proposalView({
          state: 'confirmed',
          change: change({ left: [{ item: drill, reason: 'changed_since' }] }),
        }),
      )
      await screen.findByText('Done — 1 change.')
      expect(screen.queryByRole('link', { name: /changed since/ })).not.toBeInTheDocument()
      first.unmount()

      await render(
        proposalView({ state: 'confirmed', change: change({ undone_at: '2026-10-03T10:00:00Z' }) }),
      )
      await screen.findByText('Undone.')
      expect(card().querySelector('ul')).toBeNull()
    })

    /** Mutation: `op.index === line.index` -> `true` -> every line links the first op's items. */
    it('links each done line to its own items', async () => {
      await render(
        proposalView({
          state: 'confirmed',
          change: change(),
          ops: [opView(), opView({ index: 1, op: 'trash', items: [router], to: null })],
        }),
      )
      expect(await screen.findByRole('link', { name: 'Old router' })).toBeInTheDocument()
      expect(screen.getAllByRole('link', { name: 'Cordless drill' })).toHaveLength(1)
    })

    /**
     * Mutations: `several = view.ops.length > 1` -> `true` or `>= 1`, or `proposed && several`
     * -> `true` -> a lone op, or a done one, gets a box to untick; `!proposed` -> `true` in the
     * item links -> names are links before anything was done; `shown.length > 0` -> `true` or
     * `>= 0` -> an empty contents list.
     */
    it('draws a lone proposed op as a plain line with no box, links or list', async () => {
      await render(proposalView())
      await screen.findByText('Move Cordless drill (Garage › Shelf A) → Attic')
      expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
      expect(screen.queryByRole('link')).not.toBeInTheDocument()
      expect(card().querySelector('ul')).toBeNull()
    })

    it('draws no boxes on a card that is done', async () => {
      await render(
        proposalView({
          state: 'confirmed',
          change: change(),
          ops: [opView(), opView({ index: 1, op: 'trash', items: [router], to: null })],
        }),
      )
      await screen.findByText('Done — 1 change.')
      expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
    })

    /**
     * Mutations: `items.length > 0` -> `true` or `>= 0` in the done links -> an empty row of links
     * under a line whose op names no item.
     */
    it('draws no empty row of links under a done line without items', async () => {
      await render(
        proposalView({
          state: 'confirmed',
          change: change(),
          ops: [opView({ op: 'add_tag', items: [], value: 'A1', to: null })],
        }),
      )
      await screen.findByText('Done — 1 change.')
      const groups = [...card().querySelectorAll('.mantine-Group-root')]
      expect(groups.filter((g) => g.childElementCount === 0)).toEqual([])
    })

    /**
     * Mutations: the danger props -> `{}` or `color: ''` -> a trash looks like any other tap;
     * `data-blocked={blocked ? 'true' : ...}` -> `''`; `blocked ? { c: 'dimmed' } : {}` -> `{}`
     * or `''`.
     */
    it('marks a trash and a blocked op where it can be seen', async () => {
      await render(
        proposalView({
          ops: [
            opView({ op: 'trash', items: [router], to: null }),
            opView({ index: 1, op: 'rename', value: 'Drill', blocked: 'not_found' }),
          ],
        }),
      )
      const button = primary()
      await waitFor(() => expect(button).toHaveAttribute('data-danger', 'true'))
      expect(button.querySelector('[data-icon="trash-2"]')).not.toBeNull()
      expect(button.getAttribute('style') ?? '').toContain('danger')
      const blocked = screen.getByText('No longer here — it is in the trash or gone.').parentElement
      expect(blocked).toHaveAttribute('data-blocked', 'true')
      const text = blocked?.firstElementChild as HTMLElement
      expect(text.getAttribute('style') ?? '').toContain('dimmed')
    })

    /**
     * Mutations: `line.note === undefined ? null :` -> `false`, `true` or `!==` -> the note is
     * missing, or an empty line stands in for one.
     */
    it('says a note when the op has one, and draws no line when it has none', async () => {
      const first = await render(
        proposalView({
          ops: [opView({ op: 'add_tag', value: 'A1', to: null, yields_from: router })],
        }),
      )
      expect(
        await screen.findByText("'A1' moves from Old router, which is in the trash."),
      ).toBeInTheDocument()
      first.unmount()

      await render(proposalView())
      await screen.findByText('Move Cordless drill (Garage › Shelf A) → Attic')
      for (const p of card().querySelectorAll('p')) {
        if (p.getAttribute('aria-live') === null) expect(p.textContent).not.toBe('')
      }
    })

    /**
     * Mutations: `proposed && !blocked && choices.length > 0` -> any half `true`, `||`, or
     * `>= 0`; the same for `toChoices`, plus `!blocked` -> `blocked`; `picked.toId ?? null` ->
     * `&& null`; the `toId` pick -> `() => undefined` or `''` -> chips where nothing can be
     * picked, none where something must be, or a pick of the destination that is not sent.
     */
    it('offers chips only on an open, unblocked op that has to be decided', async () => {
      const bodies = onConfirm(() =>
        HttpResponse.json(proposalView({ state: 'confirmed', change: change() })),
      )
      const first = await render(
        proposalView({ ops: [opView({ to: null, to_choices: [attic, drill2] })] }),
      )
      expect(await screen.findAllByRole('radiogroup')).toHaveLength(1)
      await userEvent.click(screen.getByRole('radio', { name: 'Cordless drill · Basement' }))
      expect(screen.getByRole('radio', { name: 'Cordless drill · Basement' })).toBeChecked()
      await userEvent.click(primary())
      await waitFor(() => expect(bodies).toHaveLength(1))
      expect(bodies[0]).toEqual({ picks: [{ index: 0, to_id: drill2.id }], skip: [] })
      first.unmount()

      for (const p of [
        proposalView({ ops: [opView({ blocked: 'not_found', choices: [drill, drill2] })] }),
        proposalView({ ops: [opView({ blocked: 'not_found', to_choices: [attic, drill2] })] }),
        proposalView({
          state: 'expired',
          ops: [opView({ choices: [drill, drill2], to_choices: [attic, drill2] })],
        }),
        proposalView(),
      ]) {
        const { unmount } = await render(p)
        await screen.findByTestId('proposal-card')
        expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument()
        unmount()
      }
    })

    /** Mutation: `picked.itemId ?? null` -> `&& null` -> the picked chip never shows as picked. */
    it('shows the picked chip as picked', async () => {
      await render(proposalView({ ops: [opView({ items: [], choices: [drill, drill2] })] }))
      const chip = await screen.findByRole('radio', { name: 'Cordless drill · Basement' })
      await userEvent.click(chip)
      expect(chip).toBeChecked()
    })
  })
})
