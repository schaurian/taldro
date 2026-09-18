import { describe, expect, it } from 'vitest'

import {
  ALLOWANCE_USED,
  DRAFT_FAILED,
  EMAIL_UNVERIFIED,
  draftsLeft,
  failureLine,
  privacyCopy,
} from '@/ai/copy'
import { ApiError } from '@/api/errors'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

describe('draftsLeft', () => {
  /**
   * The singular is a separate sentence, not a suffix rule: "1 free AI drafts left" is the kind
   * of line that makes a product look unfinished, and the Android lane ships the same two.
   * Mutation: return `${n} free AI drafts left` for every n -> the `1` assertion fails.
   */
  it('has a sentence for one and a sentence for the rest', () => {
    expect(draftsLeft(1)).toBe('1 free AI draft left')
    expect(draftsLeft(0)).toBe('0 free AI drafts left')
    expect(draftsLeft(12)).toBe('12 free AI drafts left')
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
