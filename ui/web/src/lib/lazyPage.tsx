import { Text } from '@mantine/core'
import { Suspense, lazy } from 'react'
import type { ComponentType, ReactElement } from 'react'

/**
 * A screen fetched as its own chunk the first time it is opened (web audit 2026-12-25, #13).
 *
 * The SPA was one 918 KB script, and every visit paid for the receipt reader, the printers page,
 * Ask, the label sheet and the account screens before the item list could paint. A page behind
 * this is a separate file Vite splits off, loaded on the navigation that needs it; the shell, the
 * item screens and everything the first paint uses stay in the main bundle.
 *
 * `load` resolves to the component itself (`import('./X').then((m) => m.X)`), because the pages
 * are named exports and `React.lazy` wants a default one. The fallback is the same words `BootPending` and the screens use while a
 * query is out, so a slow chunk reads as a slow screen rather than as a blank one.
 */
export function lazyPage<P extends object>(
  load: () => Promise<ComponentType<P>>,
): (props: P) => ReactElement {
  const Page = lazy(async () => ({ default: await load() }))
  return function LazyPage(props: P) {
    return (
      <Suspense fallback={<Text>Loading…</Text>}>
        <Page {...props} />
      </Suspense>
    )
  }
}
