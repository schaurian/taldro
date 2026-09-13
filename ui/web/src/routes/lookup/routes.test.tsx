import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { validateTagSearch } from '@/routes/lookup/routes'

import { inventory, LOOKUP_TAG } from '../../../test/fixtures'
import { mountAt } from '../../../test/mountAt'

/**
 * `?tag=` is the whole state of both lookup screens, and anyone can hand-edit it. The router
 * JSON-parses each search value, so a hand-typed `?tag=123` arrives as the NUMBER 123 and
 * `?tag=` as the empty string -- neither of which is a tag.
 */
describe('validateTagSearch', () => {
  it('keeps a tag', () => {
    expect(validateTagSearch({ tag: 'shelf-b-3' })).toEqual({ tag: 'shelf-b-3' })
  })

  it.each([{ tag: '' }, { tag: 123 }, { tag: true }, { tag: null }, {}])('drops %o', (search) => {
    expect(validateTagSearch(search)).toEqual({})
  })
})

describe('the lookup routes', () => {
  it('renders the scoped lookup at /inv/$inv/lookup, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/lookup`)

    expect(await screen.findByRole('heading', { level: 1, name: 'Find a tag' })).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Look up' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/lookup`,
    )
  })

  it('answers a tag carried in the URL, so a lookup is a link somebody can send', async () => {
    await mountAt(`/inv/${inventory.id}/lookup?tag=${LOOKUP_TAG}`)

    expect(await screen.findByRole('link', { name: 'Item 1' })).toBeInTheDocument()
  })

  it('writes the tag into the URL when one is looked up', async () => {
    const { router } = await mountAt(`/inv/${inventory.id}/lookup`)

    await userEvent.type(screen.getByLabelText('Tag'), LOOKUP_TAG)
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }))

    await vi.waitFor(() => expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG }))
    expect(await screen.findByRole('link', { name: 'Item 1' })).toBeInTheDocument()
  })

  it('renders the cross-inventory search at /scan, outside any inventory', async () => {
    await mountAt(`/scan?tag=${LOOKUP_TAG}`)

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Find a tag anywhere' }),
    ).toBeInTheDocument()
    // Outside an inventory: no inventory nav at all, and the screen still works, because a
    // scanned label is not scoped to whichever inventory happened to be on screen.
    expect(screen.queryByRole('navigation', { name: 'Inventory' })).not.toBeInTheDocument()
    const matches = await screen.findByRole('list', { name: 'Matches' })
    expect(within(matches).getByText(`in ${inventory.name}`)).toBeInTheDocument()
  })

  it('offers /scan from every signed-in screen', async () => {
    await mountAt(`/inv/${inventory.id}/lookup`)

    const nav = screen.getByRole('navigation', { name: 'Account' })
    expect(within(nav).getByRole('link', { name: 'Scan' })).toHaveAttribute('href', '/scan')
  })
})
