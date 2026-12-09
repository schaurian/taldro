import { describe, expect, it } from 'vitest'

import {
  AI_SPENDING_CONTROLS,
  AI_FREE_ENDPOINTS,
  AI_SPENDING_ENDPOINTS,
  ALLOWANCE_USED,
  ASK_ACTION_COPY,
  ASK_FAILED,
  ASK_HEADING,
  ASK_CONTROLS,
  ASK_NAV,
  ASK_SEND,
  AUTO_DRAFT_LABEL,
  DRAFT_ACTION,
  DRAFT_FAILED,
  EMAIL_UNVERIFIED,
  FIND_AGAIN,
  FIND_CREATE,
  FIND_FAILED,
  FIND_HINT,
  FIND_LIST_LABEL,
  FIND_MAYBE,
  FIND_NONE_TITLE,
  FIND_NOT_IT,
  FIND_OPTION,
  FIND_TITLE,
  FIND_WORDS_NOTE,
  FIND_WORKING,
  MEANING_HEADING,
  MEANING_MARK,
  NO_COUNTER,
  THREAD_PRIVACY,
  threadPrivacy,
  aiActionsLeft,
  aiCounter,
  askFailureLine,
  failureLine,
  findFailureLine,
  findNoneBody,
  findSure,
  privacyCopy,
  threadWhen,
} from '@/ai/copy'
import { ApiError } from '@/api/errors'
import type { MyAi } from '@/api/types'
import {
  AI_LAPSED,
  AI_LAPSED_ACCOUNT,
  AI_NOT_INCLUDED,
  AI_NOT_INCLUDED_ACCOUNT,
  AI_SEATS_TAKEN,
} from '@/plan/copy'

import { allowance, myAi } from '../../test/fixtures'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

describe('aiActionsLeft', () => {
  /**
   * The counter counts ACTIONS, not drafts, because one question is one AI action against the
   * same lifetime allowance a draft spends and `GET /me/ai` counts down by one for either. A
   * person who has just asked something and watched "free AI drafts" drop has been told a
   * falsehood. The singular is a separate sentence, not a suffix rule, and Android ships both.
   * Mutation: return `${n} AI actions left` for every n -> the `1` assertion fails.
   */
  it('has a sentence for one and a sentence for the rest', () => {
    expect(aiActionsLeft(1)).toBe('1 AI action left')
    expect(aiActionsLeft(0)).toBe('0 AI actions left')
    expect(aiActionsLeft(12)).toBe('12 AI actions left')
  })

  /** The old wording is gone, not aliased: two names for one sentence is how two clients drift. */
  it('says nothing about drafts', () => {
    expect(aiActionsLeft(3)).not.toContain('draft')
  })
})

describe('the two answerable refusals', () => {
  /**
   * Both sentences now cover drafting AND asking, because one allowance covers both and one
   * confirmed address unlocks both. "Your free AI drafts are used up." beside a question box
   * would be a sentence about the wrong thing.
   * Mutation: restore either old string -> the matching assertion fails.
   */
  it('are about AI, not about drafts', () => {
    expect(ALLOWANCE_USED).toBe('Your AI actions are used up.')
    expect(EMAIL_UNVERIFIED).toBe('Confirm your email address to use AI.')
  })
})

describe('privacyCopy', () => {
  /**
   * The paragraph, word for word. An operator pointing the server at their own Ollama must not
   * read "Provider: Anthropic", and neither form may claim the provider stores nothing.
   * Mutation: drop the `generic` branch -> the second assertion fails.
   * Mutation: restore "Nothing is stored there." -> the first assertion fails.
   */
  it('names the provider the server is actually configured with', () => {
    expect(privacyCopy(false)).toBe(
      'Photos, receipts and questions are sent to Anthropic to draft items, read receipts and answer questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic.',
    )
    expect(privacyCopy(true)).toBe(
      'Photos, receipts and questions are sent to your own AI endpoint to draft items, read receipts and answer questions. What it keeps depends on that endpoint. Provider: your own endpoint.',
    )
  })
})

