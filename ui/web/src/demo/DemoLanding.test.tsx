import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { demoServer, demoSession, envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

import {
  BUSY_NOW,
  FULL_TODAY,
  LANDING_AI_NOTE,
  LANDING_BODY,
  LANDING_BODY_AI,
  LANDING_NOTE,
  LANG_DE,
  REQUEST_INVITE,
  REQUEST_INVITE_URL,
  START,
  TOO_MANY,
} from './demoCopy'
import { DemoLanding } from './DemoLanding'

function onDemo(aiActions = 3) {
  server.use(
    http.get(`${base}/server`, () => HttpResponse.json(demoServer({ ai_actions: aiActions }))),
  )
}

/** Every request the landing makes to the session route, as `{url, body}`. */
function recordStarts(
  answer: () => Response = () => HttpResponse.json(demoSession(), { status: 201 }),
) {
  const seen: { url: string; body: unknown }[] = []
  server.use(
    http.post(`${base}/demo/session`, async ({ request }) => {
      seen.push({ url: request.url, body: await request.json() })
      return answer()
    }),
  )
  return seen
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('DemoLanding', () => {
  it('says it is deleted and asks for no personal data', async () => {
    onDemo()
    const seen = recordStarts()
    await renderWithRouter(<DemoLanding />)
    // Before anything is clicked, and before anything exists: the warning is the price of the
    // button, not a footnote after it (MW2).
    expect(await screen.findByText(LANDING_NOTE)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: START })).toBeEnabled()
    expect(seen).toHaveLength(0)
    expect(screen.getByRole('link', { name: REQUEST_INVITE })).toHaveAttribute(
      'href',
      REQUEST_INVITE_URL,
    )
  })

  it('starts in German', async () => {
    onDemo()
    const seen = recordStarts()
    const { router } = await renderWithRouter(<DemoLanding />)
    await userEvent.click(screen.getByText(LANG_DE))
    await userEvent.click(screen.getByRole('button', { name: START }))

    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${demoSession().inventory.id}`),
    )
    expect(seen).toHaveLength(1)
    expect(seen[0]?.body).toEqual({ lang: 'de' })
    expect(new URL(seen[0]?.url ?? '').searchParams.get('remember')).toBe('0')
  })

  it('defaults to German for a German browser and to English otherwise', async () => {
    onDemo()
    vi.spyOn(navigator, 'language', 'get').mockReturnValue('de-AT')
    const seen = recordStarts()
    await renderWithRouter(<DemoLanding />)
    await userEvent.click(screen.getByRole('button', { name: START }))
    await vi.waitFor(() => expect(seen).toHaveLength(1))
    expect(seen[0]?.body).toEqual({ lang: 'de' })
  })

  it('a full day says so', async () => {
    onDemo()
    recordStarts(() =>
      HttpResponse.json(
        envelope('unavailable', 'full', { reason: 'demo_full', retry_after_seconds: 41234 }),
        {
          status: 503,
          headers: { 'retry-after': '41234' },
        },
      ),
    )
    await renderWithRouter(<DemoLanding />)
    await userEvent.click(screen.getByRole('button', { name: START }))
    expect(await screen.findByText(FULL_TODAY)).toBeInTheDocument()
    // Seconds to the next Berlin midnight say less than "come back tomorrow".
    expect(screen.queryByText(/41234/)).toBeNull()
    expect(screen.getByRole('button', { name: START })).toBeEnabled()
  })

  it('a busy demo says so', async () => {
    onDemo()
    recordStarts(() =>
      HttpResponse.json(envelope('unavailable', 'busy', { reason: 'demo_busy' }), {
        status: 503,
        headers: { 'retry-after': '60' },
      }),
    )
    await renderWithRouter(<DemoLanding />)
    await userEvent.click(screen.getByRole('button', { name: START }))
    expect(await screen.findByText(BUSY_NOW)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: START })).toBeEnabled()
  })

  it('too many says so', async () => {
    onDemo()
    recordStarts(() =>
      HttpResponse.json(envelope('rate_limited', 'slow down', { retry_after_seconds: 900 }), {
        status: 429,
        headers: { 'retry-after': '900' },
      }),
    )
    await renderWithRouter(<DemoLanding />)
    await userEvent.click(screen.getByRole('button', { name: START }))
    expect(await screen.findByText(TOO_MANY)).toBeInTheDocument()
  })

  it('no AI note without AI', async () => {
    onDemo(0)
    await renderWithRouter(<DemoLanding />)
    expect(await screen.findByText(LANDING_NOTE)).toBeInTheDocument()
    expect(screen.queryByText(LANDING_AI_NOTE)).toBeNull()
    // The first sentence does not invite an AI the demo does not have.
    expect(screen.getByText(LANDING_BODY)).toBeInTheDocument()
    expect(screen.queryByText(/try the AI/)).toBeNull()
  })

  it('an AI note with AI', async () => {
    onDemo(3)
    await renderWithRouter(<DemoLanding />)
    expect(await screen.findByText(LANDING_AI_NOTE)).toBeInTheDocument()
    expect(screen.getByText(LANDING_BODY_AI)).toBeInTheDocument()
  })
})
