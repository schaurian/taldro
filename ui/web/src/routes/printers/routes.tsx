import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import '@/styles/printers.css'

import { DemoGate } from '@/demo/DemoLock'

import { PrintersPage } from './PrintersPage'

/** `/inv/$inv/printers` (#420): under the inventory route, which supplies the caps. */
export function printerRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [
    createRoute({
      getParentRoute: () => parent,
      path: '/printers',
      // A demo pairs no printer (spec D7): every route behind this page refuses there.
      component: () => (
        <DemoGate>
          <PrintersPage />
        </DemoGate>
      ),
    }),
  ] as const
}