describe('failureLine', () => {
  /**
   * Three sentences and no more. Two of them are actionable -- there is something the person
   * can do -- and everything else is one line that does not make them read a status code.
   * Mutation: return DRAFT_FAILED unconditionally -> both `403` assertions fail.
   */
  it('tells the two answerable refusals apart from every other failure', () => {
    expect(failureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)
    expect(failureLine(forbidden('email_unverified'))).toBe(EMAIL_UNVERIFIED)

    for (const e of [
      new ApiError({
        status: 502,
        code: 'bad_gateway',
        message: 'x',
        detail: { reason: 'ai_provider' },
      }),
      new ApiError({
        status: 503,
        code: 'unavailable',
        message: 'x',
        detail: { reason: 'ai_busy' },
      }),
      new ApiError({
        status: 503,
        code: 'unavailable',
        message: 'x',
        detail: { reason: 'ai_disabled' },
      }),
      new ApiError({
        status: 429,
        code: 'rate_limited',
        message: 'x',
        detail: { retry_after_seconds: 9 },
      }),
      new ApiError({ status: 504, code: 'timeout', message: 'x' }),
      new ApiError({ status: 0, code: 'network', message: 'x' }),
      // A forbidden with a reason this app has no sentence for -- a role refusal, say -- is
      // still a failure of the draft and not a blank space.
      forbidden('something_new'),
    ]) {
      expect(failureLine(e)).toBe(DRAFT_FAILED)
    }
  })
})

describe('askFailureLine', () => {
  /**
   * The same two-refusals-and-one-line shape as the draft's, with the question's own sentence
   * for everything else: "No draft this time" beside a question box is about the wrong thing.
   * Mutation: return ASK_FAILED unconditionally -> both `403` assertions fail.
   */
  it('tells the two answerable refusals apart from every other failure', () => {
    expect(askFailureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)
    expect(askFailureLine(forbidden('email_unverified'))).toBe(EMAIL_UNVERIFIED)

    for (const e of [
      new ApiError({
        status: 502,
        code: 'bad_gateway',
        message: 'x',
        detail: { reason: 'ai_provider' },
      }),
      new ApiError({
        status: 503,
        code: 'unavailable',
        message: 'x',
        detail: { reason: 'ai_busy' },
      }),
      new ApiError({
        status: 503,
        code: 'unavailable',
        message: 'x',
        detail: { reason: 'ai_disabled' },
      }),
      new ApiError({
        status: 429,
        code: 'rate_limited',
        message: 'x',
        detail: { retry_after_seconds: 9 },
      }),
      new ApiError({ status: 501, code: 'not_implemented', message: 'x' }),
      new ApiError({ status: 504, code: 'timeout', message: 'x' }),
      new ApiError({ status: 0, code: 'network', message: 'x' }),
      new ApiError({ status: 404, code: 'not_found', message: 'x' }),
      forbidden('something_new'),
    ]) {
      expect(askFailureLine(e)).toBe(ASK_FAILED)
    }
  })

  /** The two functions share their refusal branch and differ only in their last line. */
  it('differs from the draft line only where it has to', () => {
    const e = new ApiError({ status: 504, code: 'timeout', message: 'x' })
    expect(failureLine(e)).toBe(DRAFT_FAILED)
    expect(askFailureLine(e)).toBe(ASK_FAILED)
    expect(failureLine(forbidden('ai_allowance_used'))).toBe(
      askFailureLine(forbidden('ai_allowance_used')),
    )
  })
})

describe('the words the web deliberately does not have', () => {
  /**
   * There is no microphone and no spoken answer on the web in this release: the browser's
   * speech recognition sends audio to a third party in one browser and does not exist in
   * another, under a privacy sentence that says nothing leaves the machine. Android gets voice
   * on-device; the web says nothing at all about it, and a string is how that would leak back in.
   * Mutation: add a `SPEAK_ANSWERS` constant -> this fails on whichever word it contains.
   */
  it('mentions no voice, no microphone and no speaking', async () => {
    const copy: Record<string, unknown> = await import('@/ai/copy')
    const words = Object.values(copy)
      .filter((v): v is string => typeof v === 'string')
      .join(' ')
      .toLowerCase()
    for (const banned of ['voice', 'microphone', 'speak', 'spoken', 'say it', 'listen']) {
      expect(words).not.toContain(banned)
    }
  })
})

