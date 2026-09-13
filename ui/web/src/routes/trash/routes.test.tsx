import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { inventory } from '../../../test/fixtures'
import { mountAt } from '../../../test/mountAt'

describe('the trash route', () => {
  it('renders the trash at /inv/$inv/trash, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/trash`)
    expect(await screen.findByRole('heading', { level: 1, name: 'Trash' })).toBeInTheDocument()
    expect(await screen.findByText('Shelf B')).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches, and this one is also where the
    // item detail's 404 sends a reader looking for something that was trashed.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Trash' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/trash`,
    )
  })
})
