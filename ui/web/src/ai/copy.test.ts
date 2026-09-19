import { describe, expect, it } from 'vitest'

import {
  ALLOWANCE_USED,
  ASK_FAILED,
  DRAFT_FAILED,
  EMAIL_UNVERIFIED,
  THREAD_PRIVACY,
  aiActionsLeft,
  askFailureLine,
  failureLine,
  privacyCopy,
  threadWhen,
} from '@/ai/copy'
import { ApiError } from '@/api/errors'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

describe('aiActionsLeft', () => {
  /**
   * The counter counts ACTIONS, not drafts, because one question is one AI action against the
   * same lifetime allowance a draft spends and `GET /me/ai` counts down by one for either. A
   * person who has just asked something and watched "free AI drafts" drop has been told a
   * falsehood. The singular is a separate sentence, not a suffix rule, and Android ships both.
   * Mutation: return `${n} free AI actions left` for every n -> the `1` assertion fails.
   */
  it('has a sentence for one and a sentence for the rest', () => {
    expect(aiActionsLeft(1)).toBe('1 free AI action left')
    expect(aiActionsLeft(0)).toBe('0 free AI actions left')
    expect(aiActionsLeft(12)).toBe('12 free AI actions left')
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
    expect(ALLOWANCE_USED).toBe('Your free AI actions are used up.')
    expect(EMAIL_UNVERIFIED).toBe('Confirm your email address to use AI.')
  })
})

describe('privacyCopy', () => {
  /**
   * The spec's paragraph, word for word, with the one substitution it allows. An operator
   * pointing the server at their own Ollama must not read "Provider: Anthropic".
   * Mutation: drop the `generic` branch -> the second assertion fails.
   */
  it('names the provider the server is actually configured with', () => {
    expect(privacyCopy(false)).toBe(
      'Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: Anthropic.',
    )
    expect(privacyCopy(true)).toBe(
      'Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: your own endpoint.',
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

  /** A row's second line prepends its own word to the app's relative phrase, as every screen does. */
  it('says when a conversation was last used', () => {
    const now = new Date('2026-09-18T10:00:00Z')
    expect(threadWhen('2026-09-18T09:58:00Z', now)).toBe('Last used 2 minutes ago')
  })
})
