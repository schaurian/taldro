import { act, screen } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { demoServer, guest, myAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

import { DemoBanner } from './DemoBanner'

const START = Date.parse('2026-10-13T10:03:00Z')
const END = '2026-10-13T10:30:00Z'

/** A demo guest 27 minutes from the end, with `taste` AI actions left of `actions`. */
function guestOnDemo({ taste = 2, actions = 3 }: { taste?: number; actions?: number } = {}) {
  server.use(
    http.get(`${base}/server`, () => HttpResponse.json(demoServer({ ai_actions: actions }))),
    http.get(`${base}/me`, () => HttpResponse.json(guest(END))),
    http.get(`${base}/me/ai`, () =>
      HttpResponse.json(myAi({ access: 'taste', taste_remaining: taste })),
    ),
  )
}

/** Moves the clock and lets the interval, the effect and the network settle. */
async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
  })
}

beforeEach(() => {
  // Only the clock and the interval: msw and the router run on real microtasks and timeouts.
  vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'], now: START })
})

afterEach(() => {
  vi.useRealTimers()
})

describe('DemoBanner', () => {
  it('shows minutes and AI', async () => {
    guestOnDemo()
    await renderWithRouter(<DemoBanner />)
    expect(await screen.findByText('Demo · 27 min left · AI: 2 of 3 left')).toBeInTheDocument()
    const invite = screen.getByRole('link', { name: 'Request an invite' })
    expect(invite).toHaveAttribute('target', '_blank')
    expect(invite).toHaveAttribute('rel', 'noopener')
  })

  it('counts down', async () => {
    guestOnDemo()
    await renderWithRouter(<DemoBanner />)
    await screen.findByText(/27 min left/)
    await advance(15 * 60_000)
    expect(await screen.findByText('Demo · 12 min left · AI: 2 of 3 left')).toBeInTheDocument()
  })

  it('leaves AI out on a demo without it', async () => {
    guestOnDemo({ actions: 0 })
    await renderWithRouter(<DemoBanner />)
    expect(await screen.findByText('Demo · 27 min left')).toBeInTheDocument()
  })

  it('at zero it signs out and shows the ended screen', async () => {
    guestOnDemo()
    const logouts: string[] = []
    server.use(
      http.post(`${base}/auth/logout`, ({ request }) => {
        logouts.push(request.url)
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router } = await renderWithRouter(<DemoBanner />)
    await screen.findByText(/27 min left/)
    expect(logouts).toHaveLength(0)

    await advance(27 * 60_000 + 1_000)

    // The navigation alone would pass the location check, so the logout is asserted on its own:
    // without it the proxy keeps a cookie for a guest that no longer exists (MW3).
    await vi.waitFor(() => expect(logouts).toHaveLength(1))
    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(router.state.location.search).toEqual({ ended: '1' })

    // Once, not every tick.
    await advance(60_000)
    expect(logouts).toHaveLength(1)
  })

  it('no banner off demo', async () => {
    server.use(http.get(`${base}/me`, () => HttpResponse.json(guest(END))))
    const { container } = await renderWithRouter(<DemoBanner />)
    await advance(TICK)
    expect(screen.queryByText(/min left/)).toBeNull()
    expect(container.querySelector('section')).toBeNull()
  })

  it('no banner for an account that is not a guest', async () => {
    guestOnDemo()
    server.use(
      http.get(`${base}/me`, () => HttpResponse.json(guest(END, { demo_expires_at: null }))),
    )
    await renderWithRouter(<DemoBanner />)
    await advance(TICK)
    expect(screen.queryByText(/min left/)).toBeNull()
  })
})

const TICK = 15_000
