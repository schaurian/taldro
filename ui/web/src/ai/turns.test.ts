import { describe, expect, it } from 'vitest'

import { questionTurn, turnOfAnswer, turnsOfThread } from '@/ai/turns'
import type { AskAnswer, Thread } from '@/api/types'

import { proposalView } from '../../test/fixtures'

const DRILL = '33333333-3333-7333-8333-333333333333'
const CITED = [{ id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }]

const answer: AskAnswer = {
  thread_id: '44444444-4444-7444-8444-444444444444',
  answer: 'The cordless drill is in the Garage, on the second shelf.',
  items: CITED,
}

const stored: Thread = {
  id: answer.thread_id,
  title: 'where is the drill?',
  created_at: '2026-09-18T09:00:00Z',
  updated_at: '2026-09-18T09:00:05Z',
  messages: [
    {
      id: 'm1',
      role: 'user',
      body: 'where is the drill?',
      items: [],
      created_at: '2026-09-18T09:00:00Z',
    },
    {
      id: 'm2',
      role: 'assistant',
      body: 'The cordless drill is in the Garage, on the second shelf.',
      items: CITED,
      created_at: '2026-09-18T09:00:05Z',
    },
  ],
}

describe('turns', () => {
  /**
   * The turn made in this session carries everything a link needs, because `AskAnswer.items` is
   * `AskItem[]` -- id, name and path.
   * Mutation: return `items: []` from `turnOfAnswer` -> the `items` assertion fails.
   */
  it('gives an answer made here its cited items', () => {
    const t = turnOfAnswer(1, answer)
    expect(t.role).toBe('taldro')
    expect(t.body).toBe(answer.answer)
    expect(t.items).toEqual(answer.items)
    expect(t.id).not.toBe(questionTurn(1, 'x').id)
  })

  /**
   * A turn READ BACK carries the same `items` a fresh answer does: the API stores ids and
   * hydrates the name and path at read time, under the caller's own membership. So a reopened
   * conversation draws the same links a new one draws -- to where things are NOW -- and this
   * adapter is a straight map rather than the id-dropping it would have had to be against a
   * contract that returned bare ids.
   * Mutation: return `items: []` from `turnsOfThread` -> the `items` assertion on the stored
   * answer fails, and a reopened conversation silently loses every link.
   */
  it('gives a stored answer the items the server hydrated for it', () => {
    const turns = turnsOfThread(stored)
    expect(turns).toHaveLength(2)
    expect(turns[0]).toMatchObject({ role: 'you', body: 'where is the drill?', items: [] })
    expect(turns[1]?.role).toBe('taldro')
    expect(turns[1]?.body).toBe('The cordless drill is in the Garage, on the second shelf.')
    expect(turns[1]?.items).toEqual(CITED)
  })

  /**
   * An item deleted, trashed or moved out of reach since the conversation is simply absent from
   * the hydrated list -- the API cannot reach across an inventory or past a membership. The
   * client draws what it is given and invents nothing.
   */
  it('draws no link for a turn the server hydrated to nothing', () => {
    const gone: Thread = {
      ...stored,
      messages: [{ ...stored.messages[1]!, items: [] }],
    }
    expect(turnsOfThread(gone)[0]?.items).toEqual([])
  })

  /** Nothing loaded is an empty conversation, not a crash and not a spinner's worth of turns. */
  it('reads an absent thread as no turns', () => {
    expect(turnsOfThread(undefined)).toEqual([])
  })

  /**
   * Ids are derived from a sequence the page owns, not from `Math.random` or `crypto`: two turns
   * of the same question in the same conversation must have stable keys across a re-render.
   * Mutation: return the same `id` for both roles -> this fails.
   */
  it('keys a question and an answer apart', () => {
    expect(questionTurn(2, 'a').id).not.toBe(turnOfAnswer(2, answer).id)
    expect(questionTurn(2, 'a').id).toBe(questionTurn(2, 'b').id)
  })
})

describe('turns with a proposal (#460)', () => {
  const proposal = proposalView()

  /** Mutation: drop `answer.proposal` from `turnOfAnswer` -> the first assertion fails. */
  it('carries the proposal from both shapes', () => {
    expect(turnOfAnswer(1, { ...answer, proposal }).proposal).toEqual(proposal)
    const read = turnsOfThread({
      ...stored,
      messages: stored.messages.map((m) => (m.role === 'user' ? m : { ...m, proposal })),
    })
    expect(read[1]?.proposal).toEqual(proposal)
  })

  it('has none when there is none', () => {
    expect(turnOfAnswer(1, { ...answer, proposal: null }).proposal).toBeUndefined()
    expect('proposal' in (turnsOfThread(stored)[1] ?? {})).toBe(false)
  })
})
