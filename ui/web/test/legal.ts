import { screen, within } from '@testing-library/react'
import { expect } from 'vitest'

import { HOSTED_LEGAL } from './fixtures'

/**
 * Asserts the legal nav is on screen and carries exactly one link, the privacy policy the server
 * names (the suite's default server names the hosted one), in a new tab. Shared by every test of
 * a screen that must carry it (sign in, register, account). Found, not got: the link waits for
 * `GET /server`.
 */
export async function expectLegalLinks(): Promise<void> {
  const nav = await screen.findByRole('navigation', { name: 'Legal' })
  const links = within(nav).getAllByRole('link')
  expect(links).toHaveLength(1)
  const privacy = within(nav).getByRole('link', { name: 'Privacy' })
  expect(privacy).toHaveAttribute('href', HOSTED_LEGAL.privacy_url)
  expect(privacy).toHaveAttribute('target', '_blank')
  expect(privacy.getAttribute('rel')).toContain('noopener')
}
