import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { validateItemsSearch, validateNewItemSearch } from '@/routes/items/routes'

import { inventory, LOOKUP_TAG } from '../../../test/fixtures'
import { manyItems } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'

/**
 * `?parent=`, `?q=` and `?sort=` are the whole state of the item list, and anyone can hand-edit
 * them. The router JSON-parses search values, so `?sort=1` arrives as the *number* 1 and
 * `?parent=` as the empty string -- neither of which is a level or a sort key.
 */
describe('validateItemsSearch', () => {
  it('keeps the three it knows', () => {
    expect(validateItemsSearch({ parent: 'root', q: 'lamp', sort: 'name' })).toEqual({
      parent: 'root',
      q: 'lamp',
      sort: 'name',
    })
  })

  it.each([
    { parent: '' },
    { parent: 42 },
    { parent: null },
    { q: '' },
    { q: 7 },
    { sort: 'bogus' },
    { sort: 3 },
    { sort: '' },
    {},
  ])('drops %o', (search) => {
    expect(validateItemsSearch(search)).toEqual({})
  })
})

/**
 * `/items/new` carries two hand-editable keys: the level it was opened at, and the tags the
 * lookup screen sends when a scanned label needs a new item -- one string, or the list of every
 * tag a trashed item holds. Same JSON parsing applies, so `?tag=123` arrives as the NUMBER 123,
 * which is turned back into the text `123` rather than dropped.
 */
describe('validateNewItemSearch', () => {
  it('keeps a parent and a tag, together or alone', () => {
    expect(validateNewItemSearch({ parent: 'root', tag: 'shelf-b-3' })).toEqual({
      parent: 'root',
      tag: 'shelf-b-3',
    })
    expect(validateNewItemSearch({ tag: 'shelf-b-3' })).toEqual({ tag: 'shelf-b-3' })
  })

  it('turns a lone number or boolean back into the tag it was typed as', () => {
    // An EAN-13 is all digits, so a hand-built `?tag=4006381333931` arrives JSON-parsed.
    expect(validateNewItemSearch({ tag: 4006381333931 })).toEqual({ tag: '4006381333931' })
    expect(validateNewItemSearch({ tag: true })).toEqual({ tag: 'true' })
  })

  it('keeps a list of tags, without blanks, non-strings or repeats', () => {
    expect(validateNewItemSearch({ tag: ['shelf-b-3', 'nfc-04a1b2', '0042'] })).toEqual({
      tag: ['shelf-b-3', 'nfc-04a1b2', '0042'],
    })
    // A repeat would be a 422 on the POST (a tag is unique within one item), so it goes here.
    expect(validateNewItemSearch({ tag: ['a', ' a ', '', 7, null, 'b'] })).toEqual({
      tag: ['a', 'b'],
    })
  })

  it.each([
    { tag: '' },
    { tag: '   ' },
    { tag: null },
    { tag: [] },
    { tag: ['', 4] },
    { parent: '' },
    {},
  ])('drops %o', (search) => {
    expect(validateNewItemSearch(search)).toEqual({})
  })
})

/**
 * The wiring the unit tests cannot see: the real route tree, so that the validator, the search
 * the component actually reads and the navigation it writes are exercised together.
 */
