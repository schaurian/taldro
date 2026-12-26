import { MantineProvider } from '@mantine/core'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactElement } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { ApiError } from '@/api/errors'

import { ErrorBanner } from './ErrorBanner'

function show(ui: ReactElement) {
  return render(<MantineProvider>{ui}</MantineProvider>)
}

/**
 * The banner on its own. Fifteen screens' tests find it by `getByRole('alert')`, and none of them
 * asked what it leaves out -- which is where the nightly Stryker survivors of #196 were.
 */
describe('ErrorBanner', () => {
  /**
   * Mutation: `error === null || error === undefined` -> `error === null || false` -> an
   * `undefined` error renders "The network request failed."
   */
  it('renders nothing for no error, null or undefined', () => {
    show(
      <>
        <ErrorBanner error={null} />
        <ErrorBanner error={undefined} />
      </>,
    )
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  /** Mutation: `retryable = onRetry !== undefined` -> `true` -> a Retry button that does nothing. */
  it('offers Retry only when there is something to retry', async () => {
    const error = new ApiError({ status: 500, code: 'internal', message: 'broken' })
    const { unmount } = show(<ErrorBanner error={error} />)
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
    unmount()

    const onRetry = vi.fn()
    show(<ErrorBanner error={error} onRetry={onRetry} />)
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(onRetry).toHaveBeenCalledOnce()
  })

  /**
   * Mutations: `className === undefined ? {} : { className }` -> `true`, `!==`, or `{ className }`
   * -> `{}` -> the caller's class never reaches the alert.
   */
  it('puts the caller class on the alert', () => {
    const error = new ApiError({ status: 500, code: 'internal', message: 'broken' })
    show(<ErrorBanner error={error} className="sheet-error" />)
    expect(screen.getByRole('alert')).toHaveClass('sheet-error')
  })

  /**
   * Mutations: `e.code === 'unavailable' && e.retryAfter !== null` -> `true`, `false`, `||`,
   * `!==` on the code, `''` for the code, or `=== null` on the wait -> the wait is said for the
   * wrong errors, or never.
   */
  it('says how long to wait only for a busy server that said so', () => {
    const { unmount } = show(
      <ErrorBanner
        error={new ApiError({ status: 503, code: 'unavailable', message: 'busy', retryAfter: 7 })}
      />,
    )
    expect(screen.getByText('Try again in 7s.')).toBeInTheDocument()
    unmount()

    for (const error of [
      new ApiError({ status: 503, code: 'unavailable', message: 'busy' }),
      new ApiError({ status: 429, code: 'rate_limited', message: 'slow down', retryAfter: 7 }),
    ]) {
      const shown = show(<ErrorBanner error={error} />)
      expect(screen.getByRole('alert')).not.toHaveTextContent(/Try again in/)
      shown.unmount()
    }
  })

  /**
   * Mutations: `e.requestId !== null ? ... : null` -> `true`, `false` or `=== null` -> the id is
   * missing, or an empty code box stands in for one that does not exist.
   */
  it('shows the request id when there is one, and no box for it when there is not', () => {
    const { unmount } = show(
      <ErrorBanner
        error={new ApiError({ status: 500, code: 'internal', message: 'm', requestId: 'req-42' })}
      />,
    )
    expect(screen.getByText('req-42').tagName).toBe('CODE')
    unmount()

    show(<ErrorBanner error={new ApiError({ status: 500, code: 'internal', message: 'm' })} />)
    expect(screen.getByRole('alert').querySelector('code')).toBeNull()
  })

  /**
   * Web audit 2026-12-25, #9: a 4xx is an answer about what was sent, and its request id is noise.
   * Mutation: drop `e.status >= 500` -> `req-41` shows under a 409.
   */
  it('keeps the request id off a 4xx', () => {
    show(
      <ErrorBanner
        error={new ApiError({ status: 409, code: 'tag_taken', message: 'm', requestId: 'req-41' })}
      />,
    )
    expect(screen.queryByText('req-41')).toBeNull()
  })
})
