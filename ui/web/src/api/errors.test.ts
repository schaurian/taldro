import { describe, expect, it } from 'vitest'

import { ApiError, ERROR_CODES, demoMessage, fromResponse, isRetryable, toApiError } from './errors'
import { BUSY_NOW, FULL_TODAY, NOT_IN_DEMO, TOO_MANY } from '@/demo/demoCopy'

function res(status: number, headers: Record<string, string> = {}): Response {
  return new Response(null, { status, headers })
}

function envelope(code: string, details: unknown = null) {
  return { error: { code, message: `m-${code}`, details, request_id: 'req-1' } }
}

describe('fromResponse', () => {
  it.each(ERROR_CODES)('keeps the API code %s verbatim', (code) => {
    // Every one of the 17 codes of API spec section 11, so a renamed or dropped code fails here.
    const e = fromResponse(envelope(code), res(400))
    expect(e.code).toBe(code)
    expect(e.message).toBe(`m-${code}`)
    expect(e.requestId).toBe('req-1')
  })

  it('binds validation_failed details to fieldErrors', () => {
    const details = [
      { field: 'name', message: 'must not be empty' },
      { field: 'tags[1]', message: 'too long' },
      { field: 'properties.colour', message: 'too long' },
    ]
    const e = fromResponse(envelope('validation_failed', details), res(422))
    expect(e.fieldErrors()).toEqual(details)
    expect(e.objectDetail()).toBeNull()
  })

  it('exposes tag_taken details as an object', () => {
    const e = fromResponse(envelope('tag_taken', { tag: 'abc', item_id: 'i1' }), res(409))
    expect(e.objectDetail()).toEqual({ tag: 'abc', item_id: 'i1' })
    expect(e.fieldErrors()).toEqual([])
  })

  it('reads Retry-After from a 503', () => {
    const e = fromResponse(envelope('unavailable'), res(503, { 'retry-after': '1' }))
    expect(e.retryAfter).toBe(1)
    expect(isRetryable(e)).toBe(true)
  })

  it('falls back sanely when the body is not the API envelope', () => {
    // An ingress 502 answers HTML, and openapi-fetch hands us whatever it managed to parse.
    const e = fromResponse('<html>Bad Gateway</html>', res(502, { 'x-request-id': 'edge-9' }))
    // 502 is NOT 503: something upstream broke, rather than this server being at capacity.
    expect(e.code).toBe('bad_gateway')
    expect(e.requestId).toBe('edge-9')
    expect(e.message).toContain('could not reach')

    const busy = fromResponse('<html>Service Unavailable</html>', res(503))
    expect(busy.code).toBe('unavailable')
    expect(busy.message).toContain('busy')
  })

  /**
   * The three answers the AI draft can come back with that this app had no code for. `502` used
   * to fall through `fallbackCode` into `unavailable`, which `isRetryable` says to retry -- and
   * a provider that just broke is not a moment a retry fixes. A draft has to tell "the provider
   * broke" from "the server is busy" from "you asked too often" from "you have none left", and
   * it branches on the code and on `details.reason` to do it.
   *
   * Mutation: drop `'rate_limited'` from `ERROR_CODES` -> `isApiErrorCode` rejects it,
   * `fromResponse` falls back to `bad_request` for the 429, and
   * `expect(limited.code).toBe('rate_limited')` fails.
   */
  it('branches on the codes an AI draft can answer with', () => {
    const busy = fromResponse(envelope('unavailable', { reason: 'ai_busy' }), res(503))
    expect(busy.code).toBe('unavailable')
    expect(busy.objectDetail()).toEqual({ reason: 'ai_busy' })

    const provider = fromResponse(envelope('bad_gateway', { reason: 'ai_provider' }), res(502))
    expect(provider.code).toBe('bad_gateway')
    expect(provider.objectDetail()).toEqual({ reason: 'ai_provider' })

    const limited = fromResponse(envelope('rate_limited', { retry_after_seconds: 12 }), res(429))
    expect(limited.code).toBe('rate_limited')
    expect(limited.objectDetail()).toEqual({ retry_after_seconds: 12 })
    // Never retried. The API already said how long is left, and this app does not queue: a
    // retry inside the window is a second 429 and a second second of the person's time.
    expect(isRetryable(limited)).toBe(false)

    const used = fromResponse(envelope('forbidden', { reason: 'ai_allowance_used' }), res(403))
    expect(used.code).toBe('forbidden')
    expect(used.objectDetail()).toEqual({ reason: 'ai_allowance_used' })
  })

  /**
   * The three codes the API can answer on these routes that this app had no branch for, and the
   * two statuses that used to fall into the wrong bucket. `410` and `429` both fell through
   * `fallbackCode` to `bad_request`, which no screen has a sentence for -- so a used reset link
   * and a cooldown both rendered "The request failed (410)." A reset page has to tell "already
   * used" from "expired" from "we do not know that link", and it branches on `code` and
   * `details.reason` to do it.
   *
   * Mutation: drop `'gone'` from `ERROR_CODES` -> `isApiErrorCode` rejects it, `fromResponse`
   * falls back to `bad_request` for the 410, and `expect(used.code).toBe('gone')` fails.
   */
  it('branches on the codes a mail link and a token can answer with', () => {
    const used = fromResponse(envelope('gone', { reason: 'token_used' }), res(410))
    expect(used.code).toBe('gone')
    expect(used.objectDetail()).toEqual({ reason: 'token_used' })
    // Never retried: the link is spent, and a second POST of it is a second 410.
    expect(isRetryable(used)).toBe(false)

    const expired = fromResponse(envelope('gone', { reason: 'token_expired' }), res(410))
    expect(expired.objectDetail()).toEqual({ reason: 'token_expired' })

    const limited = fromResponse(envelope('rate_limited', { retry_after_seconds: 42 }), res(429))
    expect(limited.code).toBe('rate_limited')
    expect(limited.objectDetail()).toEqual({ retry_after_seconds: 42 })
    // Never retried either. The API already said how long is left, and this app does not queue:
    // a retry inside the window is a second 429 and a second second of the person's time.
    expect(isRetryable(limited)).toBe(false)

    const taken = fromResponse(envelope('token_name_taken', { name: 'laptop' }), res(409))
    expect(taken.code).toBe('token_name_taken')

    const closed = fromResponse(envelope('forbidden', { reason: 'registration_closed' }), res(403))
    expect(closed.code).toBe('forbidden')
    expect(closed.objectDetail()).toEqual({ reason: 'registration_closed' })
  })

  /**
   * A 410 or a 429 whose body is NOT the API envelope -- an ingress page, a proxy's own refusal.
   * Mutation: delete the `status === 429` arm of `fallbackCode` -> the second half fails on
   * `expect(limited.code).toBe('rate_limited')`, reading `bad_request`.
   */
  it('falls back to the right code for a 410 and a 429 with no envelope', () => {
    const gone = fromResponse('<html>Gone</html>', res(410))
    expect(gone.code).toBe('gone')
    expect(gone.message).toContain('no longer valid')

    const limited = fromResponse('<html>Too Many Requests</html>', res(429, { 'retry-after': '9' }))
    expect(limited.code).toBe('rate_limited')
    expect(limited.retryAfter).toBe(9)
    expect(limited.message).toContain('Too many requests')
  })

  it('does not invent a code the UI cannot branch on', () => {
    const e = fromResponse(
      { error: { code: 'teapot', message: 'no', details: null, request_id: 'r' } },
      res(418),
    )
    expect(ERROR_CODES).toContain(e.code)
  })
})