describe('the conversation copy', () => {
  /**
   * The retention sentence carries NO number, and that is the decision: the retention is
   * `TALDRO_AI_THREAD_RETENTION_DAYS` on the server, no endpoint publishes it, and a page that
   * printed "kept for 30 days" would be stating a setting it cannot read and would be wrong on
   * the first instance that changed it. What it says instead is true on every instance, and the
   * two actions it names are real buttons on the same screen.
   * Mutation: put "30 days" in the sentence -> the digit assertion fails.
   */
  it('says what is kept, who can see it, and what you can do -- and states no number', () => {
    expect(THREAD_PRIVACY).toBe(
      'Only you can see these conversations. Your questions and taldro’s answers are kept on ' +
        'this server so you can pick one up again, and are deleted after a while without use. ' +
        'You can delete one, or all of them, at any time.',
    )
    expect(THREAD_PRIVACY).not.toMatch(/\d/)
  })

  /**
   * Review r1, #10: "after a while" became the server's own number of days. `0` is "until you
   * delete them"; a server that does not publish it keeps the old words.
   * Mutation: hard-code 30 in `threadPrivacy` -> the 45 assertion fails.
   */
  it('names the server\'s own retention for conversations', () => {
    expect(threadPrivacy(45)).toContain('and are deleted after 45 days without use.')
    expect(threadPrivacy(1)).toContain('after 1 day without use.')
    expect(threadPrivacy(0)).toContain('and stay until you delete them.')
    expect(threadPrivacy(null)).toBe(THREAD_PRIVACY)
  })

  /** A row's second line prepends its own word to the app's relative phrase, as every screen does. */
  it('says when a conversation was last used', () => {
    const now = new Date('2026-09-18T10:00:00Z')
    expect(threadWhen('2026-09-18T09:58:00Z', now)).toBe('Last used 2 minutes ago')
  })
})

describe('aiCounter', () => {
  const NOW = new Date('2026-10-20T12:00:00Z')
  const onPlan = (over: Partial<MyAi>) =>
    myAi({ access: 'taste', taste_remaining: null, plan: 'teams', plan_status: 'active', ...over })

  /** On Free nothing changes: the taste counter is slice 1's, character for character. */
  it('keeps the taste counter exactly as it was', () => {
    expect(aiCounter(myAi({ access: 'taste', taste_remaining: 3 }), 'inventory', NOW)).toEqual({
      text: '3 AI actions left',
      exhausted: false,
      alert: null,
    })
    expect(aiCounter(myAi({ access: 'taste', taste_remaining: 0 }), 'inventory', NOW)).toEqual({
      text: '0 AI actions left',
      exhausted: true,
      alert: ALLOWANCE_USED,
    })
    expect(aiCounter(myAi(), 'account', NOW)).toEqual(NO_COUNTER)
    expect(aiCounter(undefined, 'account', NOW)).toEqual(NO_COUNTER)
  })

  /**
   * A plan's allowance stands where the taste counter stood, and at zero it says when more
   * arrive instead of a zero (spec, *Clients*). Unbounded is no counter at all.
   * Mutation: print `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left".
   */
  it('counts a plan’s allowance, and says when more arrive instead of a zero', () => {
    const resets = '2026-11-14T12:00:00Z'
    expect(
      aiCounter(
        onPlan({ allowance: allowance({ remaining: 1741, resets_at: resets }) }),
        'inventory',
        NOW,
      ),
    ).toEqual({
      text: '1 741 AI actions left until 14 Nov',
      exhausted: false,
      alert: null,
    })
    expect(
      aiCounter(
        onPlan({ allowance: allowance({ remaining: 0, resets_at: resets }) }),
        'inventory',
        NOW,
      ),
    ).toEqual({
      text: 'No AI actions left until 14 Nov',
      exhausted: true,
      alert: null,
    })
    expect(
      aiCounter(
        onPlan({ plan: 'enterprise', allowance: allowance({ remaining: null }) }),
        'inventory',
        NOW,
      ),
    ).toEqual(NO_COUNTER)
  })

  /**
   * A lapsed plan answers `plan_expired`, not the taste (API decided question 24), so the
   * counter says the plan lapsed rather than offering an action the API would refuse.
   * Mutation: delete the `lapsed` branch -> the first assertion reads `NO_COUNTER`.
   */
  it('says the plan lapsed rather than counting a taste the next action would refuse', () => {
    const lapsed = myAi({
      access: 'taste',
      taste_remaining: null,
      plan: 'free',
      plan_status: 'lapsed',
    })
    expect(aiCounter(lapsed, 'inventory', NOW)).toEqual({
      text: AI_LAPSED,
      exhausted: true,
      alert: null,
    })
    expect(aiCounter(lapsed, 'account', NOW).text).toBe(AI_LAPSED_ACCOUNT)
  })

  it('says a Home seat is taken by others, and that a plan without AI has none', () => {
    const home = {
      plan: 'home' as const,
      allowance: allowance({ remaining: 80, pooled: false, resets_at: null }),
    }
    expect(
      aiCounter(onPlan({ ...home, seat: { held: false, of: 2, used: 2 } }), 'inventory', NOW),
    ).toEqual({
      text: AI_SEATS_TAKEN,
      exhausted: true,
      alert: null,
    })
    expect(
      aiCounter(onPlan({ ...home, seat: { held: true, of: 2, used: 2 } }), 'inventory', NOW).text,
    ).toBe('80 AI actions left')
    expect(aiCounter(onPlan({ allowance: null }), 'inventory', NOW)).toEqual({
      text: AI_NOT_INCLUDED,
      exhausted: true,
      alert: null,
    })
    expect(aiCounter(onPlan({ allowance: null }), 'account', NOW).text).toBe(
      AI_NOT_INCLUDED_ACCOUNT,
    )
    // Under `all` nothing is counted and AI works: there is nothing to say.
    expect(
      aiCounter(
        myAi({ access: 'all', plan: 'teams', plan_status: 'active', allowance: null }),
        'inventory',
        NOW,
      ),
    ).toEqual(NO_COUNTER)
  })
})

