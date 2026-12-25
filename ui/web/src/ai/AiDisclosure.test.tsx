import { screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { AiDisclosure } from '@/ai/AiDisclosure'

import { HOSTED_LEGAL, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { render } from '../../test/render'
import { server } from '../../test/server'

describe('AiDisclosure', () => {
  /**
   * On a server configured with Anthropic the line names Anthropic and links the privacy policy's
   * AI section, where what is sent and kept is written down (review #5).
   * Mutation: render the generic sentence for both arms -> "Anthropic" is missing and this fails.
   */
  it('names Anthropic and links what is sent on an Anthropic server', async () => {
    render(<AiDisclosure generic={false} />)
    const line = screen.getByTestId('ai-disclosure')
    expect(line.textContent).toContain('Anthropic')
    const link = await screen.findByRole('link', { name: 'What is sent' })
    expect(link).toHaveAttribute('href', HOSTED_LEGAL.ai_privacy_url)
    expect(HOSTED_LEGAL.ai_privacy_url).toBe('https://taldro.com/privacy#en-9')
  })

  /**
   * MUST-RUN (privacy): a self-hosted server with Anthropic links its operator's AI section, or
   * nothing -- never taldro.com's, which speaks for taldro.com's servers only.
   * Mutation: drop `|| aiPrivacyUrl === null` in AiDisclosure -> a link with no href renders and
   * `queryByRole('link')` is not null.
   */
  it("links the operator's AI section, or nothing when they named none", async () => {
    let asked = false
    server.use(
      http.get(`${base}/server`, () => {
        asked = true
        return HttpResponse.json(
          serverInfo({ legal: { privacy_url: null, ai_privacy_url: null, support_email: null } }),
        )
      }),
    )
    render(<AiDisclosure generic={false} />)
    await waitFor(() => expect(asked).toBe(true))
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.getByTestId('ai-disclosure').textContent).toContain('Anthropic')
    expect(screen.queryByRole('link')).toBeNull()
  })

  /**
   * MUST-RUN (privacy): an operator's own endpoint is not Anthropic, and taldro.com's policy does
   * not speak for that server. The line must neither name nor link either.
   * Mutation: swap the two arms of `aiDisclosure` (or of the link) -> "Anthropic" or the
   * taldro.com link appears and this fails.
   */
  it('never names or links Anthropic on a server with its own AI endpoint', () => {
    render(<AiDisclosure generic />)
    const line = screen.getByTestId('ai-disclosure')
    expect(line.textContent).not.toContain('Anthropic')
    expect(line.textContent).toContain('own AI endpoint')
    expect(screen.queryByRole('link')).toBeNull()
  })
})
