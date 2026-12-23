import { BUSY_NOW, FULL_TODAY, NOT_IN_DEMO, TOO_MANY } from '@/demo/demoCopy'

import type { ErrorBody, FieldErrorDto } from './types'

export const ERROR_CODES = [
  'bad_request',
  'unauthorized',
  'invalid_credentials',
  'forbidden',
  'not_found',
  'email_taken',
  'tag_taken',
  // Both 409s, both about the number/tag namespace. Without them here `isApiErrorCode` rejects
  // the code, `fromResponse` falls back to `bad_request` for the 409, and every screen that
  // branches on the code renders a generic banner instead of the sentence it has for the case.
  'number_retired',
  'numbers_exhausted',
  'cycle',
  'last_owner',
  'not_trashed',
  'invite_expired',
  // A 410 whose body IS the envelope: a reset or verification link that has expired
  // (`details.reason = "token_expired"`) or has already been used (`token_used`). Without it
  // here `isApiErrorCode` rejects the code, `fromResponse` falls back to `bad_request`, and the
  // page that has a sentence for each of the two renders "The request failed (410)." instead.
  'gone',
  'payload_too_large',
  'unsupported_media_type',
  'validation_failed',
  // The mail cooldown and the per-IP limit. `details.retry_after_seconds` says how long, and
  // `isRetryable` must never say yes to it: the API has already said the answer is "wait".
  'rate_limited',
  // The 502 the AI provider's own failure answers. Without it here `isApiErrorCode` rejects the
  // code and `fromResponse` guessed `unavailable` -- which `isRetryable` says to retry, and a
  // provider that just broke is not a moment that a retry fixes on its own.
  'bad_gateway',
  // The 501 a route answers between the contract that publishes it and the PR that implements
  // it. Without it here `isApiErrorCode` rejects the code, `fallbackCode(501)` returns
  // `internal`, and `isRetryable` says yes -- so a client would retry a route that will answer
  // 501 every time. It is deliberately absent from `isRetryable`: nothing about a 501 is a
  // moment that passes.
  'not_implemented',
  // A 409 of its own, because "you already have a token called that" belongs on the name field
  // and `email_taken` and `tag_taken` are the same status about entirely different things.
  'token_name_taken',
  // The generic 409, with a `details.reason` (label printing: no_printer, print_queue_full, ...).
  // Without it here `isApiErrorCode` rejects the code, `fromResponse` falls back to
  // `bad_request` for the 409, and "no printer" reads as a malformed request. `fallbackCode`
  // deliberately maps no status to it: a 409 without the envelope did not come from the API.
  'conflict',
  // Receipts (#377): a PDF without a text layer, a 422 of its own. Without it here the page
  // could not tell "photograph it instead" from any other refusal.
  'receipt_no_text',
  // Ask actions (#460): two 409s about one proposal. `proposal_closed` -- confirmed, cancelled,
  // expired or undone already; `proposal_stale` -- something changed since, with the fresh view in
  // `details.proposal`. Without them here both fall back to `bad_request` and the card could not
  // tell "read it again" from "it is over".
  'proposal_closed',
  'proposal_stale',
  'timeout',
  'unavailable',
  'internal',
] as const

export type ApiErrorCode = (typeof ERROR_CODES)[number]
export type ErrorCode = ApiErrorCode | 'network'

function isApiErrorCode(v: unknown): v is ApiErrorCode {
  // `includes` already answers false for anything that is not one of the strings; a `typeof`
  // guard in front of it was a condition no test could tell from `true`.
  return (ERROR_CODES as readonly unknown[]).includes(v)
}

export interface ApiErrorInit {
  status: number
  code: ErrorCode
  message: string
  detail?: unknown
  requestId?: string | null
  retryAfter?: number | null
}

/**
 * The one error shape the whole UI handles. Branch on `code`, never on `status`: 409 alone
 * covers email_taken, tag_taken, cycle, last_owner and not_trashed, and invite_expired is a 410.
 */
export class ApiError extends Error {
  readonly status: number
  readonly code: ErrorCode
  readonly detail: unknown
  readonly requestId: string | null
  readonly retryAfter: number | null

  constructor(init: ApiErrorInit) {
    super(init.message)
    this.name = 'ApiError'
    this.status = init.status
    this.code = init.code
    this.detail = init.detail ?? null
    this.requestId = init.requestId ?? null
    this.retryAfter = init.retryAfter ?? null
  }

  /** `details` as FieldError[] for a validation_failed, `[]` for anything else. */
  fieldErrors(): FieldErrorDto[] {
    if (this.code !== 'validation_failed' || !Array.isArray(this.detail)) return []
    return this.detail.filter(
      (d): d is FieldErrorDto =>
        typeof d === 'object' && d !== null && 'field' in d && 'message' in d,
    )
  }

