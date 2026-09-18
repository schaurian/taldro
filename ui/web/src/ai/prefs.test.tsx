import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { AUTO_DRAFT_KEY, readAutoDraft, useAutoDraft, writeAutoDraft } from '@/ai/prefs'

afterEach(() => {
  // Restore FIRST: the last test replaces the `localStorage` getter with a stub that throws and
  // has no `clear`, and an unrestored spy would make this hook fail rather than the test it
  // belongs to.
  vi.restoreAllMocks()
  window.localStorage.clear()
})

describe('the automatic-draft preference', () => {
  /**
   * Default on, which is the spec's "default on when the server has AI". Nothing stored is not
   * "off": a first visit drafts, and turning it off is the thing that has to be remembered.
   * Mutation: `return stored ?? false` in `useAutoDraft` -> the first assertion fails.
   */
  it('is on until somebody turns it off', () => {
    expect(readAutoDraft()).toBeNull()
    const { result } = renderHook(() => useAutoDraft())
    expect(result.current[0]).toBe(true)
  })

  /**
   * It is a per-browser UI preference and lives where the app already keeps one -- beside
   * `taldro.lastInventory`. No token and no server state is in page storage; a boolean about
   * this browser's own behaviour is neither.
   * Mutation: drop the `writeAutoDraft` call from the setter -> `readAutoDraft()` is null.
   */
  it('remembers the choice across mounts, under its own key', () => {
    const { result, unmount } = renderHook(() => useAutoDraft())
    act(() => result.current[1](false))
    expect(result.current[0]).toBe(false)
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('off')
    unmount()

    const again = renderHook(() => useAutoDraft())
    expect(again.result.current[0]).toBe(false)
    act(() => again.result.current[1](true))
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('on')
  })

  /**
   * Two mounted readers agree. The switch lives on the account page and the reader of it lives
   * on the create form, so they are never on screen together today -- but a store with no
   * subscription is a bug that only shows up the first time they are.
   */
  it('tells every reader at once', () => {
    const a = renderHook(() => useAutoDraft())
    const b = renderHook(() => useAutoDraft())
    act(() => a.result.current[1](false))
    expect(b.result.current[0]).toBe(false)
  })

  /**
   * A private window can make every `localStorage` access throw, and the same access is what
   * the home route already wraps. A preference that cannot be stored must not take the page
   * down with it -- and must not claim to have been stored either: the reader snaps back to the
   * default, which is exactly what the next page load would show.
   * Mutation: remove the try/catch from `readAutoDraft` -> this test throws inside the hook.
   */
  it('survives a browser that refuses to remember anything', () => {
    const throwing = {
      getItem() {
        throw new Error('SecurityError')
      },
      setItem() {
        throw new Error('SecurityError')
      },
    }
    vi.spyOn(window, 'localStorage', 'get').mockReturnValue(throwing as unknown as Storage)

    expect(readAutoDraft()).toBeNull()
    expect(() => writeAutoDraft(false)).not.toThrow()
    const { result } = renderHook(() => useAutoDraft())
    expect(result.current[0]).toBe(true)
    act(() => result.current[1](false))
    expect(result.current[0]).toBe(true)
  })
})
