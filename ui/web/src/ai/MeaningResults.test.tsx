import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { MeaningResults, meaningHits } from '@/ai/MeaningResults'
import type { SearchHit, SearchResults } from '@/api/types'

import { inventory, searchResults } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

function hit(id: string, name: string, matched: 'word' | 'meaning'): SearchHit {
  return { id, name, matched, path: [], score: 1 } as unknown as SearchHit
}

describe('meaningHits', () => {
  /**
   * Only the hits the SERVER labelled `meaning`. An item found both ways is labelled `word` by
   * the API, deliberately, because that is the stronger statement -- and it is already in the
   * grid above, so repeating it under "Also matching by meaning" would claim the weaker one.
   * Mutation: drop the `matched === 'meaning'` filter -> the length assertion reads 2.
   */
  it('keeps only what the words did not find', () => {
    const results: SearchResults = { hits: [hit('a', 'A', 'word'), hit('b', 'B', 'meaning')] }
    expect(meaningHits(results, []).map((h) => h.id)).toEqual(['b'])
  })

  /**
   * And nothing already on screen. The grid above is a different query with a different filter --
   * it may be scoped to one level while the search is not -- so the two lists can overlap even
   * though the API labelled the overlap `word`.
   * Mutation: ignore `shown` -> the length assertion reads 1 instead of 0.
   */
  it('drops anything the word list is already showing', () => {
    const results: SearchResults = { hits: [hit('b', 'B', 'meaning')] }
    expect(meaningHits(results, ['b'])).toEqual([])
  })

  /** Nothing loaded is no hits: a section that is not there yet is not a section that is empty. */
  it('reads an absent answer as nothing', () => {
    expect(meaningHits(undefined, [])).toEqual([])
  })
})

describe('MeaningResults', () => {
  /**
   * The mark is a WORD on every row, not a tint on the section: "status is never carried by
   * colour alone" is this app's rule, and somebody scrolling past the heading has to be able to
   * tell a meaning match from a word match without having read it.
   * Mutation: move the mark from the row to the heading -> the `getAllByText` count fails.
   */
  it('marks every row in words', async () => {
    const hits = meaningHits(searchResults(), [])
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={hits} failed={false} />)
    expect(screen.getByRole('heading', { name: 'Close in meaning' })).toBeInTheDocument()
    expect(screen.getAllByText('matched by meaning')).toHaveLength(hits.length)
    expect(screen.getByRole('link', { name: 'Masonry bit set' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/55555555-5555-7555-8555-555555555555`,
    )
  })

  /**
   * Review r1, P1 #3: the marks sat at different heights, each under its own card in a wrapper
   * that ended wherever the card did. The mark is now the card's own last line, pinned to the
   * bottom of a card the grid stretches to the row's height -- so it must be INSIDE the list item,
   * which is also the only valid child of the grid's `<ul>`.
   * Mutation: render the mark beside `<ItemCard>` in a wrapper again -> the `within` lookup fails.
   */
  it('puts each mark inside its own card, so a row of marks shares one line', async () => {
    const hits = meaningHits(searchResults(), [])
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={hits} failed={false} />)
    const cards = within(screen.getByRole('list', { name: 'Close in meaning' })).getAllByRole(
      'listitem',
    )
    expect(cards).toHaveLength(hits.length)
    for (const card of cards) {
      expect(within(card).getByText('matched by meaning')).toBeInTheDocument()
    }
  })

  /** No hits and no failure is no section at all -- not an empty heading over nothing. */
  it('draws nothing when there is nothing to draw', async () => {
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={[]} failed={false} />)
    expect(screen.queryByRole('heading', { name: 'Close in meaning' })).not.toBeInTheDocument()
  })

  /**
   * A failure here is QUIET. The word list above is unaffected and still working, so an alert
   * banner over a working search would be an alarm about an enhancement. One plain dimmed line,
   * in the place the section would have been, and nothing else.
   * Mutation: render it with `role="alert"` -> the `queryByRole('alert')` assertion fails.
   */
  it('says one plain line when the search route fails, and raises no alarm', async () => {
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={[]} failed />)
    expect(screen.getByText('Could not look by meaning this time')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  /**
   * Drawn as the word list above is drawn: cards unless the list asks for rows, and either way a
   * plain list without bullets.
   * Mutations: the `rows = false` default -> `true` (MeaningResults.tsx:45) draws rows under a
   * card grid; either `{ listStyle: 'none' }` -> `{}` or `''` (:75, :88) brings the bullets back.
   */
  it('draws cards by default and rows on request, without bullets', async () => {
    const hits = meaningHits(searchResults(), [])
    const cards = await renderWithRouter(
      <MeaningResults inv={inventory.id} hits={hits} failed={false} />,
    )
    let list = screen.getByRole('list', { name: 'Close in meaning' })
    expect(list.querySelector('[data-layout="row"]')).toBeNull()
    expect(list.style.listStyle).toBe('none')
    cards.unmount()

    await renderWithRouter(<MeaningResults inv={inventory.id} hits={hits} failed={false} rows />)
    list = screen.getByRole('list', { name: 'Close in meaning' })
    expect(list.querySelectorAll('[data-layout="row"]')).toHaveLength(hits.length)
    expect(list.style.listStyle).toBe('none')
  })
})
