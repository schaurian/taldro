import type { FindAnswer, FindCandidate } from '@/api/types'

import { FIND_MAYBE, FIND_NONE_TITLE, FIND_WORDS_NOTE, findNoneBody, findSure } from './copy'

/**
 * What the surface draws, from what the API answered. One pure function, unit-tested without a
 * DOM, so the three states are decided in one place and not spread across a component's JSX.
 *
 * It never recomputes a threshold. `sure` was measured on this server's own model against a
 * real inventory (spec, *The `sure` rule*); a client that second-guessed it would be a second,
 * unmeasured rule, and the two would disagree the first time either moved.
 */
export type FindState =
  | { kind: 'sure'; best: FindCandidate; others: FindCandidate[]; heading: string }
  | { kind: 'maybe'; candidates: FindCandidate[]; heading: string; note: string | null }
  | { kind: 'none'; heading: string; body: string }

export function findState(answer: FindAnswer): FindState {
  const [best, ...others] = answer.candidates
  // The list decides, not the flag: `sure` over an empty list cannot happen, and if it ever
  // does the honest reading is "nothing", never a claim about an item that is not there.
  if (best === undefined) {
    return { kind: 'none', heading: FIND_NONE_TITLE, body: findNoneBody(answer.draft.name) }
  }
  if (answer.sure) {
    return { kind: 'sure', best, others, heading: findSure(best.name) }
  }
  return {
    // The API's order, untouched: best first, and the score that decided it is never drawn.
    // Re-sorting here would be a second ranking over a number the contract calls comparable
    // inside one answer and meaningless between two.
    kind: 'maybe',
    candidates: answer.candidates,
    heading: FIND_MAYBE,
    note: answer.matched === 'words' ? FIND_WORDS_NOTE : null,
  }
}
