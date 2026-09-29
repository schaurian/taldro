import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import '@/styles/printers.css'

import { PrintersPage } from './PrintersPage'

/** `/inv/$inv/printers` (#420): under the inventory route, which supplies the caps. */
export function printerRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({ getParentRoute: () => parent, path: '/printers', component: PrintersPage }),
  ] as const
}
