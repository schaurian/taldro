import { screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { FeedbackLink } from '@/components/FeedbackLink'
import { LegalLinks } from '@/components/LegalLinks'
import { FEEDBACK_ADDRESS } from '@/lib/feedback'

import { HOSTED_LEGAL, serverInfo } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { expectLegalLinks } from '../../test/legal'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const selfHosted = (legal: { privacy_url: string | null; support_email: string | null }) =>
  server.use(
    http.get(`${base}/server`, () =>
      HttpResponse.json(serverInfo({ legal: { ...legal, ai_privacy_url: legal.privacy_url } })),
    ),
  )

describe('LegalLinks', () => {
  it('links the privacy policy the server names, in a new tab', async () => {
    await renderWithRouter(<LegalLinks />)
    await expectLegalLinks()
  })

  /**
   * A self-hosted server links its operator's policy, never taldro.com's.
   * Mutation: hard-code `href="https://taldro.com/privacy"` in LegalLinks -> the href reads
   * taldro.com and this fails.
   */
  it("links the operator's own policy on a self-hosted server", async () => {
    selfHosted({ privacy_url: 'https://example.org/privacy', support_email: null })
    await renderWithRouter(<LegalLinks />)
    expect(await screen.findByRole('link', { name: 'Privacy' })).toHaveAttribute(
      'href',
      'https://example.org/privacy',
    )
  })

  /**
   * MUST-RUN (privacy): an operator who named no policy gets no link -- taldro.com's does not
   * speak for their server. Mutation: drop `if (privacyUrl === null) return null` and fall back to
   * taldro.com -> the nav renders and this fails.
   */
  it('draws no link when the operator named no policy', async () => {
    let asked = false
    server.use(
      http.get(`${base}/server`, () => {
        asked = true
        return HttpResponse.json(
          serverInfo({ legal: { privacy_url: null, ai_privacy_url: null, support_email: null } }),
        )
      }),
    )
    await renderWithRouter(<LegalLinks />)
    await waitFor(() => expect(asked).toBe(true))
    // One more turn for the answer to render.
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.queryByRole('navigation', { name: 'Legal' })).toBeNull()
    expect(screen.queryByRole('link')).toBeNull()
  })
})

describe('FeedbackLink', () => {
  /**
   * Help goes to the operator when they named an address.
   * Mutation: drop `useLegal().supportEmail ??` in FeedbackLink -> the mail goes to the project
   * address and this fails.
   */
  it("mails the operator's support address when the server names one", async () => {
    selfHosted({ privacy_url: null, support_email: 'help@example.org' })
    await renderWithRouter(<FeedbackLink />)
    await screen.findByText(/write to help@example\.org/)
    expect(screen.getByRole('link', { name: 'Help & feedback' }).getAttribute('href')).toMatch(
      /^mailto:help@example\.org\?subject=/,
    )
  })

  it('mails the taldro project when the server names none', async () => {
    expect(HOSTED_LEGAL.support_email).toBeNull()
    await renderWithRouter(<FeedbackLink />)
    await screen.findByText(new RegExp(`write to ${FEEDBACK_ADDRESS.replace('.', '\\.')}`))
    expect(screen.getByRole('link', { name: 'Help & feedback' }).getAttribute('href')).toMatch(
      new RegExp(`^mailto:${FEEDBACK_ADDRESS}\\?subject=`),
    )
  })
})
