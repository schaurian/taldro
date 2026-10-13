import { Tooltip } from '@mantine/core'
import { cloneElement } from 'react'
import type { ReactElement } from 'react'

import { EmptyState } from '@/components/EmptyState'

import { NOT_IN_DEMO } from './demoCopy'
import { useDemo, useDemoPending } from './useDemo'

/**
 * A control for an operation the demo refuses (spec D7): disabled, with the reason on hover and
 * focus, on a demo instance; returned unchanged everywhere else.
 *
 * The span carries the tooltip because a disabled button fires no pointer events, so a tooltip
 * on the button itself would never open. `tabIndex={0}` lets a keyboard reader reach the reason,
 * since the disabled control inside is skipped by Tab.
 */
export function DemoLock({
  children,
}: {
  children: ReactElement<{ disabled?: boolean }>
}): ReactElement {
  const demo = useDemo()
  if (demo === null) return children
  return (
    <Tooltip label={NOT_IN_DEMO} withArrow events={{ hover: true, focus: true, touch: true }}>
      <span tabIndex={0} style={{ display: 'inline-block' }} data-demo-lock="">
        {cloneElement(children, { disabled: true })}
      </span>
    </Tooltip>
  )
}

/**
 * A page that is nothing but a blocked feature (API tokens, printers, a receipt) shows this
 * instead of its content on a demo instance.
 */
export function DemoUnavailable(): ReactElement {
  return <EmptyState title={NOT_IN_DEMO} />
}

/**
 * The route-level form of `DemoUnavailable`: on a demo instance the page is never mounted, so
 * none of its queries -- each of which the API would refuse with `demo_disabled` -- is ever sent.
 */
export function DemoGate({ children }: { children: ReactElement }): ReactElement | null {
  const demo = useDemo()
  // Not mounted until the server has said whether it is a demo: mounting first would send the
  // very request the gate exists to keep back.
  if (useDemoPending()) return null
  return demo === null ? children : <DemoUnavailable />
}