describe('toApiError', () => {
  it('turns a transport failure into code network with status 0', () => {
    const e = toApiError(new TypeError('Failed to fetch'))
    expect(e.code).toBe('network')
    expect(e.status).toBe(0)
    expect(isRetryable(e)).toBe(true)
  })

  it('passes an ApiError through unchanged', () => {
    const original = new ApiError({ status: 404, code: 'not_found', message: 'nope' })
    expect(toApiError(original)).toBe(original)
  })
})

describe('isRetryable', () => {
  it('is false for every 4xx code', () => {
    for (const code of [
      'bad_request',
      'unauthorized',
      'invalid_credentials',
      'forbidden',
      'not_found',
      'email_taken',
      'tag_taken',
      'cycle',
      'last_owner',
      'not_trashed',
      'invite_expired',
      'payload_too_large',
      'unsupported_media_type',
      'validation_failed',
    ] as const) {
      expect(isRetryable(new ApiError({ status: 400, code, message: '' }))).toBe(false)
    }
  })
})

describe('a 501 from a route that is only a contract', () => {
  /**
   * The API publishes `search`, `ask` and the thread routes before it answers them, and a
   * documented `501 not_implemented` is what they answer in between. Without the code in
   * `ERROR_CODES`, `isApiErrorCode` rejects it, `fallbackCode(501)` returns `internal`, and
   * `isRetryable('internal')` is TRUE -- so react-query would retry a route that will answer 501
   * every time, three requests per settled keystroke. This is the same fix, for the same reason,
   * that slice 1 made for `bad_gateway`.
   * Mutation: remove `'not_implemented'` from `ERROR_CODES` -> the first assertion reads
   * `'internal'` and the third reads `true`.
   */
  it('keeps its own code and is never retried', () => {
    const body = {
      error: { code: 'not_implemented', message: 'not answered yet', request_id: 'r1' },
    }
    const e = fromResponse(body, new Response(JSON.stringify(body), { status: 501 }))
    expect(e.code).toBe('not_implemented')
    expect(e.status).toBe(501)
    expect(isRetryable(e)).toBe(false)
  })
})

