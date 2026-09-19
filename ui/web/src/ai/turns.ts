import type { AskAnswer, AskItem, Thread } from '@/api/types'

/**
 * One line of a conversation, in the one shape the screen draws.
 *
 * The contract gives a turn in two shapes, and this module is the single seam between them.
 * `AskAnswer`, the answer to the question just asked, carries `items: AskItem[]` -- id, name and
 * path, everything a link needs. `ThreadMessage`, a turn read back from the server, carries the
 * SAME `items` shape: `ai_messages` stores ids, because a thread holds references and not
 * copies, and the name and path are hydrated at read time under the caller's own membership.
 *
 * So a reopened conversation draws exactly the links a fresh one draws -- to where things are
 * NOW -- and an item that has since been deleted, trashed, or moved somewhere this caller cannot
 * read is simply absent from the list rather than rendered as a dead uuid. `Conversation` never
 * knows which shape it was given.
 */
export interface Turn {
  /** Stable across re-renders; derived from a sequence the page owns, never from randomness. */
  id: string
  role: 'you' | 'taldro'
  body: string
  /** The items this turn's answer rests on. Always empty for a question. */
  items: AskItem[]
}

/** The question, echoed into the conversation the moment it is sent. */
export function questionTurn(seq: number, question: string): Turn {
  return { id: `q${seq}`, role: 'you', body: question, items: [] }
}

/** The answer to a question asked in this session, with everything it cited. */
export function turnOfAnswer(seq: number, answer: AskAnswer): Turn {
  return { id: `a${seq}`, role: 'taldro', body: answer.answer, items: answer.items }
}

/**
 * A conversation read back from the server.
 *
 * `role` is the API's own word; anything that is not `user` is the machine, which is the safe
 * direction: a turn mislabelled as the person's would put an answer behind the word "You".
 */
export function turnsOfThread(thread: Thread | undefined): Turn[] {
  if (thread === undefined) return []
  return thread.messages.map((m) => ({
    id: m.id,
    role: m.role === 'user' ? ('you' as const) : ('taldro' as const),
    body: m.body,
    items: m.items,
  }))
}
