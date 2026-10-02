import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { render } from '../../../test/render'

import type { Place } from './place'
import { PlaceField } from './PlaceField'

const place = (reason: string | null): Place => ({
  parentId: '33333333-3333-7333-8333-000000000077',
  name: 'Video cables',
  path: [],
  reason,
  pinned: false,
  fixed: false,
})

describe('PlaceField', () => {
  it('announces the reason through a polite region that was there before it', () => {
    // The reason arrives while somebody is typing the name, and a live region that appears
    // together with its text is not announced by most screen readers (a11y audit, 2026-10-02).
    // Mutation: render the region only with a reason -> the first `getByTestId` throws.
    const { rerender } = render(
      <PlaceField place={place(null)} onChange={() => {}} disabled={false} />,
    )
    const live = screen.getByTestId('new.placeLive')
    expect(live).toHaveAttribute('aria-live', 'polite')
    expect(live).toBeEmptyDOMElement()

    rerender(
      <PlaceField place={place('7 of 8 cables are in it')} onChange={() => {}} disabled={false} />,
    )
    expect(screen.getByTestId('new.placeLive')).toBe(live)
    expect(live).toHaveTextContent('7 of 8 cables are in it')
  })
})
