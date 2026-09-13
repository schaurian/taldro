import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll } from 'vitest'

import { server } from './server'

/**
 * A global jsdom does not implement, written onto `window` for the whole run. See the note on
 * `matchMedia` below for why this is not `vi.stubGlobal`.
 */
function define(name: string, value: unknown): void {
  Object.defineProperty(window, name, { value, configurable: true, writable: true })
}

/**
 * jsdom 27 has `HTMLDialogElement` and reflects `open`, but implements none of `show()`,
 * `showModal()` or `close()`. The polyfill is the part of the spec a test can observe -- the
 * `open` attribute and the `close` event -- so a component that opens a real modal in a browser
 * is still exercised here. Modality, the focus trap and the inert backdrop are the platform's
 * and are verified in a browser (task 12's accessibility pass), never in jsdom.
 */
const dialogProto = window.HTMLDialogElement.prototype as unknown as {
  showModal?: () => void
  close?: () => void
}
if (typeof dialogProto.showModal !== 'function') {
  dialogProto.showModal = function showModal(this: HTMLDialogElement) {
    this.setAttribute('open', '')
  }
  dialogProto.close = function close(this: HTMLDialogElement) {
    this.removeAttribute('open')
    this.dispatchEvent(new Event('close'))
  }
}

/**
 * What Mantine needs from a DOM and jsdom does not implement.
 *
 * `matchMedia` is read by `MantineProvider`'s colour-scheme manager (the app follows the system
 * by default) and by every `visibleFrom`/`hiddenFrom` breakpoint hook; `ResizeObserver` by
 * `ScrollArea` and by `AppShell`'s layout; `scrollIntoView` by anything that moves focus into a
 * list. None of them has a jsdom implementation at all, so without these the first Mantine
 * component to mount throws a TypeError that has nothing to do with the test.
 *
 * The media query always answers "no match", which is the correct answer here: jsdom has no
 * viewport, and "no match" makes every breakpoint query resolve to the mobile-first base -- so
 * what the suite exercises is the phone layout, which is the one this app is designed for.
 */
/**
 * Assigned onto `window`, NOT via `vi.stubGlobal`.
 *
 * `stubGlobal` records the previous value and hands it back on `vi.unstubAllGlobals()` -- and
 * three test files call that in an `afterEach` to undo stubs of their own. For a global that
 * jsdom never had, "hand back the previous value" means "delete it": every test after the first
 * in those files lost `matchMedia` and died inside `MantineProvider`'s colour-scheme effect, in
 * a stack that named neither the stub nor the `afterEach`. A plain assignment cannot be unstubbed
 * and is what a permanent environment fixture should have been in the first place.
 */
const media = (query: string): MediaQueryList =>
  ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  }) as unknown as MediaQueryList

class NoopResizeObserver implements ResizeObserver {
  disconnect() {}
  observe() {}
  unobserve() {}
}

define('matchMedia', media)
define('ResizeObserver', NoopResizeObserver)

if (typeof window.Element.prototype.scrollIntoView !== 'function') {
  window.Element.prototype.scrollIntoView = function scrollIntoView() {}
}

/**
 * jsdom has no `IntersectionObserver`, and the item list observes a sentinel to load the next
 * page on scroll. A stub that never fires is exactly right: nothing in jsdom scrolls, and every
 * test drives pagination through the "Load more" button -- which is the keyboard path, the one
 * that has to work, and the one a sentinel can never be a substitute for.
 *
 * Module scope rather than a `beforeEach`: `restoreMocks: true` does not undo `stubGlobal`, so
 * one stub covers the whole run and the real code path runs unchanged.
 */
class NoopObserver implements IntersectionObserver {
  readonly root = null
  readonly rootMargin = ''
  readonly scrollMargin = ''
  readonly thresholds: readonly number[] = []
  disconnect() {}
  observe() {}
  unobserve() {}
  takeRecords(): IntersectionObserverEntry[] {
    return []
  }
}
define('IntersectionObserver', NoopObserver)

// `onUnhandledRequest: 'error'` is deliberate: a screen that reaches an endpoint nobody stubbed
// is a screen calling something it should not, and that should fail loudly rather than hang.
beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  server.resetHandlers()
  cleanup()
  // The home route remembers the last inventory in localStorage, and jsdom keeps one store per
  // test FILE. Without this, a test that visits an inventory decides where `/` lands in the next
  // test in the same file.
  window.localStorage.clear()
})
afterAll(() => server.close())
