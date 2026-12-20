import { screen, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { OverviewPage } from '@/routes/inventories/OverviewPage'

import { inventory, invite, member, trashEntry } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'
import { renderWithRouter } from '../../../test/renderWithRouter'

/**
 * The overview's list is the second way into every screen inside an inventory, the first being
 * the shell's nav. Both are asserted, and separately, because they are gated separately and a
 * screen reachable only from a header nobody reads is a screen with one way in, not two. The
 * design spec's route table (section 4) names what belongs here: items, trash, members, invites.
 */
async function mountAs(role: Role) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
      <OverviewPage />
    </InventoryContext.Provider>,
  )
}

/** The one `<ul>` on this screen. Scoped, so the assertions cannot drift onto the shell's nav. */
function listLink(name: string): HTMLElement {
  // A counted tile reads "Trash (2)" once its listing lands, and the bare word until then.
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  return within(screen.getByRole('list')).getByRole('link', {
    name: new RegExp(`^${escaped}( \\(\\d+\\))?$`),
  })
}

/** The tiles' names without their counts, which land asynchronously. */
function tileNames(): string[] {
  return within(screen.getByRole('list'))
    .getAllByRole('link')
    .map((a) => (a.textContent ?? '').replace(/ \(\d+\)$/, ''))
}

describe('OverviewPage', () => {
  /**
   * Release polish: each way in is a whole card with a chevron, as on the apps' hub, not a lone
   * underlined teal word in a box. Mutation (O1): drop `className="taldro-stretch"` from a link
   * -> fails.
   */
  it('makes every tile one target, its name in the ink', async () => {
    await mountAs('owner')
    const links = within(screen.getByRole('list')).getAllByRole('link')
    expect(links.length).toBeGreaterThan(5)
    for (const a of links) {
      expect(a).toHaveClass('taldro-stretch')
      expect(a.closest('li')).toHaveClass('taldro-tile')
    }
  })

  /**
   * Review r1, #18: the tiles came in a different order on every platform, and an owner's seventh
   * tile sat alone on a three-column row. One order, and the odd last tile spans the row.
   * Mutation: move the People tile back after Printers -> the order fails; drop `last` -> the
   * settings tile has no `grid-column`.
   */
  it('lists the tiles in the shared order, the odd last one across the row', async () => {
    await mountAs('owner')
    const names = tileNames()
    expect(names).toEqual([
      'Everything in here',
      'Look up',
      'Trash',
      'People',
      'Invite codes',
      'Printers',
      'Inventory settings',
    ])
    expect(listLink('Inventory settings').closest('li')).toHaveStyle({ gridColumn: '1 / -1' })
    expect(screen.getByText('Rename it, export it, delete it.')).toBeInTheDocument()
  })

  it('spans nothing for a viewer, whose six tiles fill their rows', async () => {
    await mountAs('viewer')
    expect(listLink('Inventory settings').closest('li')).not.toHaveStyle({ gridColumn: '1 / -1' })
  })

  it('links an owner to every screen inside the inventory', async () => {
    await mountAs('owner')
    // A bare `/items`, which is Everything -- the default every platform opens the list on, and
    // what the nav's Items link opens too (review r1, P2 #15). The two have to agree or the same
    // word takes a reader to two different screens.
    // Mutation: put `search={{ parent: 'root' }}` back -> the href ends in `?parent=root`.
    expect(listLink('Everything in here')).toHaveAttribute('href', `/inv/${inventory.id}/items`)
    expect(listLink('Trash')).toHaveAttribute('href', `/inv/${inventory.id}/trash`)
    expect(listLink('Inventory settings')).toHaveAttribute('href', `/inv/${inventory.id}/settings`)
    expect(listLink('Printers')).toHaveAttribute('href', `/inv/${inventory.id}/printers`)
    expect(listLink('People')).toHaveAttribute('href', `/inv/${inventory.id}/members`)
    expect(listLink('Invite codes')).toHaveAttribute('href', `/inv/${inventory.id}/invites`)
  })

  it('offers a viewer what a viewer can use, and not the screen that would refuse', async () => {
    await mountAs('viewer')
    const list = screen.getByRole('list')
    // The role gate hides rather than disables, so the link either exists or it does not, and
    // only asserting both sides of it can tell an inverted gate from a correct one.
    expect(within(list).queryByRole('link', { name: /^Invite codes/ })).not.toBeInTheDocument()
    // Trash is not admin-only: every member may read it, and it is the only screen that answers
    // "where did that item go" once somebody else has trashed it.
    expect(listLink('Trash')).toBeInTheDocument()
    // Neither is Members, which carries "Leave this inventory".
    expect(listLink('People')).toBeInTheDocument()
    expect(listLink('Everything in here')).toBeInTheDocument()
    expect(listLink('Inventory settings')).toBeInTheDocument()
    // Printers too, as on the apps' hub: every member may look; the page hides the writes.
    expect(listLink('Printers')).toBeInTheDocument()
  })

  /**
   * Review r2: the tiles carry the apps' hub counts and icons -- "Trash (2)", "People (2)",
   * "Invite codes (1)" -- from each screen's own listing.
   * Mutation: render the bare word instead of `counted(...)` -> the findByRole times out; drop
   * the tile's `NavIcon` -> a tile has no icon.
   */
  it('counts the trash, the people and the codes, and gives every tile its icon', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json([trashEntry(1, 0), trashEntry(2, 0)]),
      ),
      http.get(`${base}/inventories/:inv/members`, () =>
        HttpResponse.json([member(1, 'owner'), member(2, 'editor')]),
      ),
      http.get(`${base}/inventories/:inv/invites`, () => HttpResponse.json([invite(1)])),
    )
    await mountAs('owner')
    const list = screen.getByRole('list')
    expect(await within(list).findByRole('link', { name: 'Trash (2)' })).toBeInTheDocument()
    expect(await within(list).findByRole('link', { name: 'People (2)' })).toBeInTheDocument()
    expect(await within(list).findByRole('link', { name: 'Invite codes (1)' })).toBeInTheDocument()
    for (const li of within(list).getAllByRole('listitem')) {
      expect(li.querySelector('svg[data-icon]')).not.toBeNull()
    }
  })

  it('says whose inventory this is and what is in it', async () => {
    await mountAs('editor')
    expect(screen.getByRole('heading', { level: 1, name: inventory.name })).toBeInTheDocument()
    expect(screen.getByText(/^You can edit · /)).toBeInTheDocument()
  })
})

