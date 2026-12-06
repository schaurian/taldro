/* global window, document */
// Runs before the first paint (docs/design/theme.md, section 9). A blocking EXTERNAL script
// on purpose: the server's CSP is `script-src 'self'`, which refuses an inline one. It applies the
// reader's saved appearance -- `localStorage["theme"]`, written by the Appearance control as
// Mantine's `auto` / `light` / `dark` -- so a forced scheme does not flash the system one first.
// Keep the key and the colours in step with `src/lib/colorScheme.ts` and `src/theme.ts`
// (`DARK_BASE`; `indexHtml.test.ts` holds this file to it).
;(function () {
  var saved = null
  try {
    saved = window.localStorage.getItem('theme')
  } catch {
    // Storage refused (private mode, a blocked cookie policy): follow the system.
  }
  var forced = saved === 'light' || saved === 'dark' ? saved : null
  var scheme =
    forced || (window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light')
  var root = document.documentElement
  root.setAttribute('data-mantine-color-scheme', scheme)
  if (forced) {
    var colour = forced === 'dark' ? '#1a1a1a' : '#ffffff'
    var metas = document.querySelectorAll('meta[name="theme-color"]')
    for (var i = 0; i < metas.length; i++) metas[i].setAttribute('content', colour)
  }
})()
