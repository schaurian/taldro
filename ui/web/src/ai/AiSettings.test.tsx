import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { AiSettings } from '@/ai/AiSettings'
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
    expect(screen.queryByText(/configured AI provider/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/free AI draft/i)).not.toBeInTheDocument()
  })

  it('offers the switch, on, on a server that has AI', async () => {
    withAi()
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', {
      name: 'Draft items from photos automatically',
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
      name: 'Draft items from photos automatically',
    })
    await userEvent.click(toggle)
    expect(toggle).not.toBeChecked()
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('off')
  })

  /**
   * The counter, and the plural rule, on the page where somebody goes to find out how many they
   * have left. `null` is no counter -- an `all` server or an exempted address -- and the line
   * must be absent rather than showing a zero.
   * Mutation: render `draftsLeft(mine.taste_remaining ?? 0)` -> the `queryByText` in the second
   * half fails on "0 free AI drafts left" being present.
   */
  it('shows the remaining count when there is one, and no line when there is not', async () => {
    withAi()
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 1 })),
      ),
    )
    const first = await renderWithRouter(<AiSettings />)
    expect(await screen.findByText('1 free AI draft left')).toBeInTheDocument()
    first.unmount()

    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AiSettings />)
    await screen.findByRole('switch', { name: 'Draft items from photos automatically' })
    expect(screen.queryByText(/free AI draft/i)).not.toBeInTheDocument()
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
})
