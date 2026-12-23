import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { AiSettings } from '@/ai/AiSettings'
import { AI_CONSENT_LABEL, AUTO_DRAFT_LABEL } from '@/ai/copy'
import { AUTO_DRAFT_KEY } from '@/ai/prefs'

import { myAi, serverWithAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

function withAi(over: Parameters<typeof serverWithAi>[0] = {}) {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi(over))))
}

afterEach(() => {
  window.localStorage.clear()
})

describe('AiSettings', () => {
  /**
   * The whole rule of the slice, on the one screen where it would be most tempting to explain
   * the feature that is not there: a server with no provider shows no switch, no counter, no
   * privacy paragraph and no heading.
   * Mutation: render the card unconditionally -> every `queryByText` assertion here fails.
   */
  it('shows nothing at all on a server with no AI', async () => {
    await renderWithRouter(<AiSettings />)
    // The capability query has to have answered before "nothing is rendered" means anything.
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
    expect(screen.queryByText(/draft items from photos/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/Photos and questions are sent to/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/AI action/i)).not.toBeInTheDocument()
  })

  it('offers the switch, on, on a server that has AI', async () => {
    withAi()
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', {
      name: AUTO_DRAFT_LABEL,
    })
    expect(toggle).toBeChecked()
  })

  /**
   * Turning it off is what gets remembered; the storage key is asserted because that is the
   * contract with every other reader of it.
   * Mutation: drop the `onChange` handler -> `toBeChecked()` still holds after the click and
   * the `localStorage` assertion fails.
   */
  it('remembers the choice in this browser', async () => {
    withAi()
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', {
      name: AUTO_DRAFT_LABEL,
    })
    await userEvent.click(toggle)
    expect(toggle).not.toBeChecked()
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('off')
  })

  /**
   * The counter, and the plural rule, on the page where somebody goes to find out how many they
   * have left. `null` is no counter -- an `all` server or an exempted address -- and the line
   * must be absent rather than showing a zero.
   * Mutation: render `aiActionsLeft(mine.taste_remaining ?? 0)` -> the `queryByText` in the second
   * half fails on "0 AI actions left" being present.
   */
  it('shows the remaining count when there is one, and no line when there is not', async () => {
    withAi()
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 1 })),
      ),
    )
    const first = await renderWithRouter(<AiSettings />)
    expect(await screen.findByText('1 AI action left')).toBeInTheDocument()
    first.unmount()

    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AiSettings />)
    await screen.findByRole('switch', { name: AUTO_DRAFT_LABEL })
    expect(screen.queryByText(/AI action/i)).not.toBeInTheDocument()
  })

  /**
   * The privacy paragraph names the provider the server is configured with, and the "generic
   * model" label appears beside AI on exactly the servers that are not Anthropic.
   * Mutation: read `generic` from nowhere and hard-code `false` -> the second half fails on
   * "your own endpoint" being absent.
   */
  it('names the provider, and labels a generic one', async () => {
    withAi()
    const first = await renderWithRouter(<AiSettings />)
    expect(await screen.findByText(/Provider: Anthropic\./)).toBeInTheDocument()
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    first.unmount()

    withAi({ generic: true })
    await renderWithRouter(<AiSettings />)
    expect(await screen.findByText(/Provider: your own endpoint\./)).toBeInTheDocument()
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })
  /**
   * The card is about AI, not about drafts: its counter is the allowance a question spends too,
   * and its privacy paragraph already covers both. So a server that answers questions and drafts
   * nothing still shows the card -- with the counter and the paragraph, and without the switch,
   * which is about photographs and only about photographs.
   * Mutation: keep `if (!ai.drafts) return null` -> the heading assertion fails.
   */
  it('appears on a server that answers questions and drafts nothing', async () => {
    withAi({ drafts: false, ask: true })
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 4 })),
      ),
    )
    await renderWithRouter(<AiSettings />)
    expect(await screen.findByRole('heading', { name: 'AI' })).toBeInTheDocument()
    expect(await screen.findByText('4 AI actions left')).toBeInTheDocument()
    // The draft switch is about photographs; the AI permission switch is about everything.
    expect(screen.queryByRole('switch', { name: AUTO_DRAFT_LABEL })).not.toBeInTheDocument()
    expect(screen.getByRole('switch', { name: AI_CONSENT_LABEL })).toBeChecked()
  })

  /**
   * The nightly Stryker survivors of #196 in this file. The test above waits one tick, which is
   * before `GET /server` has answered, so it held for a card that was drawn after all.
   * Mutations: `if (!ai.drafts && !ai.ask) return null` -> `false` -> the heading and the privacy
   * paragraph are drawn; `useMyAi(ai.drafts || ai.ask)` -> `useMyAi(true)` -> `GET /me/ai` is
   * asked on a server with no AI.
   */
  it('draws nothing and asks for no allowance once the server has said it has no AI', async () => {
    const asked: string[] = []
    server.use(
      http.get(`${base}/server`, () => {
        asked.push('server')
        return HttpResponse.json(serverWithAi({ drafts: false, find: false, ask: false }))
      }),
      http.get(`${base}/me/ai`, () => {
        asked.push('me/ai')
        return HttpResponse.json(myAi())
      }),
    )
    await renderWithRouter(<AiSettings />)
    await vi.waitFor(() => expect(asked).toContain('server'))
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.queryByRole('heading', { name: 'AI' })).not.toBeInTheDocument()
    expect(asked).toEqual(['server'])
  })

  /** Mutation: `counter.text === null ? null : ...` -> `false` -> an empty line under the switch. */
  it('draws no empty line where there is no counter', async () => {
    withAi()
    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AiSettings />)
    await screen.findByRole('switch', { name: AI_CONSENT_LABEL })
    const lines = [...document.querySelectorAll('p')].map((p) => p.textContent)
    expect(lines.length).toBeGreaterThan(0)
    expect(lines).not.toContain('')
  })
})
