import { describe, expect, it } from 'vitest'

import { validateNext } from './router'

/**
 * `?next=` is attacker-controlled: anyone can mail a link to /signin?next=…, and whatever
 * survives this function is where the browser lands the moment the reader's password works.
 * The table is the security boundary, so every shape that a browser resolves off-site belongs
 * in it -- including `/\`, which the WHATWG URL parser reads as `//` for http(s).
 */
describe('validateNext', () => {
  const accepted: [string, string][] = [
    ['/inv/x', '/inv/x'],
    ['/inv/x?tab=items#top', '/inv/x?tab=items#top'],
    // Same origin, spelled absolutely: kept, but handed back as a path, because that is what
    // the router can match.
    ['http://localhost/inv/x', '/inv/x'],
  ]
  it.each(accepted)('keeps %s as %s', (next, expected) => {
    expect(validateNext({ next })).toEqual({ next: expected })
  })

  const rejected: string[] = [
    // Protocol-relative: the browser reads this as https://evil.example.
    '//evil.example',
    // And so is this one: for a special scheme the parser treats `\` as `/`.
    '/\\evil.example',
    // These pass the origin check -- they *are* same-origin inputs -- and normalise to a
    // pathname that starts with `//`, i.e. back to a protocol-relative reference. `..` pops a
    // segment and leaves an empty one behind, `.` drops itself, and the parser percent-decodes
    // `%2e` to `.` before doing either. Handing any of them on is handing on another host.
    '/..//evil.example',
    '/.//evil.example',
    '/%2e%2e//evil.example',
    '/a/../..//evil.example',
    '/../\\evil.example',
    'https://evil.example',
    'javascript:1',
    'data:text/html,<script>alert(1)</script>',
    '',
  ]
  it.each(rejected)('drops %s', (next) => {
    expect(validateNext({ next })).toEqual({})
  })

  it('drops anything that is not a string', () => {
    expect(validateNext({})).toEqual({})
    expect(validateNext({ next: 42 })).toEqual({})
    expect(validateNext({ next: ['/inv/x'] })).toEqual({})
    expect(validateNext({ next: null })).toEqual({})
  })

  it('never returns a value that names another host', () => {
    // The property behind the table: whatever comes back resolves to this origin, whatever the
    // input was. A future rewrite that reintroduces prefix matching fails here.
    for (const next of [...rejected, ...accepted.map(([input]) => input), '/%2F%2Fevil.example']) {
      const out = validateNext({ next })
      if (out.next === undefined) continue
      // Asserted before the URL round-trip, and not only because it is the same statement: a
      // leading `//` is a host, and `new URL('///evil.example', base)` *throws* (empty host on a
      // special scheme) instead of reporting the wrong origin, which would read as a broken test
      // rather than as the hole it is.
      expect(out.next.startsWith('//'), `${next} -> ${out.next} names a host`).toBe(false)
      expect(new URL(out.next, window.location.origin).origin).toBe(window.location.origin)
    }
  })
})