/** Rows S15 and S16 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android hub', () => {
  it('summarises the inventory the way the hub does (row S15)', async () => {
    await mountAs('owner')
    expect(
      await screen.findByText(/^You are the owner · 3 items · last changed /),
    ).toBeInTheDocument()
    // Never the wire enum, and never a full timestamp: neither is what somebody glancing at the
    // top of a screen is reading for.
    expect(screen.queryByText(/You are owner here/)).not.toBeInTheDocument()
  })

  it('says what you may do here to an editor too (row S15)', async () => {
    await mountAs('editor')
    expect(await screen.findByText(/^You can edit · /)).toBeInTheDocument()
  })

  it('titles its tiles the way the hub does (row S16)', async () => {
    await mountAs('owner')
    const names = tileNames()
    expect(names).toEqual([
      'Everything in here',
      'Look up',
      'Trash',
      'People',
      'Invite codes',
      'Printers',
      'Inventory settings',
    ])
  })
})

/** Survivors of the nightly Stryker run (#77) on OverviewPage.tsx. */
describe('OverviewPage, at its edges', () => {
  /** Mutation: `item_count === 1` -> `false` or `'item'` -> `''` (OverviewPage.tsx:34). */
  it('says "1 item", not "1 items"', async () => {
    await renderWithRouter(
      <InventoryContext.Provider
        value={{ inventory: { ...inventory, item_count: 1 }, caps: caps('owner') }}
      >
        <OverviewPage />
      </InventoryContext.Provider>,
    )
    expect(
      await screen.findByText(/^You are the owner · 1 item · last changed /),
    ).toBeInTheDocument()
  })

  /**
   * The title takes focus when the screen opens, but is not a stop in the tab order.
   * Mutation: `tabIndex={-1}` -> `+1` (OverviewPage.tsx:26).
   */
  it('lets the title take focus without putting it in the tab order', async () => {
    await mountAs('owner')
    expect(screen.getByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
  })

  /**
   * Only the odd last tile spans the row, the list has no bullets, and every tile ends in its
   * chevron.
   * Mutations: the `last = false` default -> `true` (:175) spans every tile; the list's
   * `{ listStyle: 'none' }` -> `{}` or `''` (:52); `ChevronRight`'s body -> `{}` (:203).
   */
  it('spans only the last tile, without bullets, each with its chevron', async () => {
    await mountAs('owner')
    const list = screen.getByRole('list')
    expect(list.style.listStyle).toBe('none')
    const tiles = within(list).getAllByRole('listitem')
    expect(tiles.filter((li) => li.style.gridColumn !== '')).toHaveLength(1)
    for (const li of tiles) {
      expect(li.querySelector('svg:not([data-icon])')).not.toBeNull()
    }
  })
})
