import { afterEach, describe, expect, it } from 'vitest'

import type { ImageWrite } from '@/api/types'
import { dropPhoto, handPhoto, peekPhoto } from '@/ai/photoHandoff'

import { inventory } from '../../test/fixtures'

const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

afterEach(() => {
  dropPhoto()
})

describe('the photograph hand-off', () => {
  /**
   * A READ, not a take: React calls a `useState` initialiser more than once in development, and
   * a read that consumed would hand the photograph to whichever of those calls was discarded.
   */
  it('reads the same photograph as often as it is asked', () => {
    handPhoto(inventory.id, PHOTO)
    expect(peekPhoto(inventory.id)).toEqual(PHOTO)
    expect(peekPhoto(inventory.id)).toEqual(PHOTO)
  })

  /**
   * And it is dropped by the form that read it, so the NEXT visit to the create screen is a
   * blank form rather than a repeat of somebody's last find.
   */
  it('is gone once the form that took it says so', () => {
    handPhoto(inventory.id, PHOTO)
    dropPhoto()
    expect(peekPhoto(inventory.id)).toBeNull()
  })

  /** A find in one inventory cannot seed a create in another. */
  it('belongs to the inventory it was taken in', () => {
    handPhoto(inventory.id, PHOTO)
    expect(peekPhoto('99999999-9999-7999-8999-999999999999')).toBeNull()
    expect(peekPhoto(inventory.id)).toEqual(PHOTO)
  })

  it('answers nothing when no find happened', () => {
    expect(peekPhoto(inventory.id)).toBeNull()
  })

  /**
   * The bytes live in a module variable and nowhere else. `csp-smoke` is what proves this in a
   * real browser under the real policy (MF13); this is the unit-level statement of the same
   * rule, and it is what fails first if somebody "fixes" the reload case with a storage write.
   */
  it('writes the photograph into no page storage', () => {
    handPhoto(inventory.id, PHOTO)
    const stored: string[] = []
    for (const store of [window.localStorage, window.sessionStorage]) {
      for (let i = 0; i < store.length; i += 1) {
        const key = store.key(i) ?? ''
        stored.push(key, store.getItem(key) ?? '')
      }
    }
    expect(stored.join(' ')).not.toContain(PHOTO.base64)
    expect(document.cookie).not.toContain(PHOTO.base64)
  })
})
