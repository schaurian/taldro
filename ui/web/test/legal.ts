import { screen, within } from '@testing-library/react'
import { expect } from 'vitest'

/**
 * Asserts the legal nav is on screen and carries exactly one link, the marketing site's privacy
 * page, in a new tab. Shared by every test of a screen that must carry it (sign in, register,
 * account).
 */
export function expectLegalLinks(): void {
  const nav = screen.getByRole('navigation', { name: 'Legal' })
  const links = within(nav).getAllByRole('link')
  expect(links).toHaveLength(1)
  const privacy = within(nav).getByRole('link', { name: 'Privacy' })
  expect(privacy).toHaveAttribute('href', 'https://taldro.com/privacy')
  expect(privacy).toHaveAttribute('target', '_blank')
  expect(privacy.getAttribute('rel')).toContain('noopener')
}
