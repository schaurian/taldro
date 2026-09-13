import { MantineProvider } from '@mantine/core'
import type { ReactNode } from 'react'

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
 * `defaultColorScheme="auto"` is the ask: follow the system, and remember an explicit choice in
 * localStorage once one is made. There is no toggle in the UI today; `auto` is what a phone
 * switching to dark at sunset needs, and it needs nothing from us.
 */
export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <MantineProvider
      theme={theme}
      cssVariablesResolver={cssVariablesResolver}
      defaultColorScheme="auto"
    >
      {children}
    </MantineProvider>
  )
}