describe('the generic 409', () => {
  /**
   * `409 conflict` is the code label printing answers with a reason (`no_printer`,
   * `print_queue_full`, ...). Without the code in `ERROR_CODES`, `fromResponse` falls back to
   * `bad_request` for the 409, and "no printer is set up" reads as a malformed request.
   * Mutation: remove `'conflict'` from `ERROR_CODES` -> the first assertion reads
   * `'bad_request'`. Nothing else produces the code: `fallbackCode` maps no status to
   * `conflict`, deliberately.
   */
  it('keeps conflict as its own code', () => {
    const body = {
      error: {
        code: 'conflict',
        message: 'no printer is set up for this inventory',
        details: { reason: 'no_printer' },
        request_id: 'r1',
      },
    }
    const e = fromResponse(body, new Response(JSON.stringify(body), { status: 409 }))
    expect(e.code).toBe('conflict')
    expect(e.objectDetail()).toEqual({ reason: 'no_printer' })
    expect(isRetryable(e)).toBe(false)
  })
})

describe('demoMessage', () => {
  it('maps the three demo reasons to their sentences', () => {
    expect(
      demoMessage(fromResponse(envelope('forbidden', { reason: 'demo_disabled' }), res(403))),
    ).toBe(NOT_IN_DEMO)
    expect(
      demoMessage(fromResponse(envelope('unavailable', { reason: 'demo_full' }), res(503))),
    ).toBe(FULL_TODAY)
    expect(
      demoMessage(fromResponse(envelope('unavailable', { reason: 'demo_busy' }), res(503))),
    ).toBe(BUSY_NOW)
  })

  it('says too many only for the demo start', () => {
    const limited = fromResponse(envelope('rate_limited', { retry_after_seconds: 60 }), res(429))
    expect(demoMessage(limited, true)).toBe(TOO_MANY)
    expect(demoMessage(limited)).toBeNull()
  })

  it('leaves every other error alone', () => {
    expect(
      demoMessage(fromResponse(envelope('forbidden', { reason: 'ai_allowance_used' }), res(403))),
    ).toBeNull()
    expect(demoMessage(fromResponse(envelope('unavailable'), res(503)))).toBeNull()
    expect(
      demoMessage(fromResponse(envelope('forbidden', { reason: 'demo_full' }), res(403))),
    ).toBeNull()
  })
})

/**
 * The nightly Stryker survivors of #196 in this file: every branch below had a mutation that no
 * test noticed, because the tests above only ever reached `fromResponse` with an envelope or with
 * one of the statuses an AI draft or a mail link answers.
 */
