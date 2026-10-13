import { screen, within } from '@testing-library/react'
import { expect } from 'vitest'

/**
 * Asserts the legal nav is on screen and points at the marketing site's two pages, in a new tab.
 * Shared by every test of a screen that must carry them (sign in, register, account).
 */
export function expectLegalLinks(): void {
  const nav = screen.getByRole('navigation', { name: 'Legal' })
  const impressum = within(nav).getByRole('link', { name: 'Impressum' })
  const privacy = within(nav).getByRole('link', { name: 'Privacy' })
  expect(impressum).toHaveAttribute('href', 'https://taldro.com/impressum')
  expect(privacy).toHaveAttribute('href', 'https://taldro.com/privacy')
  for (const a of [impressum, privacy]) {
    expect(a).toHaveAttribute('target', '_blank')
    expect(a.getAttribute('rel')).toContain('noopener')
  }
}
