import { Component } from 'react'
import type { ReactNode } from 'react'

import { ErrorPage } from '@/components/ErrorPage'

interface State {
  error: unknown
  failed: boolean
}

/**
 * The boundary above the router. Every route already has one -- the router's
 * `defaultErrorComponent` catches a loader, a guard or a route component that throws -- but the
 * providers and the router itself sit above every route, and a throw there used to unmount the
 * whole tree into an empty `#root`. This catches it and shows the same `ErrorPage`.
 *
 * A class, because React still has no hook for `componentDidCatch`. Nothing is logged or sent:
 * React prints the error to the console in development, and the page offers "Copy details".
 */
export class AppErrorBoundary extends Component<{ children: ReactNode }, State> {
  override state: State = { error: null, failed: false }

  static getDerivedStateFromError(error: unknown): State {
    return { error, failed: true }
  }

  override render() {
    return this.state.failed ? <ErrorPage error={this.state.error} /> : this.props.children
  }
}
