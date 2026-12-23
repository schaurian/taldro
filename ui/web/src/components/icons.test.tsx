import { render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import {
  CircleAlert,
  CircleCheck,
  Eye,
  KeyRound,
  LogOut,
  Monitor,
  Sparkles,
  Trash2,
  TriangleAlert,
} from './icons'

const ICONS: [string, (p: { size?: number; style?: object }) => ReactNode][] = [
  ['circle-alert', CircleAlert],
  ['circle-check', CircleCheck],
  ['triangle-alert', TriangleAlert],
  ['trash-2', Trash2],
  ['log-out', LogOut],
  ['sparkles', Sparkles],
  ['monitor', Monitor],
  ['key-round', KeyRound],
  ['eye', Eye],
]

/**
 * Every icon draws its shape, says which it is, and never shrinks in a flex row. The nightly
 * Stryker survivors of #196: the bodies of the icons only one screen uses -> `{}`, and the
 * `flex: '0 0 auto'` that keeps an icon from being squeezed beside a long line of words.
 */
describe('icons', () => {
  it.each(ICONS)('%s draws its shape', (name, Icon) => {
    const { container } = render(<Icon size={20} style={{ color: 'red' }} />)
    const svg = container.querySelector('svg')
    expect(svg).not.toBeNull()
    expect(svg).toHaveAttribute('data-icon', name)
    expect(svg).toHaveAttribute('aria-hidden', 'true')
    expect(svg).toHaveAttribute('width', '20')
    expect(svg?.children.length).toBeGreaterThan(0)
    // The caller's style goes on top of the icon's own, not instead of it.
    expect(svg).toHaveStyle({ flex: '0 0 auto', color: 'rgb(255, 0, 0)' })
  })
})
