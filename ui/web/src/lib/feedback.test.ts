import { describe, expect, it } from 'vitest'

import { FEEDBACK_ADDRESS, errorDetails, feedbackMailto, scrub, scrubRoute } from '@/lib/feedback'

/** The query of a mailto, decoded the way a mail app reads it. */
function mailParts(href: string): { to: string; subject: string; body: string } {
  const [scheme, rest] = href.split(':', 2) as [string, string]
  expect(scheme).toBe('mailto')
  const [to, query] = rest.split('?', 2) as [string, string]
  const params = Object.fromEntries(
    query.split('&').map((pair) => {
      const [k, v] = pair.split('=', 2) as [string, string]
      return [k, decodeURIComponent(v)]
    }),
  )
  return { to, subject: params['subject'] ?? '', body: params['body'] ?? '' }
}

describe('feedbackMailto', () => {
  // Mutation: drop the `Version:` line (or the platform) from the body -> red.
  it('writes to taldro@schauer.to with the subject and the version and platform in the body', () => {
    const { to, subject, body } = mailParts(feedbackMailto('0.21.0', 'web (Firefox 140)'))
    expect(to).toBe(FEEDBACK_ADDRESS)
    expect(FEEDBACK_ADDRESS).toBe('taldro@schauer.to')
    expect(subject).toBe('taldro feedback')
    expect(body).toContain('Version: 0.21.0')
    expect(body).toContain('Platform: web (Firefox 140)')
  })

  // Mutation: build the query with `URLSearchParams` -> a space becomes `+`, which mail apps show.
  it('encodes a space as %20, never as +', () => {
    const href = feedbackMailto('1.0.0', 'web (a b)')
    expect(href).not.toContain('+')
    expect(href).toContain('taldro%20feedback')
  })
})

describe('scrub', () => {
  // Mutation: drop any one of the three replacements -> red.
  it('replaces ids, email addresses and quoted values', () => {
    const out = scrub(
      'Item "Grandma\'s ring" in 0192f6a4-7e1b-7c3d-9a8e-1f2e3d4c5b6a not found for anna@example.com',
    )
    expect(out).not.toContain('Grandma')
    expect(out).not.toContain('0192f6a4')
    expect(out).not.toContain('anna@example.com')
    expect(out).toContain('not found for <email>')
  })

  it('drops ids from a route', () => {
    expect(scrubRoute('/inv/0192f6a4-7e1b-7c3d-9a8e-1f2e3d4c5b6a/items')).toBe('/inv/<id>/items')
  })
})

describe('errorDetails', () => {
  // Mutation: leave the message or the stack unscrubbed -> the item name reaches the clipboard.
  it('names the version, route and error, and keeps the data out of message and stack', () => {
    const error = new TypeError('cannot read "Winter jacket"')
    error.stack =
      'TypeError: cannot read "Winter jacket"\n    at ItemPage (/assets/index-abc.js:1:2)'
    const text = errorDetails({
      version: '0.21.0',
      platform: 'web (test)',
      route: '/inv/0192f6a4-7e1b-7c3d-9a8e-1f2e3d4c5b6a',
      error,
    })
    expect(text).toContain('taldro 0.21.0')
    expect(text).toContain('Platform: web (test)')
    expect(text).toContain('Route: /inv/<id>')
    expect(text).toContain('Error: TypeError: cannot read "…"')
    expect(text).toContain('at ItemPage (/assets/index-abc.js:1:2)')
    expect(text).not.toContain('Winter jacket')
  })
})