describe('the rest of the error model', () => {
  /** Mutation: `this.name = 'ApiError'` -> `''` -> the first assertion fails. */
  it('names itself, for a log line and a stack trace', () => {
    expect(new ApiError({ status: 400, code: 'bad_request', message: 'x' }).name).toBe('ApiError')
  })

  /**
   * Mutations: `this.code !== 'validation_failed' || ...` -> `false` or `&&` -> a bad_request
   * with a list for details hands that list out as field errors; drop the `.filter` or any of its
   * four conditions -> the junk entries come through (or `'field' in 'str'` throws).
   */
  it('reads field errors only off a validation_failed, and only the well-formed ones', () => {
    const list = [{ field: 'name', message: 'too long' }]
    expect(fromResponse(envelope('bad_request', list), res(400)).fieldErrors()).toEqual([])
    const junk = [
      'name is too long',
      null,
      { field: 'name' },
      { message: 'too long' },
      { field: 'tags[0]', message: 'too long' },
    ]
    expect(fromResponse(envelope('validation_failed', junk), res(422)).fieldErrors()).toEqual([
      { field: 'tags[0]', message: 'too long' },
    ])
    // Not an array at all: nothing to filter, and nothing thrown.
    expect(
      fromResponse(envelope('validation_failed', { field: 'name' }), res(422)).fieldErrors(),
    ).toEqual([])
  })

  /** Mutation: `typeof d === 'object'` -> `true` in `objectDetail` -> a string comes back. */
  it('reads object details only when they are an object', () => {
    expect(fromResponse(envelope('not_found', 'no such item'), res(404)).objectDetail()).toBeNull()
    expect(fromResponse(envelope('not_found', null), res(404)).objectDetail()).toBeNull()
    expect(fromResponse(envelope('not_found', ['a']), res(404)).objectDetail()).toBeNull()
  })

  /** Mutation: `envelope?.error` -> `envelope.error` -> a body openapi-fetch left null throws. */
  it('survives a body that is not there at all', () => {
    const e = fromResponse(null, res(500))
    expect(e.code).toBe('internal')
    expect(e.message).toBe('Something went wrong on the server.')
  })

  /**
   * One row per arm of `fallbackCode` and `defaultMessage` that nothing else reached. Mutations:
   * any arm's condition -> `false`, or its code -> `''`; `status === 408 || status === 504` ->
   * `&&`; `status >= 500` -> `> 500`, `< 500` or either constant; the `timeout` or `internal`
   * message -> `''`; the default message template -> `` ` ``.
   */
  it.each([
    [401, 'unauthorized', 'The request failed (401).'],
    [403, 'forbidden', 'The request failed (403).'],
    [404, 'not_found', 'The request failed (404).'],
    [408, 'timeout', 'That took too long.'],
    [504, 'timeout', 'That took too long.'],
    [413, 'payload_too_large', 'The request failed (413).'],
    [415, 'unsupported_media_type', 'The request failed (415).'],
    [500, 'internal', 'Something went wrong on the server.'],
    [599, 'internal', 'Something went wrong on the server.'],
    [418, 'bad_request', 'The request failed (418).'],
    [499, 'bad_request', 'The request failed (499).'],
  ])('reads a bare %i as %s', (status, code, message) => {
    const e = fromResponse('<html>error</html>', res(status))
    expect(e.code).toBe(code)
    expect(e.message).toBe(message)
    expect(e.status).toBe(status)
  })

  /** Mutation: `Number.isFinite(n) ? n : null` -> `n` -> a Retry-After of "soon" reads NaN. */
  it('reads no Retry-After as null, and a malformed one too', () => {
    expect(fromResponse(envelope('unavailable'), res(503)).retryAfter).toBeNull()
    expect(
      fromResponse(envelope('unavailable'), res(503, { 'retry-after': 'soon' })).retryAfter,
    ).toBeNull()
  })

  /**
   * Mutations: `typeof e === 'string'` -> `true`, `false` or `!==`, or either message -> `''`
   * -> a thrown string loses its words, or a thrown number reads as one.
   */
  it('keeps the words of a thrown string and replaces anything else', () => {
    expect(toApiError('the photo was too big').message).toBe('the photo was too big')
    expect(toApiError(42).message).toBe('The network request failed.')
    expect(toApiError(undefined).code).toBe('network')
  })

  /** Mutations: any of the `timeout`, `bad_gateway`, `internal` arms -> `false` or `''`. */
  it.each(['timeout', 'unavailable', 'bad_gateway', 'internal', 'network'] as const)(
    'retries %s',
    (code) => {
      expect(isRetryable(new ApiError({ status: 500, code, message: '' }))).toBe(true)
    },
  )

  /**
   * Mutations: the code half of any of the four rules in `demoMessage` -> `true` -> a demo reason
   * under the wrong code, or a start refused for another reason, reads as that sentence.
   */
  it('reads a demo reason only under its own code', () => {
    expect(
      demoMessage(fromResponse(envelope('unavailable', { reason: 'demo_disabled' }), res(503))),
    ).toBeNull()
    expect(
      demoMessage(fromResponse(envelope('forbidden', { reason: 'demo_busy' }), res(403))),
    ).toBeNull()
    expect(
      demoMessage(
        fromResponse(envelope('forbidden', { reason: 'ai_allowance_used' }), res(403)),
        true,
      ),
    ).toBeNull()
  })
})