describe('the plan refusals on the AI surfaces', () => {
  /**
   * Both lines read the plan's reasons before their own two. A draft is a create, so the item
   * limit can refuse one too.
   * Mutation: drop the `planRefusalLine(error, 'ai')` call -> every plan row reads the last line.
   */
  it('words them in the plan’s words, on both surfaces', () => {
    const r = (d: Record<string, unknown>) =>
      new ApiError({ status: 403, code: 'forbidden', message: 'x', detail: d })
    expect(askFailureLine(r({ reason: 'plan_no_ai' }))).toBe(AI_NOT_INCLUDED)
    expect(failureLine(r({ reason: 'plan_seats_used', seats: 1, used: 1 }))).toBe(AI_SEATS_TAKEN)
    expect(askFailureLine(r({ reason: 'plan_allowance_used', resets_at: null }))).toBe(
      'No AI actions left on this plan',
    )
    expect(failureLine(r({ reason: 'plan_items_exceeded', limit: 2000, used: 2000 }))).toMatch(
      /^No room for more items/,
    )
    expect(failureLine(r({ reason: 'ai_allowance_used' }))).toBe(ALLOWANCE_USED)
  })
})

describe('the naming rule: call AI if it is AI', () => {
  /**
   * Owner rule, 2026-09-22. Every control whose action goes to the provider and spends an AI
   * action says so in its own visible label -- because a person pressing it is spending money
   * and the word "AI" is the only warning the interface gives them. The list is data, so a
   * control added later is added here or it is not covered, and the assertion names the id it
   * failed on rather than "some label".
   * Mutation (MN1): drop the leading `AI ` from `DRAFT_ACTION` -> this fails naming
   * `draft.action`.
   * Mutation (MW4): `'receipt.entry': 'Read a receipt'` in `receiptCopy.ts` -> this fails naming
   * `receipt.entry`.
   */
  it('every control that spends an AI action says AI', () => {
    const entries = Object.entries(AI_SPENDING_CONTROLS)
    // Twelve: the four of the naming rule, the find surface's option (#342) and the seven
    // receipt controls (#377).
    expect(entries.length).toBe(12)
    // The owner's 2026-12-09 exception is these two and no third.
    expect([...ASK_CONTROLS]).toEqual(['ask.entry', 'ask.send'])
    for (const [id, label] of entries) {
      if (ASK_CONTROLS.includes(id)) continue
      expect(label, `${id} spends an AI action and must say so`).toMatch(/\bAI\b/)
    }
  })

  /**
   * The exact strings, so the Android mapping test has something to be equal to and a reviewer
   * can read the rule without reading the components.
   */
  it('spells each renamed control exactly', () => {
    expect(AI_SPENDING_CONTROLS['draft.action']).toBe('AI draft from photo')
    expect(AI_SPENDING_CONTROLS['draft.switch']).toBe('AI draft from photos automatically')
    expect(AI_SPENDING_CONTROLS['ask.entry']).toBe('Ask taldro')
    expect(AI_SPENDING_CONTROLS['ask.send']).toBe('Ask')
    expect(AI_SPENDING_CONTROLS['find.option']).toBe('AI photo')
    expect(AI_SPENDING_CONTROLS['receipt.entry']).toBe('AI read a receipt')
    expect(AI_SPENDING_CONTROLS['receipt.entryItem']).toBe('AI add receipt')
    expect(AI_SPENDING_CONTROLS['receipt.entryHere']).toBe('AI add from receipt here')
    expect(AI_SPENDING_CONTROLS['receipt.mode']).toBe('Receipt (AI)')
    expect(AI_SPENDING_CONTROLS['receipt.share']).toBe('Read receipt (AI)')
    expect(AI_SPENDING_CONTROLS['receipt.read']).toBe('Read with AI')
    expect(AI_SPENDING_CONTROLS['receipt.tryAgain']).toBe('Try again (AI)')
    expect(ASK_HEADING).toBe('Ask taldro')
  })

  /** The map holds the constants themselves, not a second copy of the words. */
  it('is the constants the components render', () => {
    expect(AI_SPENDING_CONTROLS['draft.action']).toBe(DRAFT_ACTION)
    expect(AI_SPENDING_CONTROLS['draft.switch']).toBe(AUTO_DRAFT_LABEL)
    expect(AI_SPENDING_CONTROLS['ask.entry']).toBe(ASK_NAV)
    expect(AI_SPENDING_CONTROLS['ask.send']).toBe(ASK_SEND)
    expect(AI_SPENDING_CONTROLS['find.option']).toBe(FIND_OPTION)
  })

  /**
   * The other half of the rule, and the half that is easy to lose: searching by meaning is the
   * LOCAL embedding search. It needs no provider, costs nothing, and nothing leaves the server.
   * Labelling it "AI" would teach people that the word means "a thing that might cost money"
   * in one place and "a thing that does" everywhere else, and the warning stops working.
   * Mutation (MN2): rename `MEANING_HEADING` to 'Also matching with AI' -> the first assertion
   * fails, and the membership assertion below fails with it.
   */
  it('the free search by meaning is not an AI control', () => {
    expect(MEANING_HEADING).toBe('Close in meaning')
    expect(MEANING_MARK).toBe('matched by meaning')
    expect(Object.values(AI_SPENDING_CONTROLS)).not.toContain(MEANING_HEADING)
    expect(Object.values(AI_SPENDING_CONTROLS)).not.toContain(MEANING_MARK)
  })

  /**
   * Completeness, which is the half a label check cannot give you: a map of five perfectly
   * worded controls says nothing about the sixth that nobody put in it.
   *
   * So the map is pinned to the client's own AI calls rather than to itself. Every POST this
   * SPA makes to an `ai/…` route reaches the provider and is billed; each one must therefore
   * have at least one control named for it in `AI_SPENDING_ENDPOINTS`, whose ids are exactly
   * the ids of `AI_SPENDING_CONTROLS`. Add `useFindByPhoto` without adding `find.option` and
   * this goes red naming `ai/find`.
   * Mutation: delete the `'ask.send'` entry from `AI_SPENDING_CONTROLS` -> the id-set assertion
   * fails (and the count above fails with it).
   */
  it('names a control for every AI call this client can make', () => {
    const posted = aiPosts()
    // The AI calls the client can make that spend, read out of the client.
    const spent = [...posted].filter((r) => !Object.values(AI_FREE_ENDPOINTS).includes(r)).sort()
    expect(spent).toEqual(['ai/ask', 'ai/draft', 'ai/find', 'ai/receipt'])
    // Every one of them is somebody's control, and every control spends on one of them.
    expect([...new Set(Object.values(AI_SPENDING_ENDPOINTS))].sort()).toEqual(spent)
    expect(Object.keys(AI_SPENDING_ENDPOINTS).sort()).toEqual(
      Object.keys(AI_SPENDING_CONTROLS).sort(),
    )
  })

  /**
   * **MW4.** Acting on a proposal -- Do it, Cancel, Undo -- is a POST under `ai/` that spends
   * nothing (spec D7), so it does not say AI. Each such POST must be NAMED free: a POST under
   * `ai/` in neither map, or in both, is a control nobody decided about.
   * Mutation: drop `'action.confirm'` from `AI_FREE_ENDPOINTS` -> the confirm route is in
   * neither map and this goes red naming it.
   */
  it('every POST under ai/ is a spending control or a named free one', () => {
    const posted = aiPosts()
    const spending = new Set(Object.values(AI_SPENDING_ENDPOINTS))
    const free = new Set(Object.values(AI_FREE_ENDPOINTS))
    for (const route of posted) {
      expect([route, spending.has(route) !== free.has(route)]).toEqual([route, true])
    }
    expect([...free].sort()).toEqual([
      'ai/changes/{change}/undo',
      'ai/proposals/{id}/cancel',
      'ai/proposals/{id}/confirm',
    ])
    for (const route of free) expect(posted).toContain(route)
  })
})