describe('the items route', () => {
  it('renders the level named by the URL, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/items?parent=root`)
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches. The header's Items link is the
    // one path into this route that does not involve typing a URL. It opens Everything, not the
    // top level (review r1, P2 #15).
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Items' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items`,
    )
  })

  it('puts a typed search term into the URL, replacing rather than stacking history', async () => {
    const { router } = await mountAt(`/inv/${inventory.id}/items?parent=root`)
    await screen.findByText('Item 0')

    // Two edits, because "replacing rather than stacking" is a claim about a *second* settled
    // term landing on top of the first -- but one change event apiece rather than a keystroke
    // apiece, which is seven re-renders of a hundred-tile grid and puts this test within a
    // rerun of vitest's 5 s default on a loaded runner. The first has to reach the URL before
    // the second is typed, or the 250 ms debounce swallows it and there is only ever one edit.
    const box = screen.getByLabelText(/search/i)
    fireEvent.change(box, { target: { value: 'Item 4' } })
    await waitFor(() => expect(router.state.location.search).toMatchObject({ q: 'Item 4' }))
    fireEvent.change(box, { target: { value: 'Item 42' } })

    // `waitFor` from testing-library rather than `vi.waitFor`: the debounce settles on a timer,
    // and only this one wraps the polling in `act`.
    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({ q: 'Item 42', parent: 'root' }),
    )
    expect(await screen.findByText('Item 42')).toBeInTheDocument()
  })

  /**
   * A `validateSearch` can rewrite a key but cannot remove one: a match's search is its parent's
   * raw search merged with the validator's result, so `?sort=bogus` reaches the component
   * whatever the validator said about it. Re-running the validator where the value is used is
   * what keeps a hand-edited URL from reaching the sort switch with a key it has no case for --
   * see the same pattern on `?next=` in `src/routes/auth/routes.tsx`.
   */
  it('renders a sort key the screen does not have as the server order', async () => {
    await mountAt(`/inv/${inventory.id}/items?parent=root&sort=bogus`)
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    expect(screen.getByLabelText('Sort')).toHaveValue('server')
  })

  /**
   * `/items/new` is declared before `/items/$id` because `new` is otherwise a perfectly good
   * value for `$id`: the create screen becomes unreachable and the detail screen 404s on the
   * literal string `new`, which reads as a missing item rather than as a routing mistake.
   */
  it('renders the create screen at /items/new rather than matching it as an id', async () => {
    await mountAt(`/inv/${inventory.id}/items/new`)
    expect(await screen.findByRole('heading', { level: 1, name: /new item/i })).toBeInTheDocument()
  })

  it('pre-fills the tag from ?tag= on the create screen', async () => {
    // The route's half of the lookup screen's "create a new item on this tag": the tag travels
    // as a search parameter, so the link is a URL somebody can send and a reload keeps it.
    await mountAt(`/inv/${inventory.id}/items/new?tag=${LOOKUP_TAG}`)

    expect(await screen.findByRole('heading', { level: 1, name: /new item/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: `Remove tag ${LOOKUP_TAG}` })).toBeInTheDocument()
  })

  it('pre-fills every tag of a list-valued ?tag= on the create screen', async () => {
    // What a trashed hit's link writes: the router JSON-encodes an array value, and this is the
    // href it produces for three tags.
    const tags = [LOOKUP_TAG, 'nfc-04a1b2', '0042']
    await mountAt(`/inv/${inventory.id}/items/new?tag=${encodeURIComponent(JSON.stringify(tags))}`)

    expect(await screen.findByRole('heading', { level: 1, name: /new item/i })).toBeInTheDocument()
    for (const t of tags) {
      expect(screen.getByRole('button', { name: `Remove tag ${t}` })).toBeInTheDocument()
    }
  })

  it('renders the detail screen at /items/$id', async () => {
    await mountAt(`/inv/${inventory.id}/items/${manyItems[0]!.id}`)
    expect(await screen.findByRole('heading', { level: 1, name: 'Item 0' })).toBeInTheDocument()
  })

  it('links from a tile to that item, and from the list to the create screen', async () => {
    // A screen nothing navigates to is a screen nobody reaches, and both of these were plain
    // anchors until this route existed -- a full page load in an SPA, and untyped.
    await mountAt(`/inv/${inventory.id}/items?parent=root`)
    const tile = await screen.findByRole('link', { name: 'Item 0' })
    expect(tile).toHaveAttribute('href', `/inv/${inventory.id}/items/${manyItems[0]!.id}`)
    expect(screen.getByRole('link', { name: /new item/i })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/new`,
    )
  })
})
