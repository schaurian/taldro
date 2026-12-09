import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { AiDisclosure } from '@/ai/AiDisclosure'
import { AI_DISCLOSURE_URL } from '@/ai/copy'

import { render } from '../../test/render'

describe('AiDisclosure', () => {
  /**
   * On a server configured with Anthropic the line names Anthropic and links the privacy policy's
   * AI section, where what is sent and kept is written down (review #5).
   * Mutation: render the generic sentence for both arms -> "Anthropic" is missing and this fails.
   */
  it('names Anthropic and links what is sent on an Anthropic server', () => {
    render(<AiDisclosure generic={false} />)
    const line = screen.getByTestId('ai-disclosure')
    expect(line.textContent).toContain('Anthropic')
    const link = screen.getByRole('link', { name: 'What is sent' })
    expect(link).toHaveAttribute('href', AI_DISCLOSURE_URL)
    expect(AI_DISCLOSURE_URL).toBe('https://taldro.com/privacy#en-9')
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
