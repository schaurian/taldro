import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { AppShell } from '@/components/AppShell'

import { inventory } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

/**
 * The nav is a permission boundary as much as a convenience: a link a viewer cannot use is a
 * link to a 403, and a screen an owner cannot reach is a feature they do not have. Both arms
 * are asserted here, for task 9's links as well as task 10's.
 */
async function mountShell(role: Role | null) {
  const value = role === null ? null : { inventory: { ...inventory, role }, caps: caps(role) }
  return renderWithRouter(
    <InventoryContext.Provider value={value}>
      <AppShell>
        <p>a screen</p>
      </AppShell>
    </InventoryContext.Provider>,
  )
}

function inventoryNav(): HTMLElement {
  return screen.getByRole('navigation', { name: 'Inventory' })
}

describe('AppShell', () => {
  it('offers an owner every inventory screen, including the admin-only ones', async () => {
    await mountShell('owner')
    const nav = inventoryNav()
    for (const name of [
      'Overview',
      'Look up',
      'Trash',
      'Inventory settings',
      'People',
      'Invite codes',
    ]) {
      expect(within(nav).getByRole('link', { name })).toBeInTheDocument()
    }
  })

  it('hides the admin-only links from a viewer and keeps the ones a viewer can use', async () => {
    await mountShell('viewer')
    const nav = inventoryNav()
    // Invites is owner-only, and a link to it would be a link to a screen that refuses.
    expect(within(nav).queryByRole('link', { name: 'Invite codes' })).not.toBeInTheDocument()
    // Members is not: every role may read it, and it carries "Leave this inventory", so a
    // viewer without the link is a viewer with no way out.
    expect(within(nav).getByRole('link', { name: 'People' })).toBeInTheDocument()
    expect(within(nav).getByRole('link', { name: 'Overview' })).toBeInTheDocument()
    expect(within(nav).getByRole('link', { name: 'Inventory settings' })).toBeInTheDocument()
    // Neither is Trash: a viewer may read the trash, and it is the only screen that answers
    // "where did that item go" once something has been trashed out from under them.
    expect(within(nav).getByRole('link', { name: 'Trash' })).toBeInTheDocument()
    // Nor Look up: every member may read a lookup, and the one write behind it -- Restore, on a
    // hit that is in the trash -- is a button only a trashed hit draws at all.
    expect(within(nav).getByRole('link', { name: 'Look up' })).toBeInTheDocument()
  })

  it('offers the account screens to every role, inside an inventory and outside one', async () => {
    for (const role of ['viewer', 'owner', null] as const) {
      const { unmount } = await mountShell(role)
      const nav = screen.getByRole('navigation', { name: 'Account' })
      expect(within(nav).getByRole('link', { name: 'Account' })).toHaveAttribute('href', '/account')
      expect(within(nav).getByRole('link', { name: 'Devices' })).toHaveAttribute(
        'href',
        '/account/tokens',
      )
      // `/scan` searches every inventory the account is in, so it is offered outside one too --
      // that is the case it exists for.
      expect(within(nav).getByRole('link', { name: 'Scan' })).toHaveAttribute('href', '/scan')
      unmount()
    }
  })

  it('renders no inventory nav outside an inventory', async () => {
    await mountShell(null)
    expect(screen.queryByRole('navigation', { name: 'Inventory' })).not.toBeInTheDocument()
  })
})
