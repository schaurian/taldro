import { describe, expect, it } from 'vitest'

import indexHtml from '../index.html?raw'

describe('index.html', () => {
  // Link-preview crawlers (Slack, iMessage, Facebook) resolve og:image on their own and many of them
  // do not resolve a relative path against the page, so the image only shows when it is absolute.
  it('names an absolute https og:image', () => {
    const doc = new DOMParser().parseFromString(indexHtml, 'text/html')
    const image = doc.querySelector('meta[property="og:image"]')?.getAttribute('content')
    expect(image).toBe('https://ui.taldro.com/opengraph.png')
  })
})
