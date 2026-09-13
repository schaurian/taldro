import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import type { ImageInfo } from '@/api/types'

import { Photo } from './Photo'

const image: ImageInfo = {
  // The shape `api/src/items/model.rs` emits: `?v=<unix nanos>` first, `&size=thumb` appended.
  url: '/api/v1/inventories/i/items/x/image?v=1767225600000000000',
  thumb_url: '/api/v1/inventories/i/items/x/image?v=1767225600000000000&size=thumb',
  mime: 'image/jpeg',
  size: 41234,
  width: 2048,
  height: 1536,
  updated_at: '2026-01-01T00:00:00Z',
}

describe('Photo', () => {
  it('uses thumb_url verbatim, with no fetch and no object URL', () => {
    // The proxy injects the bearer on every /api/v1/** request, and ImageInfo's URLs are
    // already root-relative, so this is the whole image pipeline.
    render(<Photo image={image} alt="Drill" size="thumb" />)
    const img = screen.getByAltText('Drill')
    expect(img).toHaveAttribute('src', image.thumb_url)
    expect(img).toHaveAttribute('loading', 'lazy')
    expect(img).toHaveAttribute('decoding', 'async')
  })

  it('uses url for the full size and does not lazy-load the hero', () => {
    render(<Photo image={image} alt="Drill" size="full" />)
    const img = screen.getByAltText('Drill')
    expect(img).toHaveAttribute('src', image.url)
    expect(img).not.toHaveAttribute('loading', 'lazy')
  })

  it('reserves the box when there is no image, with no alt text to read out', () => {
    const { container } = render(<Photo image={null} alt="Drill" size="thumb" />)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(container.querySelector('[aria-hidden="true"]')).not.toBeNull()
  })

  it('never concatenates a base URL onto the API path', () => {
    render(<Photo image={image} alt="Drill" size="thumb" />)
    expect(screen.getByAltText('Drill').getAttribute('src')).toBe(image.thumb_url)
  })
})
