import { describe, expect, it } from 'vitest'

import themeInit from '../public/theme-init.js?raw'
import indexHtml from '../index.html?raw'

import { anchors, DARK_BASE } from '@/theme'

describe('index.html', () => {
  // Link-preview crawlers (Slack, iMessage, Facebook) resolve og:image on their own and many of them
  // do not resolve a relative path against the page, so the image only shows when it is absolute.
  it('names an absolute https og:image', () => {
    const doc = new DOMParser().parseFromString(indexHtml, 'text/html')
    const image = doc.querySelector('meta[property="og:image"]')?.getAttribute('content')
    expect(image).toBe('https://production.taldro.com/opengraph.png')
  })

  /**
   * The browser chrome's colours cannot read `--dark-base`, so they carry `DARK_BASE` literally.
   * Mutation (D4): change `DARK_BASE` in `theme.ts` and leave these two alone -> fails.
   */
  it('paints the browser chrome in the dark base and the light page colour', () => {
    const doc = new DOMParser().parseFromString(indexHtml, 'text/html')
    const meta = (scheme: string) =>
      doc
        .querySelector(`meta[name="theme-color"][media="(prefers-color-scheme: ${scheme})"]`)
        ?.getAttribute('content')
        ?.toLowerCase()
    expect(meta('dark')).toBe(DARK_BASE)
    expect(meta('light')).toBe(anchors.light.background)
    expect(themeInit).toContain(
      `forced === 'dark' ? '${DARK_BASE}' : '${anchors.light.background}'`,
    )
  })
})
