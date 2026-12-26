import { isRedirect } from '@tanstack/react-router'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { requireSignedIn } from '@/auth/guard'
import { validateInvite, validateNext } from '@/routes/auth/routes'
import { validateGone } from '@/routes/inventories/routes'
import { envelope, user } from '../test/fixtures'
import { base } from '../test/handlers'
import { server } from '../test/server'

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

/**
 * The guard every signed-in route uses from task 4 on. It runs in `beforeLoad`, outside React,
 * so a mistake here is a route that renders for a signed-out reader rather than a hook that
 * throws visibly.
 */
describe('requireSignedIn', () => {
  it('returns the user and leaves it under the key the shell reads', async () => {
    const qc = makeQueryClient()
    await expect(requireSignedIn(qc, '/inv/x')).resolves.toMatchObject({ email: user.email })
    // The same key `useSession` uses: a guarded navigation must not cost a second /me.
    expect(qc.getQueryData(qk.me())).toMatchObject({ email: user.email })
  })

  /**
   * Web audit 2026-12-25, #6: `/server` arrived after the first paint and the verification banner
   * and the AI boxes it decides pushed the screen down. The guard warms it with `/me`, and a
   * failure there does not block. Mutation: drop the `qk.server()` half of the `Promise.all` ->
   * the cache is empty. Mutation: drop its `.catch` -> the 404 rejects the guard.
   */
  it('warms /server alongside /me, and never fails on it', async () => {
    const qc = makeQueryClient()
    await requireSignedIn(qc, '/inv/x')
    expect(qc.getQueryData(qk.server())).toBeDefined()

    server.use(
      http.get(`${base}/server`, () =>
        // Not a retryable status, so the test does not sit through the client's backoff.
        HttpResponse.json(envelope('not_found', 'gone'), { status: 404 }),
      ),
    )
    const cold = makeQueryClient()
    await expect(requireSignedIn(cold, '/inv/x')).resolves.toMatchObject({ email: user.email })
  })

  it('redirects to /signin carrying the href it was guarding', async () => {
    server.use(
      http.get(`${base}/me`, () =>
        HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
      ),
    )
    const qc = makeQueryClient()
    // `redirect()` builds a 307 `Response` and hangs the navigation it wants off `.options`,
    // so the assertion has to look there rather than at the thrown value's own properties.
    const thrown: unknown = await requireSignedIn(qc, '/inv/x?tab=items').then(
      () => null,
      (e: unknown) => e,
    )
    expect(isRedirect(thrown)).toBe(true)
    expect((thrown as { options: unknown }).options).toMatchObject({
      to: '/signin',
      search: { next: '/inv/x?tab=items' },
    })
  })
})

/**
 * `?invite=` prefills the register form and is posted as `invite_code`. The router JSON-parses
 * search values, so this has to refuse a value that is not a string at all -- and, like
 * `validateNext`, it runs again inside the route's component, because a `validateSearch` cannot
 * remove a key from the match (see the comment in router.tsx and router.navigation.test.tsx).
 */
describe('validateInvite', () => {
  it('keeps a non-empty string', () => {
    expect(validateInvite({ invite: 'kx7f2p9q' })).toEqual({ invite: 'kx7f2p9q' })
  })

  it.each([{ invite: '' }, { invite: 42 }, { invite: ['a'] }, { invite: null }, {}])(
    'drops %o',
    (search) => {
      expect(validateInvite(search)).toEqual({})
    },
  )
})

/**
 * `?gone=` is written by the inventory route's own redirect, but anyone can type it. It only
 * says why the list is being shown, so the worst a forged value can do is print a sentence --
 * which is still a sentence the reader did not earn, so nothing but `true` produces one.
 */
describe('validateGone', () => {
  it('keeps the flag the redirect writes', () => {
    expect(validateGone({ gone: true })).toEqual({ gone: true })
  })

  // `{ gone: 1 }` leads this table because it is what a hand-typed `?gone=1` actually parses to:
  // the search parser reads JSON, so the value is the number. The string `'1'` used to be
  // accepted here and could only ever have arrived as `?gone=%221%22`, which nothing writes.
  it.each([{ gone: 1 }, { gone: 'bogus' }, { gone: 0 }, { gone: false }, { gone: null }, {}])(
    'drops %o',
    (search) => {
      expect(validateGone(search)).toEqual({})
    },
  )
})