  /**
   * `details` as a record, for tag_taken / number_retired / last_owner / not_found. `null`
   * otherwise.
   */
  objectDetail(): Record<string, unknown> | null {
    // `typeof null` is 'object', and null is the answer for it anyway.
    const d = this.detail
    return typeof d === 'object' && !Array.isArray(d) ? (d as Record<string, unknown> | null) : null
  }
}

function retryAfterOf(res: Response): number | null {
  // No header reads as `String(null)`, which parses as NaN like any other malformed value.
  const n = Number.parseInt(String(res.headers.get('retry-after')), 10)
  return Number.isFinite(n) ? n : null
}

/**
 * Builds an ApiError from a non-2xx response. `body` is whatever openapi-fetch parsed, which for
 * a 503 behind a proxy, or a 502 from an ingress, may not be the API envelope at all.
 */
export function fromResponse(body: unknown, res: Response): ApiError {
  const envelope = body as Partial<ErrorBody> | null | undefined
  const err = envelope?.error
  const code = isApiErrorCode(err?.code) ? err.code : fallbackCode(res.status)
  return new ApiError({
    status: res.status,
    code,
    message: err?.message ?? defaultMessage(code, res.status),
    detail: err?.details ?? null,
    requestId: err?.request_id ?? res.headers.get('x-request-id'),
    retryAfter: retryAfterOf(res),
  })
}

/** Only for a body the API did not write: an ingress 502, a 504, an HTML error page. */
function fallbackCode(status: number): ApiErrorCode {
  if (status === 401) return 'unauthorized'
  if (status === 403) return 'forbidden'
  if (status === 404) return 'not_found'
  if (status === 408 || status === 504) return 'timeout'
  if (status === 413) return 'payload_too_large'
  if (status === 415) return 'unsupported_media_type'
  // 502 and 503 are not the same thing and must not fall into one bucket: 503 is capacity and
  // carries `Retry-After`, 502 is something upstream that broke.
  if (status === 502) return 'bad_gateway'
  if (status === 503) return 'unavailable'
  // Only for a body the API did not write. The API's own 410 and 429 carry their codes in the
  // envelope; an ingress or a proxy answering either would otherwise land in `bad_request`,
  // which is the one bucket with no sentence anywhere in this app.
  if (status === 410) return 'gone'
  if (status === 429) return 'rate_limited'
  if (status >= 500) return 'internal'
  return 'bad_request'
}

function defaultMessage(code: ApiErrorCode, status: number): string {
  switch (code) {
    case 'unavailable':
      return 'taldro is busy. Try again in a moment.'
    case 'timeout':
      return 'That took too long.'
    case 'internal':
      return 'Something went wrong on the server.'
    case 'gone':
      return 'That link is no longer valid.'
    case 'rate_limited':
      return 'Too many requests. Try again in a moment.'
    case 'bad_gateway':
      return 'taldro could not reach something it needs. Try again in a moment.'
    default:
      return `The request failed (${status}).`
  }
}

/** Turns any thrown value into an ApiError. Never throws. */
export function toApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e
  const message =
    e instanceof Error ? e.message : typeof e === 'string' ? e : 'The network request failed.'
  return new ApiError({ status: 0, code: 'network', message })
}

/**
 * Retry only what a retry can fix. Never a 4xx: the request is wrong, not the moment -- and
 * `rate_limited` is the sharpest case of that, because the API has already said how long is
 * left and an immediate retry is a second refusal.
 */
export function isRetryable(e: ApiError): boolean {
  return (
    e.code === 'network' ||
    e.code === 'timeout' ||
    e.code === 'unavailable' ||
    e.code === 'bad_gateway' ||
    e.code === 'internal'
  )
}

/**
 * The demo's sentences for its refusals (spec D7, D8), or `null` when the error is not one of
 * them. Branches on the code, then on `details.reason`, never on the status:
 *
 *   `forbidden` + `demo_disabled`   any blocked operation  -> NOT_IN_DEMO
 *   `unavailable` + `demo_full`     the day's starts used  -> FULL_TODAY
 *   `unavailable` + `demo_busy`     the live cap           -> BUSY_NOW
 *   `rate_limited`                  only when `startingDemo`: the per-network limit -> TOO_MANY
 *
 * `rate_limited` needs the context because the code alone does not say which limit answered: the
 * mail cooldown and the per-IP limit use it too, and "you have started several demos" under a
 * Resend button would be a lie. The landing passes `startingDemo: true`; nothing else does.
 */
export function demoMessage(e: ApiError, startingDemo = false): string | null {
  const reason = e.objectDetail()?.['reason']
  if (e.code === 'forbidden' && reason === 'demo_disabled') return NOT_IN_DEMO
  if (e.code === 'unavailable' && reason === 'demo_full') return FULL_TODAY
  if (e.code === 'unavailable' && reason === 'demo_busy') return BUSY_NOW
  if (e.code === 'rate_limited' && startingDemo) return TOO_MANY
  return null
}
