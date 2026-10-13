import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import type { PlanDto } from '@/api/types'
import { PlanPage } from '@/plan/PlanPage'
import {
  AI_POOLED,
  INSTANCE_NOTE,
  KEY_HINT_FREE,
  KEY_HINT_RENEWAL,
  KEY_REMOVED,
  SEATS_MEMBERS_NOTE,
  actionsLeft,
  activeStatus,
  itemsOver,
  lapsedNote,
  noActionsLeft,
} from '@/plan/copy'

import {
  PLAN_KEY,
  envelope,
  freePlan,
  heldPlan,
  planAi,
  soon,
  teamsPlan,
} from '../../test/fixtures'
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

  it('names the licensee, the plan, its seats and until when it is active', async () => {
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

describe('PlanPage sections', () => {
  /**
   * Everything the spec puts on the page for a Teams plan, each in its own labelled region so a
   * screen reader can jump between them.
   * Mutation: drop the Seats section -> `getByRole('region', { name: 'Seats' })` throws.
   */
  it('shows the seats, the items with their bar, and what is left of the AI', async () => {
    const plan = teamsPlan()
    withPlan(plan)
    await renderWithRouter(<PlanPage />)

    const seats = await screen.findByRole('region', { name: 'Seats' })
    expect(seats).toHaveTextContent('6 of 8 seats taken')
    expect(seats).toHaveTextContent(SEATS_MEMBERS_NOTE)

    const items = screen.getByRole('region', { name: 'Items' })
    expect(items).toHaveTextContent('18 432 of 20 000 items')
    expect(within(items).getByRole('progressbar', { name: 'Items used' })).toHaveAttribute(
      'aria-valuenow',
      '92',
    )

    const ai = screen.getByRole('region', { name: 'AI' })
    expect(ai).toHaveTextContent(
      actionsLeft(1741, plan.ai!.resets_at ?? null).replace(/\u00a0/g, ' '),
    )
    expect(ai).toHaveTextContent(AI_POOLED)
  })

  /**
   * Over the limit the spec asks for a plain warning: what stops, that nothing was deleted, and
   * that export still works -- beside the count it is about.
   * Mutation: drop the warning's `Alert` from the Items section -> the `toHaveTextContent`
   * assertion fails.
   */
  it('says the plan is read-only over the limit, that nothing was deleted, and export works', async () => {
    withPlan(teamsPlan({ items: { limit: 20000, used: 20412, read_only: true } }))
    await renderWithRouter(<PlanPage />)
    const items = await screen.findByRole('region', { name: 'Items' })
    expect(items).toHaveTextContent(itemsOver(20000).replace(/\u00a0/g, ' '))
    expect(within(items).getByRole('progressbar', { name: 'Items used' })).toHaveAttribute(
      'aria-valuenow',
      '100',
    )
  })

  /** At zero the page says when more arrive, never "0". */
  it('says no AI actions are left, with the date more arrive', async () => {
    const plan = teamsPlan({ ai: planAi({ remaining: 0 }) })
    withPlan(plan)
    await renderWithRouter(<PlanPage />)
    const ai = await screen.findByRole('region', { name: 'AI' })
    expect(ai).toHaveTextContent(noActionsLeft(plan.ai!.resets_at ?? null))
    expect(ai).not.toHaveTextContent(/\b0 AI actions/)
  })

  /**
   * Free has no seats and no plan AI (the taste lives on the AI card), and the page draws no
   * empty section for either.
   * Mutation: always render the AI section -> `queryByRole('region', { name: 'AI' })` finds it.
   */
  it('draws no seats and no AI section on Free, and still counts the items', async () => {
    await renderWithRouter(<PlanPage />)
    const items = await screen.findByRole('region', { name: 'Items' })
    expect(items).toHaveTextContent('1 204 of 2 000 items')
    expect(screen.queryByRole('region', { name: 'Seats' })).not.toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'AI' })).not.toBeInTheDocument()
  })

  it('counts the people who use AI on a Home plan', async () => {
    withPlan(
      teamsPlan({
        plan: 'home',
        licensee: 'The Schauers',
        seats: { of: 2, used: 2, counts: 'ai_users' },
        ai: planAi({ pooled: false, remaining: 173 }),
      }),
    )
    await renderWithRouter(<PlanPage />)
    const seats = await screen.findByRole('region', { name: 'Seats' })
    expect(seats).toHaveTextContent('2 of 2 people using AI this month')
  })
})

describe('PlanPage keys', () => {
  it('offers the key field on a server that redeems keys, with the hint for a first key', async () => {
    await renderWithRouter(<PlanPage />)
    expect(
      await screen.findByRole('heading', { level: 2, name: 'Enter a plan key' }),
    ).toBeInTheDocument()
    expect(screen.getByText(KEY_HINT_FREE)).toBeInTheDocument()
    expect(screen.getByLabelText('Plan key')).toBeInTheDocument()
  })

  it('says a newer key takes over from the one held once a key is held', async () => {
    withPlan(teamsPlan())
    await renderWithRouter(<PlanPage />)
    expect(await screen.findByText(KEY_HINT_RENEWAL)).toBeInTheDocument()
  })

  /**
   * Instance mode: the operator's key covers everyone and nothing can be redeemed, so there is
   * no field to fill and the page says why.
   * Mutation: render the form whatever `redeemable` says -> `queryByLabelText('Plan key')`
   * finds it.
   */
  it('offers no key field where the operator sets the plan, and says so', async () => {
    withPlan(teamsPlan({ source: 'instance', redeemable: false, key_id: null, held: [] }))
    await renderWithRouter(<PlanPage />)
    expect(await screen.findByText(INSTANCE_NOTE)).toBeInTheDocument()
    expect(screen.queryByLabelText('Plan key')).not.toBeInTheDocument()
  })

  /** The answer replaces the page's plan at once: no second request, no stale About line. */
  it('shows the new plan as soon as the key is accepted', async () => {
    await renderWithRouter(<PlanPage />)
    await screen.findByText('Free, for personal use')
    await userEvent.click(screen.getByLabelText('Plan key'))
    await userEvent.paste(PLAN_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Use this key' }))
    expect(await screen.findByText('Licensed to Acme GmbH — Teams, 8 seats')).toBeInTheDocument()
  })

  /**
   * Removing the only key, on the page rather than on the list alone: the toast says it, and the
   * list goes, because the page asks for the plan again once the removal settles. The list
   * unmounts on that answer, so this is also where a toast that depended on the list staying
   * mounted would be lost.
   * Mutation: drop the plan's invalidation from `useReleasePlan`'s `onSettled` -> the row stays
   * and the `waitFor` on the list times out.
   */
  it('drops a removed key from the page, and says so', async () => {
    let removed = false
    server.use(
      http.get(`${base}/me/plan`, () => HttpResponse.json(removed ? freePlan() : teamsPlan())),
      http.delete(`${base}/me/plan`, () => {
        removed = true
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<PlanPage />)
    await userEvent.click(
      await screen.findByRole('button', { name: 'Remove the Teams key for Acme GmbH' }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Remove key' }))
    expect(await screen.findByText(KEY_REMOVED)).toBeInTheDocument()
    await waitFor(() =>
      expect(screen.queryByRole('list', { name: 'Your plan keys' })).not.toBeInTheDocument(),
    )
    expect(screen.getByText('Free, for personal use')).toBeInTheDocument()
    expect(screen.getByText(KEY_HINT_FREE)).toBeInTheDocument()
  })
})
