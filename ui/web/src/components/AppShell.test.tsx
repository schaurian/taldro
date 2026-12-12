import { cleanup, screen, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ASK_NAV } from '@/ai/copy'
import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { AppShell } from '@/components/AppShell'

import { demoServer, guest, inventory, serverWithAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { mountAt } from '../../test/mountAt'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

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

/**
 * The setup's `matchMedia` answers "no match" to everything, which is the phone layout. This runs
 * `body` with `(min-width: 48em)` -- Mantine's `sm` -- matching, which is the desktop one.
 */
async function asWide(body: () => Promise<void>): Promise<void> {
  const phone = window.matchMedia.bind(window)
  window.matchMedia = (query: string) => ({
    ...phone(query),
    matches: query.includes('min-width: 48em'),
  })
  try {
    await body()
  } finally {
    window.matchMedia = phone
  }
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
      'Printers',
      'People',
      'Invite codes',
    ]) {
      expect(within(nav).getByRole('link', { name })).toBeInTheDocument()
    }
  })

  /**
   * Review r2: the nav lists the overview's screens in the overview's order, each with the
   * overview tile's icon.
   * Mutation: move Inventory settings back above Printers -> the order fails; drop a
   * `leftSection` -> that row has no icon.
   */
  it("lists the overview's screens in the overview's order, each with its icon", async () => {
    await mountShell('owner')
    const links = within(inventoryNav()).getAllByRole('link')
    expect(links.map((a) => a.textContent)).toEqual([
      'Overview',
      'Items',
      'Look up',
      'Trash',
      'People',
      'Invite codes',
      'Printers',
      'Inventory settings',
    ])
    for (const a of links) expect(a.querySelector('svg[data-icon]')).not.toBeNull()
  })

  /**
   * Review r1, P2 #15: the nav's Items link opened "This level" while a bare /items and both apps
   * opened "Everything". It opens Everything now, like every other way into the list.
   * Mutation: put `search={{ parent: 'root' }}` back on the link -> the href ends in `?parent=root`.
   */
  it('opens the item list on Everything, the default every platform shares', async () => {
    await mountShell('owner')
    expect(within(inventoryNav()).getByRole('link', { name: 'Items' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items`,
    )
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
    // Nor Printers: every member may read them (decided question 26); the page hides the writes.
    expect(within(nav).getByRole('link', { name: 'Printers' })).toBeInTheDocument()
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
      // Scan is Look up's "All inventories" now, and no longer an account link (review r1, #8).
      // Mutation: put the Scan link back in `AccountNav` -> this finds it.
      expect(within(nav).queryByRole('link', { name: 'Scan' })).toBeNull()
      unmount()
    }
  })

  it('renders no inventory nav outside an inventory', async () => {
    await mountShell(null)
    expect(screen.queryByRole('navigation', { name: 'Inventory' })).not.toBeInTheDocument()
  })

  /**
   * Review r1, #21: Account and Devices dropped the sidebar and blanked the switcher, so the
   * reader had to pick their inventory again to get anywhere. They keep the last one's nav.
   * Mutation: drop the `fallback` from `inv` in `AppShell` -> no Inventory nav on /account.
   */
  it("keeps the last inventory's navigation beside the account screens", async () => {
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      await mountAt('/account')
      const nav = await screen.findByRole('navigation', { name: 'Inventory' })
      expect(within(nav).getByRole('link', { name: 'Items' })).toHaveAttribute(
        'href',
        expect.stringContaining(`/inv/${inventory.id}/items`),
      )
      expect(await screen.findByRole('combobox', { name: 'Inventory' })).toHaveValue(inventory.id)
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })

  it('does not keep a remembered inventory the reader is no longer in', async () => {
    window.localStorage.setItem('taldro.lastInventory', 'gone-inventory')
    try {
      await mountAt('/account')
      await screen.findByRole('navigation', { name: 'Account' })
      expect(screen.queryByRole('navigation', { name: 'Inventory' })).toBeNull()
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })

  /**
   * Review r2: the header switcher read "Inventories…" on Plan, the inventories list and the scan
   * page. With an inventory to remember it names that one there, as the account screens do; with
   * none it is not drawn.
   * Mutation: restrict `remembered` to `/account` again -> no combobox on /inventories; draw
   * the switcher with no current inventory -> the queryByRole finds it.
   */
  it('names the last inventory on the inventories list, and draws nothing with none', async () => {
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      await mountAt('/inventories')
      expect(await screen.findByRole('combobox', { name: 'Inventory' })).toHaveValue(inventory.id)
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
    cleanup()
    // Nothing remembered: the list itself is there to pick from, and the header names nothing.
    await mountAt('/inventories')
    await screen.findAllByText(inventory.name)
    expect(screen.queryByRole('combobox', { name: 'Inventory' })).not.toBeInTheDocument()
  })
  /**
   * **MUST-RUN mutation MW1 (the nav half).** The way into the chat exists only where the server
   * answers questions. `useAi()` reads as `NO_AI` while the capability query is loading and after
   * it fails, so a nav item that appears and then vanishes is impossible by construction -- and a
   * nav item that appears on a self-hosted server with no provider would be a link to a page that
   * can only 503.
   * Mutation: delete the `ai.ask ?` guard -> the first `queryByRole` finds the link and fails.
   */
  it('offers the ask entry only on a server that answers questions', async () => {
    const off = await mountAt(`/inv/${inventory.id}`)
    await screen.findByRole('navigation', { name: 'Inventory' })
    expect(screen.queryByRole('link', { name: ASK_NAV })).not.toBeInTheDocument()
    off.unmount()

    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inventory.id}`)
    expect(await screen.findByRole('link', { name: ASK_NAV })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/ask`,
    )
  })

  /**
   * Exactly one entry is the current page, and it is the section the reader is in (monochrome
   * spec, section 4: the active entry carries `aria-current`, an ink bar and weight 600). The
   * router on its own calls Overview (`/inv/$inv`) active under every screen of the inventory,
   * and Mantine highlights `[aria-current]` the same as `active` -- two lit entries at once.
   * Mutation: restore `MantineNavLinkAnchor` to a plain `<NavLink component="a" {...props} />` ->
   * the Overview assertion fails, `aria-current="page"` is on it.
   */
  it('marks only the section the reader is in as the current page', async () => {
    await mountAt(`/inv/${inventory.id}/trash`)
    const nav = await screen.findByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Trash' })).toHaveAttribute('aria-current', 'page')
    expect(within(nav).getByRole('link', { name: 'Overview' })).not.toHaveAttribute('aria-current')
    expect(nav.querySelectorAll('[aria-current]')).toHaveLength(1)
  })

  /**
   * The header's account links follow the same rule (spec section 4): one current page. The
   * router calls `/account` active under `/account/tokens` too, so Devices lit two links at once.
   * Mutation (N1): drop `activeOptions={{ exact: true }}` from the Account link -> the Account
   * assertion fails, `aria-current="page"` is on it.
   */
  it('marks only the account screen the reader is on as the current page', async () => {
    const check = async () => {
      const tokens = await mountAt('/account/tokens')
      let nav = await screen.findByRole('navigation', { name: 'Account' })
      expect(within(nav).getByRole('link', { name: 'Devices' })).toHaveAttribute(
        'aria-current',
        'page',
      )
      expect(within(nav).getByRole('link', { name: 'Account' })).not.toHaveAttribute('aria-current')
      expect(nav.querySelectorAll('[aria-current]')).toHaveLength(1)
      tokens.unmount()

      const account = await mountAt('/account')
      nav = await screen.findByRole('navigation', { name: 'Account' })
      expect(within(nav).getByRole('link', { name: 'Account' })).toHaveAttribute(
        'aria-current',
        'page',
      )
      expect(nav.querySelectorAll('[aria-current]')).toHaveLength(1)
      account.unmount()
    }
    // The drawer's copy on a phone, the header's on a desktop: two implementations, one rule.
    await check()
    await asWide(check)
  })

  /**
   * At 390px the header wrapped onto a second row of Scan, Account, Devices and Sign out. On a
   * phone they are the bottom block of the ☰ drawer, and the header is one row: the burger, the
   * wordmark and the switcher. Outside an inventory too, where there was no burger at all.
   * Mutation (H1): render the header's `AccountNav` whatever `wide` says -> the first assertion
   * fails, the account nav is inside the banner.
   * Mutation (H2): put back `hiddenFrom` on an inventory-only burger (render it only when `inv`
   * is set) -> the outside-an-inventory arm finds no menu button.
   */
  it('puts the account links in the ☰ drawer on a phone, and in the header on a desktop', async () => {
    for (const role of ['owner', null] as const) {
      const { unmount } = await mountShell(role)
      const banner = screen.getByRole('banner')
      expect(within(banner).queryByRole('navigation', { name: 'Account' })).toBeNull()
      expect(within(banner).queryByRole('button', { name: 'Sign out' })).toBeNull()
      expect(within(banner).getByRole('button', { name: /menu/i })).toBeInTheDocument()
      const nav = screen.getByRole('navigation', { name: 'Account' })
      expect(within(nav).getByRole('button', { name: 'Sign out' })).toBeInTheDocument()
      expect(screen.getAllByRole('navigation', { name: 'Account' })).toHaveLength(1)
      unmount()
    }

    await asWide(async () => {
      await mountShell('owner')
      const banner = screen.getByRole('banner')
      const nav = within(banner).getByRole('navigation', { name: 'Account' })
      expect(within(nav).getByRole('link', { name: 'Devices' })).toBeInTheDocument()
      expect(within(nav).getByRole('button', { name: 'Sign out' })).toBeInTheDocument()
      expect(screen.getAllByRole('navigation', { name: 'Account' })).toHaveLength(1)
    })
  })

  it('puts the demo banner first on a demo and nothing off it', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(demoServer({ ai_actions: 0 }))),
      http.get(`${base}/me`, () =>
        HttpResponse.json(guest(new Date(Date.now() + 10 * 60_000).toISOString())),
      ),
    )
    await mountShell('owner')
    const strip = await screen.findByRole('region', { name: 'Demo' })
    // 10 or 11: the test setup's clock and msw's answer are not the same instant.
    expect(strip).toHaveTextContent(/^Demo · 1[01] min left/)
    // Above the screen's own content, which is where the verification banner sits.
    expect(strip.compareDocumentPosition(screen.getByText('a screen'))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    )
  })

  it('has no demo banner off demo', async () => {
    await mountShell('owner')
    expect(screen.getByText('a screen')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Demo' })).toBeNull()
  })

  it('caps every screen at the one content width, centred (review #11)', async () => {
    await mountShell('owner')
    const column = screen.getByTestId('content-column')
    expect(column).toContainElement(screen.getByText('a screen'))
    // 880 px; Mantine writes a numeric `maw` in rem scaled by `--mantine-scale`.
    expect(column.style.maxWidth).toBe('calc(55rem * var(--mantine-scale))')
    expect(column.style.marginInline || column.style.marginLeft).toContain('auto')
  })
})
