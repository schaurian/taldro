import { screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { PlanCard } from '@/plan/PlanCard'

import { envelope, teamsPlan } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

describe('PlanCard', () => {
  /**
   * The web has no About screen (parity row S12), so the account page is where it says who the
   * plan is licensed to -- the spec's About line -- with the way to the rest.
   * Mutation: drop the link -> `getByRole('link', …)` throws.
   */
  it('puts the About line on the account page, with the way to the plan', async () => {
    server.use(http.get(`${base}/me/plan`, () => HttpResponse.json(teamsPlan())))
    await renderWithRouter(<PlanCard />)
    expect(await screen.findByRole('heading', { level: 2, name: 'Plan' })).toBeInTheDocument()
    expect(screen.getByText('Licensed to Acme GmbH — Teams, 8 seats')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Plan details and key' })).toHaveAttribute(
      'href',
      '/account/plan',
    )
  })

  /**
   * The account page is about the account; a card that cannot say anything true says nothing,
   * and the plan page says why.
   * Mutation: render the card with an empty body while there is no data -> the heading is found.
   */
  it('says nothing while the server only publishes plans', async () => {
    let asked = false
    server.use(
      http.get(`${base}/me/plan`, () => {
        asked = true
        return HttpResponse.json(envelope('not_implemented', 'not yet'), { status: 501 })
      }),
    )
    await renderWithRouter(<PlanCard />)
    await waitFor(() => expect(asked).toBe(true))
    expect(screen.queryByRole('heading', { name: 'Plan' })).not.toBeInTheDocument()
  })
})
