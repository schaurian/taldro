import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'

import { DARK_BASE } from '@/theme'

import { render } from '../../../test/render'

import { AppearanceCard } from './AppearanceCard'

/**
 * Spec section 9: System / Light / Dark under Appearance, kept in `localStorage["theme"]`, with
 * the browser chrome's `theme-color` following a forced choice.
 */
describe('AppearanceCard', () => {
  beforeEach(() => {
    window.localStorage.removeItem('theme')
    document.head.insertAdjacentHTML(
      'beforeend',
      '<meta name="theme-color" content="#FFFFFF" media="(prefers-color-scheme: light)">' +
        '<meta name="theme-color" content="#1A1A1A" media="(prefers-color-scheme: dark)">',
    )
  })
  afterEach(() => {
    window.localStorage.removeItem('theme')
    for (const m of document.head.querySelectorAll('meta[name="theme-color"]')) m.remove()
  })

  const metas = () =>
    [...document.head.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')].map((m) =>
      m.content.toLowerCase(),
    )

  /**
   * MUST-RUN mutation (A1): drop `setColorScheme(scheme)` from the control's `onChange` -> the
   * scheme and the stored choice stay on System and this fails.
   * Mutation (A2): drop `applyThemeColor(scheme)` -> the metas keep their own colours and this fails.
   */
  it('forces a scheme, remembers it, and goes back to following the system', async () => {
    render(<AppearanceCard />)
    const group = screen.getByRole('radiogroup', { name: 'Appearance' })
    expect(screen.getByRole('radio', { name: 'System' })).toBeChecked()
    expect(group).toBeInTheDocument()

    await userEvent.click(screen.getByRole('radio', { name: 'Dark' }))
    expect(window.localStorage.getItem('theme')).toBe('dark')
    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'dark')
    expect(metas()).toEqual([DARK_BASE, DARK_BASE])

    await userEvent.click(screen.getByRole('radio', { name: 'Light' }))
    expect(window.localStorage.getItem('theme')).toBe('light')
    expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'light')
    expect(metas()).toEqual(['#ffffff', '#ffffff'])

    await userEvent.click(screen.getByRole('radio', { name: 'System' }))
    expect(window.localStorage.getItem('theme')).toBe('auto')
    expect(metas()).toEqual(['#ffffff', DARK_BASE])
  })
})
