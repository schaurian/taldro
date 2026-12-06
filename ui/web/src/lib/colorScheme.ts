import { localStorageColorSchemeManager } from '@mantine/core'
import type { MantineColorScheme } from '@mantine/core'

import { anchors } from '@/theme'

/**
 * The reader's appearance choice (docs/design/monochrome.md, section 9): System, Light or Dark,
 * kept in `localStorage["theme"]` as Mantine's own `auto` / `light` / `dark`.
 *
 * `public/theme-init.js` reads the same key before the bundle loads, so a forced scheme is on the
 * page from the first paint -- it is an external file because `script-src 'self'` blocks an
 * inline one. Keep the key and the values in step with it.
 */
export const THEME_STORAGE_KEY = 'theme'

export const colorSchemeManager = localStorageColorSchemeManager({ key: THEME_STORAGE_KEY })

/**
 * The browser chrome follows the choice too. The two `theme-color` metas in `index.html` each
 * carry a media query; a forced scheme writes its page colour into both, and System puts each
 * back to the colour its query names.
 */
export function applyThemeColor(scheme: MantineColorScheme): void {
  for (const meta of document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')) {
    const media = meta.getAttribute('media') ?? ''
    const own = media.includes('dark') ? anchors.dark.background : anchors.light.background
    meta.content =
      scheme === 'auto'
        ? own
        : scheme === 'dark'
          ? anchors.dark.background
          : anchors.light.background
  }
}
