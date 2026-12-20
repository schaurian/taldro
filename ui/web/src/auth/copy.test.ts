import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import {
  EMAIL_TAKEN,
  LINK_EXPIRED,
  LINK_UNKNOWN,
  LINK_USED,
  MAIL_OFF,
  NEVER_EXPIRES,
  SESSION_REQUIRED,
  TOKEN_EXPIRY_30,
  TOKEN_EXPIRY_365,
  TOKEN_EXPIRY_90,
  TOKEN_EXPIRY_NEVER,
  TOKEN_NAME_TAKEN,
  TOKEN_READ_ONLY_REFUSED,
  VERIFY_EMAIL_TAKEN,
  linkFailure,
  mailFailure,
  mailRateLimited,
  reasonOf,
  retryAfterSeconds,
  tokenFailure,
  tokenSubtitle,
  tooManyAttempts,
  verifyBanner,
} from '@/auth/copy'
import { formatDayTime } from '@/lib/format'

import { token } from '../../test/fixtures'

function err(
  code: string,
  detail: unknown = null,
  status = 400,
  retryAfter: number | null = null,
): ApiError {
  return new ApiError({
    status,
    code: code as ApiError['code'],
    message: `the API's own words for ${code}`,
    detail,
    retryAfter,
  })
}

describe('retryAfterSeconds', () => {
  /**
   * `details.retry_after_seconds` first, the `Retry-After` header second. The API sends both and
   * they agree; the body is preferred because it is the thing the spec names and the thing that
   * survives a proxy that drops a header.
   * Mutation: read only `e.retryAfter` -> `expect(retryAfterSeconds(err(...{retry_after_seconds: 42}))).toBe(42)`
   * fails with null.
   */
  it('prefers the body over the header, and answers null when neither says', () => {
    expect(retryAfterSeconds(err('rate_limited', { retry_after_seconds: 42 }, 429))).toBe(42)
    expect(retryAfterSeconds(err('rate_limited', null, 429, 9))).toBe(9)
    expect(retryAfterSeconds(err('rate_limited', { retry_after_seconds: 'soon' }, 429, 9))).toBe(9)
    expect(retryAfterSeconds(err('rate_limited', null, 429))).toBeNull()
  })
})

describe('the two rate-limit sentences', () => {
  /**
   * Singular at one. "Try again in 1 seconds" is the defect this exists to prevent, and it is
   * reachable: the API's cooldown counts down to exactly that.
   * Mutation: drop the `n === 1` arm -> `expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe('A mail went out a moment ago. Try again in 1 second.')`
   * fails on "1 seconds".
   */
  it('counts in whole seconds and says "1 second" at one', () => {
    expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 45 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 45 seconds.',
    )
    expect(mailRateLimited(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 1 second.',
    )
    expect(mailRateLimited(err('rate_limited', null, 429))).toBe(
      'A mail went out a moment ago. Try again shortly.',
    )
    expect(tooManyAttempts(err('rate_limited', { retry_after_seconds: 30 }, 429))).toBe(
      'Too many requests from here. Try again in 30 seconds.',
    )
    expect(tooManyAttempts(err('rate_limited', { retry_after_seconds: 1 }, 429))).toBe(
      'Too many requests from here. Try again in 1 second.',
    )
  })
})

describe('mailFailure', () => {
  /**
   * Two failures this feature owns a sentence for, and everything else handed back to the banner
   * with the API's own message. A `null` here is not "no failure" -- it is "not ours to phrase".
   * Mutation: return `MAIL_OFF` for every `unavailable` -> the third assertion fails, because a
   * database-at-capacity 503 would claim the server sends no mail.
   */
  it('owns the cooldown and the disabled server, and nothing else', () => {
    expect(mailFailure(err('rate_limited', { retry_after_seconds: 5 }, 429))).toBe(
      'A mail went out a moment ago. Try again in 5 seconds.',
    )
    expect(mailFailure(err('unavailable', { reason: 'email_disabled' }, 503))).toBe(MAIL_OFF)
    expect(mailFailure(err('unavailable', null, 503))).toBeNull()
    expect(mailFailure(err('validation_failed', [], 422))).toBeNull()
    expect(mailFailure(err('email_taken', null, 409))).toBe(EMAIL_TAKEN)
  })
})

describe('linkFailure', () => {
  /**
   * A reset or verification link has four answers a person can act on, and they are told apart by
   * `details.reason` rather than by status: 410 alone means both "expired" and "already used",
   * and the difference decides whether asking again will help.
   * Mutation: collapse the two 410 arms into `LINK_EXPIRED` -> `expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)`
   * fails.
   */
  it('tells expired from used from unknown from taken', () => {
    expect(linkFailure(err('gone', { reason: 'token_used' }, 410))).toBe(LINK_USED)
    expect(linkFailure(err('gone', { reason: 'token_expired' }, 410))).toBe(LINK_EXPIRED)
    // A 410 with no reason at all is still gone, and "expired" is the arm that tells the reader
    // to ask again -- which is the useful half of the answer.
    expect(linkFailure(err('gone', null, 410))).toBe(LINK_EXPIRED)
    expect(linkFailure(err('not_found', { resource: 'token' }, 404))).toBe(LINK_UNKNOWN)
    expect(linkFailure(err('email_taken', null, 409))).toBe(VERIFY_EMAIL_TAKEN)
    // Anything else keeps the API's own words rather than inventing one.
    expect(linkFailure(err('internal', null, 500))).toBe("the API's own words for internal")
  })
})

