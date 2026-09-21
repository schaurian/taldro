import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import type { PlanDto } from '@/api/types'
import { PlanPage } from '@/plan/PlanPage'
import { activeStatus, lapsedNote } from '@/plan/copy'

import { envelope, freePlan, heldPlan, soon, teamsPlan } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

function withPlan(plan: PlanDto) {
  server.use(http.get(`${base}/me/plan`, () => HttpResponse.json(plan)))
}

describe('PlanPage', () => {
  it('says Free, for personal use, on an account with no key', async () => {
    await renderWithRouter(<PlanPage />)
    expect(await screen.findByRole('heading', { level: 1, name: 'Your plan' })).toBeInTheDocument()
    expect(await screen.findByText('Free, for personal use')).toBeInTheDocument()
  })

  it('names the licensee, the plan, its seats and when it renews', async () => {
    const plan = teamsPlan()
    withPlan(plan)
    await renderWithRouter(<PlanPage />)
    expect(await screen.findByText('Licensed to Acme GmbH — Teams, 8 seats')).toBeInTheDocument()
    expect(screen.getByText(activeStatus(plan.expires_at!))).toBeInTheDocument()
  })

  /**
   * The page follows the status, not the licensee: a lapsed key is Free, and the second line
   * says whose plan it was. `copy.test.ts` pins the words; this pins that the page prints the
   * view and nothing of its own.
   * Mutation: print `Licensed to ${licensee}` whenever a licensee is present -> the
   * `queryByText(/^Licensed to/)` assertion finds it.
   */
  it('shows a lapsed key as lapsed, never as licensed', async () => {
    const expires = soon(-30)
    withPlan(
      freePlan({
        status: 'lapsed',
        source: 'account',
        licensee: 'Acme GmbH',
        starts_at: soon(-395),
        expires_at: expires,
        grace_until: soon(-16),
        key_id: 'k',
        held: [heldPlan({ status: 'lapsed', expires_at: expires })],
      }),
    )
    await renderWithRouter(<PlanPage />)
    expect(await screen.findByText('Free, for personal use')).toBeInTheDocument()
    expect(screen.getByText(lapsedNote('Acme GmbH', expires))).toBeInTheDocument()
    expect(screen.queryByText(/^Licensed to/)).not.toBeInTheDocument()
  })

  /**
   * Between the API's contract PR and the PR that answers it the route says 501. That is not a
   * failure the reader can retry; it is a server that does not do plans yet.
   * Mutation: render the ErrorBanner for a 501 too -> `queryByRole('alert')` finds it.
   */
  it('says plans are not here yet on a server that only publishes them', async () => {
    server.use(
      http.get(`${base}/me/plan`, () =>
        HttpResponse.json(envelope('not_implemented', 'not yet'), { status: 501 }),
      ),
    )
    await renderWithRouter(<PlanPage />)
    expect(
      await screen.findByText('Plans are not available on this server yet.'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('offers a retry when the plan cannot be read', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/me/plan`, () => {
        calls += 1
        return calls <= 3
          ? HttpResponse.json(envelope('internal', 'boom'), { status: 500 })
          : HttpResponse.json(freePlan())
      }),
    )
    await renderWithRouter(<PlanPage />)
    const alert = await screen.findByRole('alert', {}, { timeout: 8000 })
    await userEvent.click(within(alert).getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText('Free, for personal use')).toBeInTheDocument()
  })
})
