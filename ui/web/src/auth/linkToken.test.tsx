import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { stripTokenFromUrl, useLinkToken, validateToken } from '@/auth/linkToken'

afterEach(() => {
  window.history.replaceState(null, '', '/')
})

/** Renders the hook's answer, so the test reads what a page would actually be handed. */
function Probe({ raw }: { raw: string | undefined }) {
  const token = useLinkToken(raw)
  return <p>token: {token ?? 'none'}</p>
}

describe('validateToken', () => {
  /**
   * The router JSON-parses every search value, so `?token=42` arrives as the NUMBER 42 -- which
   * would be handed to a `string` prop and posted as the token. Same reasoning as `validateInvite`.
   * Mutation: `return { token: search.token as string }` -> `expect(validateToken({ token: 42 })).toEqual({})`
   * fails with `{ token: 42 }`.
   */
  it('keeps only a non-empty string', () => {
    expect(validateToken({ token: 'abc' })).toEqual({ token: 'abc' })
    expect(validateToken({ token: 42 })).toEqual({})
    expect(validateToken({ token: '' })).toEqual({})
    expect(validateToken({})).toEqual({})
  })
})

describe('useLinkToken', () => {
  /**
   * The rule of the whole feature: a single-use secret must not survive in the address bar, in
   * the browser's history, in a bookmark, or in whatever a person pastes when they ask for help.
   * The other search parameters are not ours to delete, so only `token` goes.
   *
   * Mutation: delete the `useEffect` that calls `stripTokenFromUrl` -> `expect(window.location.search).toBe('?keep=1')`
   * fails, reading `?token=s3cret&keep=1`.
   */
  it('hands the token over once and takes it out of the URL', () => {
    window.history.replaceState(null, '', '/verify?token=s3cret&keep=1')
    render(<Probe raw="s3cret" />)

    expect(screen.getByText('token: s3cret')).toBeInTheDocument()
    expect(window.location.search).toBe('?keep=1')
    expect(window.location.href).not.toContain('s3cret')
    expect(window.location.pathname).toBe('/verify')
  })

  /**
   * Stripping the token makes the router re-read the location and hand the page `undefined` on
   * the very next render. A page that read the search again would lose the token it is about to
   * post, so the hook captures it and never lets go.
   * Mutation: `return raw` instead of the captured state -> `expect(screen.getByText('token: s3cret'))`
   * after the rerender fails, finding "token: none".
   */
  it('keeps the captured token after the URL stops carrying it', () => {
    window.history.replaceState(null, '', '/reset?token=s3cret')
    const { rerender } = render(<Probe raw="s3cret" />)
    rerender(<Probe raw={undefined} />)
    expect(screen.getByText('token: s3cret')).toBeInTheDocument()
  })

  /**
   * Nothing to strip is not an error, and a URL with no token is left exactly as it was.
   * Mutation: call `replaceState` unconditionally -> harmless here, which is why the assertion
   * is on the SEARCH STRING rather than on a spy: `?keep=1` must survive byte for byte.
   */
  it('leaves a URL that carries no token alone', () => {
    window.history.replaceState(null, '', '/forgot?keep=1')
    stripTokenFromUrl()
    expect(window.location.search).toBe('?keep=1')
  })

  /**
   * The secret is never written anywhere a log scraper can find it. `console` is the one surface
   * a component can reach without asking, so it is the one this pins.
   * Mutation: add `console.warn('link token', token)` to `useLinkToken` -> the loop over the four
   * spies fails on `expect(JSON.stringify(call)).not.toContain('s3cret')`.
   */
  it('never writes the token to the console', () => {
    const spies = (['log', 'info', 'warn', 'error'] as const).map((m) =>
      vi.spyOn(console, m).mockImplementation(() => {}),
    )
    window.history.replaceState(null, '', '/verify?token=s3cret')
    render(<Probe raw="s3cret" />)
    for (const spy of spies) {
      for (const call of spy.mock.calls) {
        expect(JSON.stringify(call)).not.toContain('s3cret')
      }
    }
  })
})
