import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { AiDisclosure } from '@/ai/AiDisclosure'

import { HOSTED_LEGAL } from '../../test/fixtures'
import { render } from '../../test/render'

describe('AiDisclosure', () => {
  /**
   * On a server configured with Anthropic the line names Anthropic and links the privacy policy's
   * AI section, where what is sent and kept is written down (review #5).
   * Mutation: render the generic sentence for both arms -> "Anthropic" is missing and this fails.
   */
  it('names Anthropic and links what is sent on an Anthropic server', () => {
    render(<AiDisclosure generic={false} link={HOSTED_LEGAL.ai_privacy_url} />)
    const line = screen.getByTestId('ai-disclosure')
    expect(line.textContent).toContain('Anthropic')
    const link = screen.getByRole('link', { name: 'What is sent' })
    expect(link).toHaveAttribute('href', HOSTED_LEGAL.ai_privacy_url)
    expect(HOSTED_LEGAL.ai_privacy_url).toBe('https://taldro.com/privacy#en-9')
  })

  /**
   * MUST-RUN (privacy): a self-hosted server with Anthropic whose operator named no AI section
   * gets no link -- never taldro.com's, which speaks for taldro.com's servers only.
   * Mutation: drop `|| link === null` and fall back to taldro.com's section in AiDisclosure ->
   * the taldro.com link renders and `queryByRole('link')` is not null.
   */
  it('draws no link when the operator named no AI section', () => {
    render(<AiDisclosure generic={false} link={null} />)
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
    render(<AiDisclosure generic link={HOSTED_LEGAL.ai_privacy_url} />)
    const line = screen.getByTestId('ai-disclosure')
    expect(line.textContent).not.toContain('Anthropic')
    expect(line.textContent).toContain('own AI endpoint')
    expect(screen.queryByRole('link')).toBeNull()
  })
})
