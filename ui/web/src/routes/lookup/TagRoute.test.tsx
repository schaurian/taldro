import { screen } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { TagRoute } from '@/routes/lookup/TagRoute'

import { inventory, lookupMatch, lookupResponse } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const TAG = 'tt-abcdefghijklmn23'

function answers(matches: ReturnType<typeof lookupMatch>[]) {
  server.use(http.get(`${base}/lookup/:tag`, () => HttpResponse.json(lookupResponse(matches))))
}

/**
 * `/t/<tag>` is the address a printed label carries, so the three answers it can give are the three cases
 * here: one match opens the item, several list them, none offers a way to start one on the label.
 */
describe('TagRoute', () => {
  it('opens the item when exactly one carries the tag', async () => {
    const only = lookupMatch(1)
    answers([only])
    const { router } = await renderWithRouter(<TagRoute tag={TAG} />)

    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/inv/${only.inventory.id}/items/${only.item.id}`,
      ),
    )
  })

  it('opens the lookup, not the item, when the one match is in the trash', async () => {
    const trashed = lookupMatch(1, { deleted_at: '2026-03-01T09:00:00Z' })
    answers([trashed])
    const { router } = await renderWithRouter(<TagRoute tag={TAG} />)

    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${trashed.inventory.id}/lookup`),
    )
    expect(router.state.location.search).toEqual({ tag: TAG })
  })

  it('lists every match when several carry it', async () => {
    answers([lookupMatch(1), lookupMatch(2)])
    const { router } = await renderWithRouter(<TagRoute tag={TAG} />)

    const list = await screen.findByRole('list', { name: 'Matches' })
    expect(await screen.findAllByRole('listitem')).toHaveLength(2)
    expect(list).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
  })

  /**
   * A label nothing carries is the case the sheet exists for: a fresh sticker in the reader's hand. The
   * miss used to be a dead end with no way forward at all.
   *
   * Mutation: drop the `matches.length === 1` navigation in `TagRoute` and the first case stops landing on
   * the item.
   */
  it('offers a new item on the tag when nothing carries it', async () => {
    answers([])
    await renderWithRouter(<TagRoute tag={TAG} />)

    expect(await screen.findByText('No match')).toBeInTheDocument()
    const create = await screen.findByRole('link', { name: 'Create item with this tag' })
    expect(create).toHaveAttribute('href', `/inv/${inventory.id}/items/new?tag=${TAG}`)
  })
})
