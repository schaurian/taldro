import { describe, expect, it } from 'vitest'

import { router } from '@/router'

import viteConfig from '../vite.config'

describe('the shipped build', () => {
  /**
   * Web audit 2026-12-25, #1: Back to the item list landed at the top of a 28 000 px list. The
   * browser check (Back returns to the same offset with 490 items) is in the PR; jsdom has no
   * layout to scroll, so this pins the switch. Mutation: drop `scrollRestoration: true` -> red.
   */
  it('restores the scroll position on Back', () => {
    expect(router.options.scrollRestoration).toBe(true)
  })

  /**
   * Web audit #15: `rust-embed` serves everything in `dist`, so source maps there are public.
   * Mutation: `sourcemap: true` (or `'hidden'`, which still writes the files) -> red.
   */
  it('writes no source maps into dist', () => {
    expect(viteConfig.build?.sourcemap).toBe(false)
  })
})
