import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { OverviewPage } from '@/routes/inventories/OverviewPage'

import { inventory } from '../../../test/fixtures'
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
  return within(screen.getByRole('list')).getByRole('link', { name })
}

describe('OverviewPage', () => {
  it('links an owner to every screen inside the inventory', async () => {
    await mountAs('owner')
    // `?parent=root` rather than a bare `/items`: this link means "the top of this inventory",
    // not the API's flat listing of every live item, which is what the header's Items link says
    // too. The two have to agree or the same word takes a reader to two different screens.
    expect(listLink('Items')).toHaveAttribute('href', `/inv/${inventory.id}/items?parent=root`)
    expect(listLink('Trash')).toHaveAttribute('href', `/inv/${inventory.id}/trash`)
    expect(listLink('Settings')).toHaveAttribute('href', `/inv/${inventory.id}/settings`)
    expect(listLink('Members')).toHaveAttribute('href', `/inv/${inventory.id}/members`)
    expect(listLink('Invites')).toHaveAttribute('href', `/inv/${inventory.id}/invites`)
  })

  it('offers a viewer what a viewer can use, and not the screen that would refuse', async () => {
    await mountAs('viewer')
    const list = screen.getByRole('list')
    // The role gate hides rather than disables, so the link either exists or it does not, and
    // only asserting both sides of it can tell an inverted gate from a correct one.
    expect(within(list).queryByRole('link', { name: 'Invites' })).not.toBeInTheDocument()
    // Trash is not admin-only: every member may read it, and it is the only screen that answers
    // "where did that item go" once somebody else has trashed it.
    expect(listLink('Trash')).toBeInTheDocument()
    // Neither is Members, which carries "Leave this inventory".
    expect(listLink('Members')).toBeInTheDocument()
    expect(listLink('Items')).toBeInTheDocument()
    expect(listLink('Settings')).toBeInTheDocument()
  })

  it('says whose inventory this is and what is in it', async () => {
    await mountAs('editor')
    expect(screen.getByRole('heading', { level: 1, name: inventory.name })).toBeInTheDocument()
    expect(screen.getByText(/you are editor here/i)).toBeInTheDocument()
  })
})
