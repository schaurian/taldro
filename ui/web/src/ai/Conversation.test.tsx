import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { Conversation } from '@/ai/Conversation'
import type { Turn } from '@/ai/turns'

import { inventory, proposalView } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

const DRILL = '33333333-3333-7333-8333-333333333333'
const inv = inventory.id

const asked: Turn = { id: 'q1', role: 'you', body: 'where is the drill?', items: [] }
const answered: Turn = {
  id: 'a1',
  role: 'taldro',
  body: 'The cordless drill is in the Garage, on the second shelf.',
  items: [{ id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
}

describe('Conversation', () => {
  /**
   * ONE live region, and it is a `log` -- not a second `status`. This app has exactly one
   * `role="status" aria-live="polite"` region (the toasts) and `role="alert"` for errors, and the
   * design spec's rule is "never more than one of each, so announcements do not interleave".
   * `log` is the ARIA role for a transcript that grows at the end, it is neither of those two,
   * and it is written with an explicit `aria-live` because not every reader honours the implicit
   * one.
   * Mutation: give the region `role="status"` -> `queryByRole('status')` finds it and this fails.
   */
  it('is one polite log, and neither a status nor an alert', async () => {
    await renderWithRouter(
      <Conversation inv={inv} turns={[asked, answered]} pending={false} generic={false} />,
    )
    const log = screen.getByRole('log')
    expect(log).toHaveAttribute('aria-live', 'polite')
    // The app's ONE status region is the toast stack, which every screen mounts, so the
    // assertion is scoped to this component: the conversation must not add a SECOND one.
    expect(within(log).queryByRole('status')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getAllByRole('status')).toHaveLength(1)
  })

  /** Each turn says whose it is, in a word, so a reader hearing the log can tell them apart. */
  it('labels whose turn each one is', async () => {
    await renderWithRouter(
      <Conversation inv={inv} turns={[asked, answered]} pending={false} generic={false} />,
    )
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(screen.getByText('taldro')).toBeInTheDocument()
    expect(screen.getByText('where is the drill?')).toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MW3.** The ONLY links are the items the server put in `items`. The server
   * has already dropped every id the model invented and every id outside this inventory, so an
   * id in `items` is always one the caller may open -- and an id that appears anywhere ELSE, in
   * the answer's own prose, is text and stays text.
   *
   * This is the rule a "helpful" linkifier would break: a regex over the answer that turns every
   * uuid into a link would link ids the server deliberately did not cite, including one a person
   * cannot open, and would turn the chat into an oracle for the existence of other people's
   * items.
   * Mutation: scan `turn.body` for uuids and render each as an `AnchorLink` -> the second
   * `getAllByRole('link')` assertion reads 2.
   */
  it('links only the items the API cited, and renders a bare id as text', async () => {
    const foreign = '99999999-9999-7999-8999-999999999999'
    const sneaky: Turn = {
      ...answered,
      body: `The drill is in the Garage. I also saw ${foreign} nearby.`,
    }
    await renderWithRouter(
      <Conversation inv={inv} turns={[sneaky]} pending={false} generic={false} />,
    )

    const cited = screen.getByRole('group', { name: 'Items this answer is about' })
    const links = within(cited).getAllByRole('link')
    expect(links).toHaveLength(1)
    expect(links[0]).toHaveAttribute('href', `/inv/${inv}/items/${DRILL}`)

    expect(screen.getAllByRole('link')).toHaveLength(1)
    expect(screen.getByText(new RegExp(foreign))).toBeInTheDocument()
  })

  /**
   * A turn the server hydrated to nothing -- every cited item since deleted, trashed, or moved
   * somewhere this caller cannot read -- draws no links at all rather than dead ids. The
   * hydration runs under the caller's own membership, so "absent" is the server's answer and the
   * client invents nothing to fill it.
   * Mutation: render a chip per id with the id as its label -> the `queryByRole('group')` fails.
   */
  it('draws no cited items for a turn that has none', async () => {
    const stored: Turn = { ...answered, items: [] }
    await renderWithRouter(
      <Conversation inv={inv} turns={[stored]} pending={false} generic={false} />,
    )
    expect(
      screen.queryByRole('group', { name: 'Items this answer is about' }),
    ).not.toBeInTheDocument()
    expect(screen.queryByRole('link')).not.toBeInTheDocument()
  })

  /**
   * The answer is TEXT. No markdown renderer (a dependency and an HTML surface for a sentence),
   * no `dangerouslySetInnerHTML` anywhere in this app. Line breaks survive through
   * `white-space: pre-wrap`, which is CSS and not parsing.
   * Mutation: render the body through any HTML-producing path -> the exact-text assertion fails.
   */
  it('renders an answer as characters, never as markup', async () => {
    const nasty: Turn = { ...answered, body: '<script>alert(1)</script> and <b>bold</b>' }
    await renderWithRouter(
      <Conversation inv={inv} turns={[nasty]} pending={false} generic={false} />,
    )
    expect(screen.getByText('<script>alert(1)</script> and <b>bold</b>')).toBeInTheDocument()
    expect(document.querySelector('script')).toBeNull()
    expect(document.querySelector('b')).toBeNull()
  })

  /**
   * The pending line is a TURN INSIDE the log, not a second live region: it is announced by the
   * log that is already there, and it is replaced in place by the answer it becomes.
   * Mutation: render it outside the log, or with `role="status"` -> one of these two fails.
   */
  it('waits inside the log, not in a region of its own', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[asked]} pending generic={false} />)
    const log = screen.getByRole('log')
    expect(within(log).getByText('Looking through this inventory…')).toBeInTheDocument()
    // Scoped, for the reason above: the toast region is the app's one status and is always here.
    expect(within(log).queryByRole('status')).not.toBeInTheDocument()
    expect(screen.getAllByRole('status')).toHaveLength(1)
  })

  /** An empty conversation says what can be asked, rather than showing an empty box. */
  it('says what it can answer when there is nothing in it yet', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[]} pending={false} generic={false} />)
    expect(
      screen.getByText(
        'Ask about anything in this inventory — where something is, what is in a box, how many you have.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * No reserved height: an empty conversation is its one line of help, and the question box sits
   * right under it. A fixed minimum left a ~100 px empty band above the box on desktop.
   * Mutation: put `mih={120}` back on the log -> its inline min-height is set and this fails.
   */
  it('reserves no empty band above the question box', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[]} pending={false} generic={false} />)
    expect(screen.getByRole('log').style.minHeight).toBe('')
  })

  /**
   * "generic model" beside the answer, from the SERVER's capability document, on the servers that
   * are not Anthropic. A word, next to the thing it qualifies, exactly as the account card does.
   * Mutation: hard-code `false` -> this fails on the label being absent.
   */
  it('labels a generic model beside the answer', async () => {
    const plain = await renderWithRouter(
      <Conversation inv={inv} turns={[answered]} pending={false} generic={false} />,
    )
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    plain.unmount()

    await renderWithRouter(<Conversation inv={inv} turns={[answered]} pending={false} generic />)
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })

  /**
   * The chat offers no actions, and this is where that would first leak in: no button of any
   * kind lives inside the conversation. The API refuses "move it to the shelf" in the prompt and
   * its answer schema has no field that could carry an instruction, so a refusal arrives as an
   * ordinary answer -- which is what this renders, with nothing beside it.
   * Mutation: add any action button to a turn -> this fails.
   */
  it('offers nothing to do, only something to read and somewhere to go', async () => {
    const refusal: Turn = {
      ...answered,
      body: 'I can only answer questions about what is in this inventory — I cannot move things.',
      items: [],
    }
    await renderWithRouter(
      <Conversation inv={inv} turns={[refusal]} pending={false} generic={false} />,
    )
    expect(screen.getByText(/I cannot move things/)).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  /**
   * The help line is for an EMPTY conversation only: not once a turn is in it, and not while the
   * first answer is on its way (the "Looking through…" line stands there instead).
   * Mutations (Stryker, Conversation.tsx:60): the condition -> `true`, `turns.length === 0` ->
   * `true`, `&&` -> `||` -> the help line shows beside a turn or the wait, and this fails.
   */
  it('drops the help line once anything is in the log', async () => {
    const help = /Ask about anything in this inventory/
    const withTurn = await renderWithRouter(
      <Conversation inv={inv} turns={[asked]} pending={false} generic={false} />,
    )
    expect(screen.queryByText(help)).not.toBeInTheDocument()
    withTurn.unmount()

    await renderWithRouter(<Conversation inv={inv} turns={[]} pending generic={false} />)
    expect(screen.queryByText(help)).not.toBeInTheDocument()
  })

  /**
   * A question alone is labelled "You", and nothing in it is labelled "taldro"; the "generic
   * model" word belongs to the machine's turns only.
   * Mutations: `turn.role === 'you'` -> `!==` (Conversation.tsx:66) swaps the words; the generic
   * condition -> `true` (:71) labels the person's question as a generic model's.
   */
  it("labels a question as yours, and never as the model's", async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[asked]} pending={false} generic />)
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(screen.queryByText('taldro')).not.toBeInTheDocument()
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
  })

  /**
   * The person's question sits in a bordered bubble; the answer is plain text. Both keep the
   * line breaks they were written with (`pre-wrap`).
   * Mutations (Conversation.tsx:78-87): the role test -> `true`/`false`/`!==`/`''` moves the
   * bubble; either style object -> `{}` or its value -> `''` loses the line breaks.
   */
  it('puts the question in a bubble and keeps line breaks in both turns', async () => {
    await renderWithRouter(
      <Conversation inv={inv} turns={[asked, answered]} pending={false} generic={false} />,
    )
    const question = screen.getByText(asked.body)
    const answer = screen.getByText(answered.body)
    expect(question.closest('.mantine-Paper-root')).not.toBeNull()
    expect(answer.closest('.mantine-Paper-root')).toBeNull()
    expect(question.style.whiteSpace).toBe('pre-wrap')
    expect(answer.style.whiteSpace).toBe('pre-wrap')
  })

  /**
   * A proposal is drawn only on the machine's turn: one on a turn labelled as the person's is
   * not something the person can be asked to confirm.
   * Mutation: `turn.role === 'taldro' && …` -> `true` (Conversation.tsx:107) -> a card with its
   * buttons appears under the question, and this fails.
   */
  it("draws a proposal card only on the machine's turn", async () => {
    const proposal = proposalView()
    const mine = await renderWithRouter(
      <Conversation inv={inv} turns={[{ ...asked, proposal }]} pending={false} generic={false} />,
    )
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    mine.unmount()

    await renderWithRouter(
      <Conversation
        inv={inv}
        turns={[{ ...answered, proposal }]}
        pending={false}
        generic={false}
      />,
    )
    expect((await screen.findAllByRole('button')).length).toBeGreaterThan(0)
  })
})