/**
 * Every route under `ai/` this SPA POSTs to, relative to `/api/v1/inventories/{inv}/`, read out
 * of its own modules as text. `?raw` through Vite's own glob rather than `node:fs`: this package
 * types itself against `vite/client` alone and has no node types. A `query` glob is typed
 * `unknown`, so the values are narrowed here rather than asserted.
 */
function aiPosts(): Set<string> {
  const sources = import.meta.glob('../**/*.{ts,tsx}', {
    query: '?raw',
    import: 'default',
    eager: true,
  })
  expect(Object.keys(sources).length).toBeGreaterThan(50)
  const posted = new Set<string>()
  for (const src of Object.values(sources)) {
    if (typeof src !== 'string') continue
    for (const m of src.matchAll(/api\.POST\(\s*'([^']+)'/g)) {
      const route = /\/inventories\/\{inv\}\/(ai\/[^']+)$/.exec(m[1] ?? '')
      if (route !== null) posted.add(route[1] as string)
    }
  }
  return posted
}

describe('the find-by-photo wording (#342)', () => {
  /**
   * THE wording table's fourteen find entries, spelled out here so that the table, this test and
   * `AiCopy.kt` are three copies of one list a reviewer can put side by side -- and so that a
   * string changed on one client goes red on the other rather than drifting quietly. Android's
   * `AiCopyMappingTest` asserts the same fourteen against these ids.
   * Mutation: change any one of them -> that assertion fails naming the id.
   */
  it('is the plan’s table, character for character', () => {
    expect(FIND_OPTION).toBe('AI photo')
    expect(FIND_HINT).toBe('Take a photo of the thing and taldro looks for it in this inventory.')
    expect(FIND_TITLE).toBe('Found with AI')
    expect(FIND_WORKING).toBe('Looking for it in this inventory…')
    expect(findSure('Bohrmaschine')).toBe('Looks like: Bohrmaschine')
    expect(FIND_NOT_IT).toBe('Not it?')
    expect(FIND_MAYBE).toBe('Could be one of these')
    expect(FIND_LIST_LABEL).toBe('Things this could be')
    expect(FIND_NONE_TITLE).toBe('Nothing you have matches')
    expect(findNoneBody('Espressomaschine')).toBe(
      'Nothing in this inventory is close to Espressomaschine.',
    )
    expect(FIND_CREATE).toBe('Create it from this photo')
    expect(FIND_AGAIN).toBe('Try another photo')
    expect(FIND_FAILED).toBe('No match this time')
    expect(FIND_WORDS_NOTE).toBe('This server matches on words only, so this is a guess.')
  })

  /**
   * The find's own last line, and the same two answerable refusals every AI surface has. The
   * `501` matters here and nowhere else: between the contract (PR F1) and the route (PR F2) it
   * is what this endpoint answers, and "not implemented" is not a sentence anybody is shown.
   * Mutation: return FIND_FAILED unconditionally -> both `403` assertions fail.
   */
  it('tells the answerable refusals apart from every other failure, the 501 included', () => {
    expect(findFailureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)
    expect(findFailureLine(forbidden('email_unverified'))).toBe(EMAIL_UNVERIFIED)
    expect(
      findFailureLine(
        new ApiError({
          status: 403,
          code: 'forbidden',
          message: 'x',
          detail: { reason: 'plan_no_ai' },
        }),
      ),
    ).toBe(AI_NOT_INCLUDED)
    for (const e of [
      new ApiError({ status: 501, code: 'not_implemented', message: 'x' }),
      new ApiError({
        status: 502,
        code: 'bad_gateway',
        message: 'x',
        detail: { reason: 'ai_provider' },
      }),
      new ApiError({
        status: 503,
        code: 'unavailable',
        message: 'x',
        detail: { reason: 'ai_disabled' },
      }),
      new ApiError({ status: 504, code: 'timeout', message: 'x' }),
      new ApiError({ status: 0, code: 'network', message: 'x' }),
      forbidden('something_new'),
    ]) {
      expect(findFailureLine(e)).toBe(FIND_FAILED)
    }
    // Three surfaces, three last lines, one refusal branch.
    const timeout = new ApiError({ status: 504, code: 'timeout', message: 'x' })
    expect([failureLine(timeout), askFailureLine(timeout), findFailureLine(timeout)]).toEqual([
      DRAFT_FAILED,
      ASK_FAILED,
      FIND_FAILED,
    ])
  })
})

describe('the ask actions wording (#460)', () => {
  /**
   * THE wording table of the proposal card, Decided question 12, spelled out so that the table,
   * this test and Android's `AiCopy.kt` are three copies of one list a reviewer can put side by
   * side. `AiCopyMappingTest` asserts the same ids against the same words.
   * Mutation: change any `ask.action.*` string in `copy.ts` -> this fails naming its id.
   */
  it('says exactly the table, id for id', () => {
    expect(ASK_ACTION_COPY).toEqual({
      'ask.action.header': 'AI suggestion — nothing has changed yet',
      'ask.action.move': 'Move Cordless drill (Garage › Shelf A) → Attic',
      'ask.action.top': 'the top level',
      'ask.action.moveContents': 'Move the 14 things in Box 3 (Basement) → Attic',
      'ask.action.more': 'and 9 more',
      'ask.action.set': 'Set AA batteries (Kitchen › Drawer) to 12 (now 20)',
      'ask.action.take': 'Take 2 from AA batteries (now 20 → 18)',
      'ask.action.add': 'Add 4 to AA batteries (now 20 → 24)',
      'ask.action.addTag': 'Add tag camping to Tent',
      'ask.action.removeTag': 'Remove tag camping from Tent',
      'ask.action.rename': 'Rename Drill → Bosch cordless drill',
      'ask.action.trash': 'Trash Old router (Office)',
      'ask.action.trashBox': 'Trash Box 3 (Basement) and the 14 things in it',
      'ask.action.which': 'Move which one? → Attic',
      'ask.action.where': 'Move Cordless drill (Garage) → where?',
      'ask.action.chip': 'Cordless drill · Garage › Shelf A',
      'ask.action.blocked.notFound': 'No longer here — it is in the trash or gone.',
      'ask.action.blocked.placeGone': 'Attic is no longer here.',
      'ask.action.blocked.cycle': 'Box 3 is now inside Crate.',
      'ask.action.blocked.tagTaken': "'camping' is on Sleeping bag.",
      'ask.action.blocked.belowZero': 'That would go below zero.',
      'ask.action.blocked.outOfRange': 'That would be more than 1,000,000.',
      'ask.action.yields': "'camping' moves from Old tent, which is in the trash.",
      'ask.action.doIt': 'Do it',
      'ask.action.cancel': 'Cancel',
      'ask.action.done': 'Done — 3 changes.',
      'ask.action.undo': 'Undo',
      'ask.action.undoing': 'Undoing…',
      'ask.action.undone': 'Undone.',
      'ask.action.undoneExcept': 'Undone, except:',
      'ask.action.left.changedSince': 'Cordless drill — changed since',
      'ask.action.left.tagTaken': 'Cordless drill — its tag is on another item now',
      'ask.action.left.placeGone': 'Cordless drill — its old place is gone',
      'ask.action.cancelled': 'Cancelled',
      'ask.action.expired': 'Expired — ask again',
      'ask.action.stale': 'Something changed since. Check and tap again.',
      'ask.action.closed': 'This suggestion is closed.',
      'ask.action.failed': 'Not done. Try again.',
      'ask.action.speak': 'Tap Do it to confirm.',
    })
  })

  /** Acting on a proposal spends nothing, so none of its controls says AI. */
  it('does not say AI on a control that spends nothing', () => {
    for (const id of ['ask.action.doIt', 'ask.action.cancel', 'ask.action.undo']) {
      expect(ASK_ACTION_COPY[id]).not.toMatch(/\bAI\b/)
    }
  })
})
