import { render as rtlRender } from '@testing-library/react'
import type { RenderOptions } from '@testing-library/react'
import type { ReactElement } from 'react'

import { AppProviders } from '@/components/Providers'

/**
 * `render` with the app's providers above it, and nothing else.
 *
 * Three helpers, three jobs, and they do not collapse into each other:
 *
 *   `mountAt(href)`        the REAL route tree at a location. The providers come from `App`,
 *                          which is the root route's component. Reach for it when the wiring --
 *                          the route, its search, the nav link -- is what is under test.
 *   `renderWithRouter(n)`  ONE component inside a stub tree, so a screen can be driven without
 *                          registering a route for it. `App` never renders, so this file's
 *                          providers are wired in by hand there.
 *   `render(ui)`           ONE component and no router at all, for the components that link to
 *                          nothing -- `ConfirmDialog`, `PropertiesEditor`, `ImagePicker`.
 *
 * Every Mantine component reads its theme out of `MantineProvider` and throws without one, so a
 * test that renders a Mantine component bare fails on the provider rather than on the thing it
 * is testing. Passed as `wrapper` rather than wrapped around the node, so `rerender` keeps the
 * providers -- the same reason `@testing-library/react` has the option at all.
 */
export function render(ui: ReactElement, options?: Omit<RenderOptions, 'wrapper'>) {
  return rtlRender(ui, { wrapper: AppProviders, ...options })
}
