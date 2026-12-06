import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import { ErrorBanner } from '@/components/ErrorBanner'
import { SEATS_JOIN_REFUSED } from '@/plan/copy'

import { renderWithRouter } from '../../test/renderWithRouter'

function forbidden(detail: Record<string, unknown>): ApiError {
  return new ApiError({
    status: 403,
    code: 'forbidden',
    message: 'the API said this',
    detail,
    requestId: 'req-plan',
  })
}

describe('ErrorBanner with a plan refusal', () => {
  /**
   * An explanation and the way to the plan, where the failure was -- not the API's words, not
   * a toast -- and still the request id, the web's handle on the pod log.
   * Mutation: drop the `offersPlanLink` link -> `getByRole('link', …)` throws.
   */
  it('says the plan’s words, with the way to the plan and the request id', async () => {
    await renderWithRouter(
      <ErrorBanner error={forbidden({ reason: 'plan_items_exceeded', limit: 2000, used: 2104 })} />,
    )
    const alert = screen.getByRole('alert')
    expect(alert).toHaveTextContent(
      'This inventory is read-only for now: its plan allows 2 000 items and 2 104 are in use.',
    )
    expect(within(alert).getByRole('link', { name: 'See your plan' })).toHaveAttribute(
      'href',
      '/account/plan',
    )
    expect(alert).toHaveTextContent('req-plan')
    expect(alert).not.toHaveTextContent('the API said this')
  })

  /**
   * A plan refusal is a WARNING, not an error (monochrome spec §5): the triangle, not the red.
   * Mutation: pass `icon={<CircleAlert />}` to `WarningAlert` -> the `data-icon` assertion fails.
   */
  it('wears the warning triangle, not the error mark', async () => {
    await renderWithRouter(
      <ErrorBanner error={forbidden({ reason: 'plan_items_exceeded', limit: 2000, used: 2104 })} />,
    )
    const alert = screen.getByRole('alert')
    expect(alert.querySelector('[data-icon]')).toHaveAttribute('data-icon', 'triangle-alert')
    expect(alert).toHaveAttribute('data-warning')
  })

  /** A seat on somebody else's plan is theirs to free; a link to the reader's plan would mislead. */
  it('offers no way to the plan for a seat on somebody else’s plan', async () => {
    await renderWithRouter(
      <ErrorBanner
        error={forbidden({ reason: 'plan_seats_used', seats: 8, used: 8 })}
        planContext="join"
      />,
    )
    const alert = screen.getByRole('alert')
    expect(alert).toHaveTextContent(SEATS_JOIN_REFUSED)
    expect(within(alert).queryByRole('link')).not.toBeInTheDocument()
  })

  /** Every other failure renders exactly as before: the API's message and the request id. */
  it('leaves every other failure as it was', async () => {
    await renderWithRouter(<ErrorBanner error={forbidden({ reason: 'token_read_only' })} />)
    expect(screen.getByRole('alert')).toHaveTextContent('the API said this')
  })
})
