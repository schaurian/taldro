import { MantineProvider } from '@mantine/core'
import type { ReactNode } from 'react'

import { colorSchemeManager } from '@/lib/colorScheme'
import { cssVariablesResolver, theme } from '@/theme'

/**
 * Everything a taldro component needs above it before it can render.
 *
 * One component rather than a `MantineProvider` written out in three places, because the test
 * harness mounts components without the router or the real root: `App` uses it, `renderWithRouter`
 * uses it, and the handful of tests that render a single component directly use it as a `wrapper`.
 * A component that renders without it throws "MantineProvider was not found in component tree",
 * which is a loud failure rather than a silent unstyled one — that is the point.
 *
 * `defaultColorScheme="auto"` is the ask: follow the system until the reader picks Light or Dark
 * under Account -> Appearance, which `colorSchemeManager` keeps in `localStorage["theme"]` (spec
 * section 9). `public/theme-init.js` applies that choice before the bundle loads.
 */
export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <MantineProvider
      theme={theme}
      cssVariablesResolver={cssVariablesResolver}
      defaultColorScheme="auto"
      colorSchemeManager={colorSchemeManager}
    >
      {children}
    </MantineProvider>
  )
}