describe('tokenFailure', () => {
  /**
   * The two 403 reasons are different instructions, so they are different sentences: one says the
   * token you are holding may not write, the other says only a browser session may mint tokens.
   * Mutation: answer `SESSION_REQUIRED` for every forbidden -> `expect(tokenFailure(err('forbidden', { reason: 'token_read_only' }, 403))).toBe(TOKEN_READ_ONLY_REFUSED)`
   * fails.
   */
  it('names the taken name and both refusals', () => {
    expect(tokenFailure(err('token_name_taken', { name: 'laptop' }, 409))).toBe(TOKEN_NAME_TAKEN)
    expect(tokenFailure(err('forbidden', { reason: 'token_read_only' }, 403))).toBe(
      TOKEN_READ_ONLY_REFUSED,
    )
    expect(tokenFailure(err('forbidden', { reason: 'session_required' }, 403))).toBe(
      SESSION_REQUIRED,
    )
    expect(tokenFailure(err('forbidden', null, 403))).toBeNull()
    expect(tokenFailure(err('validation_failed', [], 422))).toBeNull()
  })
})

describe('verifyBanner', () => {
  it('names the address the link went to, with the spec em dash', () => {
    expect(verifyBanner('k@example.com')).toBe(
      'Verify your email — we sent a link to k@example.com',
    )
  })
})

describe('tokenSubtitle', () => {
  /**
   * Three clauses, and the expiry only on an API token: a login never has one, and printing
   * "never expires" on every browser row is noise on the screen where the question is which
   * device is stale.
   * Mutation: append the expiry clause for every kind -> the first assertion fails, because a
   * session row grows " · never expires".
   */
  it('adds the expiry to an API token and to nothing else', () => {
    expect(tokenSubtitle(token(1))).toMatch(/^last used .* · signed in /)
    expect(tokenSubtitle(token(1))).not.toContain(NEVER_EXPIRES)
    expect(tokenSubtitle(token(2, { last_used_at: null }))).toMatch(/^signed in /)

    const api = token(3, { kind: 'api', expires_at: null, last_used_at: null })
    expect(tokenSubtitle(api)).toBe(`added 1 Jan · ${NEVER_EXPIRES}`)

    const dated = token(4, { kind: 'api', expires_at: '2099-01-01T00:00:00Z', last_used_at: null })
    expect(tokenSubtitle(dated)).toMatch(/^added 1 Jan · expires /)
  })

  /**
   * Two sign-ins from the same browser on the same day must not read alike: the session row
   * carries the time it was made, which `formatDate` alone ("1 Jan") drops.
   * Mutation: use `formatDate` for the session clause -> the two subtitles are equal.
   */
  it('tells two same-day sign-ins apart by the time they were made', () => {
    const morning = token(5, { last_used_at: null, created_at: '2026-01-01T08:00:00Z' })
    const evening = token(6, { last_used_at: null, created_at: '2026-01-01T19:30:00Z' })
    expect(tokenSubtitle(morning)).not.toBe(tokenSubtitle(evening))
    expect(tokenSubtitle(morning)).toBe(`signed in ${formatDayTime(morning.created_at)}`)
  })
})

describe('the key expiry options', () => {
  /**
   * Review r1, P3: choices start with a capital, like "Can edit" beside them; the token row's
   * mid-sentence "never expires" stays lower-case.
   * Mutation: put back `TOKEN_EXPIRY_NEVER = 'never'` -> red.
   */
  it('are written in sentence case', () => {
    expect([TOKEN_EXPIRY_NEVER, TOKEN_EXPIRY_30, TOKEN_EXPIRY_90, TOKEN_EXPIRY_365]).toEqual([
      'Never',
      'In 30 days',
      'In 90 days',
      'In a year',
    ])
  })
})

/**
 * Survivors of the nightly Stryker run (#77) on auth/copy.ts. Each line names its mutation.
 */
describe('reading a refusal, at its edges', () => {
  /** Mutation: `typeof reason === 'string'` -> `true` (copy.ts:159) -> a numeric reason leaks out. */
  it('reads only a worded reason', () => {
    expect(reasonOf(err('forbidden', { reason: 'token_read_only' }, 403))).toBe('token_read_only')
    expect(reasonOf(err('forbidden', { reason: 7 }, 403))).toBeNull()
  })

  /**
   * An infinite wait in the body is no wait at all: the header answers.
   * Mutation: `&&` -> `||` (copy.ts:168) -> `Infinity` comes back.
   */
  it('falls back to the header when the body says an infinite wait', () => {
    expect(retryAfterSeconds(err('rate_limited', { retry_after_seconds: Infinity }, 429, 9))).toBe(
      9,
    )
  })

  /** Mutation: `n === null` -> `false` (copy.ts:187) -> "Try again in null seconds". */
  it('says "shortly" when no wait was given for too many attempts', () => {
    expect(tooManyAttempts(err('rate_limited', null, 429))).toBe(
      'Too many requests from here. Try again shortly.',
    )
  })

  /**
   * A disabled-mail reason means "no mail" only on an `unavailable`.
   * Mutation: `e.code === 'unavailable'` -> `true` (copy.ts:201).
   */
  it('reads email_disabled only on an unavailable server', () => {
    expect(mailFailure(err('validation_failed', { reason: 'email_disabled' }, 422))).toBeNull()
  })

  /**
   * The token refusals are read only on a 403.
   * Mutation: `e.code === 'forbidden'` -> `true` (copy.ts:220).
   */
  it('reads a token refusal only on a forbidden', () => {
    expect(tokenFailure(err('validation_failed', { reason: 'token_read_only' }, 422))).toBeNull()
    expect(tokenFailure(err('validation_failed', { reason: 'session_required' }, 422))).toBeNull()
  })
})
