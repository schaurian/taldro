import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll, vi } from 'vitest'

import { server } from './server'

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
vi.stubGlobal('IntersectionObserver', NoopObserver)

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
