import { describe, expect, it } from 'vitest'

import { ApiError, ERROR_CODES, fromResponse, isRetryable, toApiError } from './errors'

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
    expect(e.code).toBe('unavailable')
    expect(e.requestId).toBe('edge-9')
    expect(e.message).toContain('busy')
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
