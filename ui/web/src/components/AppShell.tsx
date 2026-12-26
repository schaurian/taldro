import {
  AppShell as MantineAppShell,
  Box,
  Burger,
  Button,
  Divider,
  Group,
  Stack,
  Text,
} from '@mantine/core'
import { useDisclosure, useMediaQuery } from '@mantine/hooks'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useContext, useEffect, useRef } from 'react'
import type { ReactNode } from 'react'

import { ASK_NAV } from '@/ai/copy'
import { InventoryContext, caps } from '@/api/roles'
import { useAi } from '@/api/useServerInfo'
import { useSession, useSignOut } from '@/auth/useSession'
import { CONTENT_WIDTH } from '@/components/layout'
import { AnchorLink, NavLinkLink } from '@/components/links'
import { NavIcon } from '@/components/navIcons'
import { DemoBanner } from '@/demo/DemoBanner'
import { lastInventory } from '@/lib/lastInventory'
import { useInventories } from '@/routes/inventories/useInventories'
import { PRINTERS_TITLE } from '@/routes/printers/printCopy'

import { InventorySwitcher } from './InventorySwitcher'
import { BrandMark } from './BrandMark'

export function AppShell({ children }: { children: ReactNode }) {
  const session = useSession()
  const signOut = useSignOut()
  const navigate = useNavigate()
  const scoped = useContext(InventoryContext)
  const ai = useAi()
  const pathname = useRouterState({ select: (s) => s.location.pathname })
  const inventories = useInventories()
  /**
   * The inventory whose navigation the shell shows. Inside `/inv/$inv` that is the one on screen;
   * on every other signed-in screen -- Account, Devices, Plan, the inventories list, `/scan` -- it
   * is the one the reader was last in, so those pages keep the sidebar and the switcher keeps its
   * name instead of reading "Inventories…" (design review r1, #21; r2 for Plan, Inventories and
   * scan). A remembered id that is no longer in the list is not used, and with none the switcher
   * is not drawn at all.
   */
  const remembered = scoped === null ? lastInventory() : null
  const fallback =
    remembered === null ? undefined : inventories.data?.find((i) => i.id === remembered)
  const inv = scoped?.inventory.id ?? fallback?.id
  const admin =
    scoped !== null ? scoped.caps.admin : fallback !== undefined && caps(fallback.role).admin
  const main = useRef<HTMLElement>(null)
  const navigated = useRef(false)
  const [opened, { toggle, close }] = useDisclosure(false)
  /**
   * Mantine's `sm`, read synchronously so a desktop's first paint is already the desktop header.
   * The account links render in exactly one place, chosen here, rather than twice with
   * `visibleFrom` / `hiddenFrom` -- CSS hides one copy from the eye and from nothing else.
   */
  const wide =
    useMediaQuery('(min-width: 48em)', false, { getInitialValueInEffect: false }) === true

  /**
   * An SPA route change moves no focus by itself: without this, focus stays on the header link
   * that was clicked, the next Tab walks the rest of the header rather than the screen that
   * just replaced the old one, and a screen reader is left reading the page it was already on.
   * Moving focus to the `<main>` landmark is the whole of what is implemented here -- there is
   * no live region and nothing is announced by name; task 12's accessibility pass is where a
   * route title and its announcement are settled, with a real screen reader to check them.
   *
   * Not on the first render: a fresh load should start where the browser put it. And the
   * landmark rather than a remount -- `key={pathname}` would throw away every child's state on
   * every navigation, and make the inventory query refetch per screen, to move no focus at all.
   */
  useEffect(() => {
    if (!navigated.current) {
      navigated.current = true
      return
    }
    // `preventScroll`: on Back the router has just restored the old scroll position, and a plain
    // focus() scrolls the landmark's top into view -- the top of the page (web audit #1).
    main.current?.focus({ preventScroll: true })
  }, [pathname])

  /**
   * Which nav entry is highlighted. Computed from the live pathname rather than from TanStack's
   * `activeProps`, because the nav's Items entry carries `?parent=root` and an exact match on
   * the whole location would drop the highlight the moment the reader opens a sub-level.
   */
  // `/inv/` with no id when there is no inventory: the navbar is not rendered in that case,
  // and no real pathname can start with it, so every entry reads as inactive.
  const base = `/inv/${inv ?? ''}`

  /**
   * The phone's drawer behaves as the modal it looks like (web audit 2026-12-25, #5): the burger
   * says whether it is open, Escape closes it and puts focus back on the burger, and Tab cycles
   * through the burger and the drawer instead of walking into the page hidden behind it. Only
   * below `sm` -- from `sm` up the same navbar is a permanent column, and trapping focus in a
   * sidebar would lock a desktop reader out of the page.
   */
  const burger = useRef<HTMLButtonElement>(null)
  const drawer = useRef<HTMLDivElement>(null)
  const trapped = opened && !wide
  useEffect(() => {
    if (!trapped) return
    const focusables = () => [
      ...(burger.current === null ? [] : [burger.current]),
      ...(drawer.current?.querySelectorAll<HTMLElement>(
        'a[href], button:not([disabled]), select:not([disabled]), input:not([disabled]), [tabindex]:not([tabindex="-1"])',
      ) ?? []),
    ]
    drawer.current?.querySelector<HTMLElement>('a[href], button:not([disabled])')?.focus()
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        close()
        burger.current?.focus()
        return
      }
      if (e.key !== 'Tab') return
      // Every step is taken here rather than only the two at the ends: the burger sits in the
      // header, so the browser's own next stop after it is the wordmark, not the drawer.
      const list = focusables()
      if (list.length === 0) return
      e.preventDefault()
      const at = list.indexOf(document.activeElement as HTMLElement)
      const next = at === -1 ? 0 : (at + (e.shiftKey ? -1 : 1) + list.length) % list.length
      list[next]!.focus()
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [trapped, close])

  const signOutNow = () =>
    signOut.mutate(undefined, {
      onSettled: () => {
        void navigate({ to: '/signin', search: {}, replace: true })
      },
    })

  return (
    <MantineAppShell
      // One 60px row at every width. Below `sm` the account links and Sign out live in the ☰
      // drawer with the inventory nav, rather than on a second header row: at 390px the wordmark,
      // the switcher, three links and a button wrapped onto two lines and pushed every screen down
      // by 44px.
      header={{ height: 60 }}
      /**
       * The nav is a column from `sm` up and a burger-revealed drawer below it -- which is the
       * phone, which is where this app is used. On a phone the drawer exists outside an inventory
       * too, because it is where the account links are; on a wide screen it is declared only inside
       * an inventory, which is the only time it has anything in it. `AppShell.test` asserts that a
       * signed-in screen with no inventory has no navigation named "Inventory" at all.
       */
      navbar={{
        width: 240,
        breakpoint: 'sm',
        collapsed: { mobile: !opened, desktop: inv === undefined },
      }}
      padding="md"
    >
      <MantineAppShell.Header>
        <Group h="100%" px="md" gap="sm" wrap="nowrap" align="center">
          <Burger
            ref={burger}
            opened={opened}
            onClick={toggle}
            aria-expanded={opened}
            aria-controls="app-navbar"
            hiddenFrom="sm"
            size="sm"
            aria-label={inv === undefined ? 'Menu' : 'Inventory menu'}
          />
          {/* `/`, not `/inventories`: the index route is what "home" means here -- it resumes the
              last inventory when there is one and hands over the list when there is not. */}
          <AnchorLink
            to="/"
            underline="never"
            className="taldro-wordmark"
            fw={700}
            fz="lg"
            style={{ letterSpacing: '-0.02em', whiteSpace: 'nowrap', flex: '0 0 auto' }}
          >
            <BrandMark /> taldro
          </AnchorLink>

          {/* Exactly one switcher in the whole shell. A second copy inside the navbar for
              narrow widths would put two controls named "Inventory" in the accessible tree at
              once, which is ambiguous for `getByLabelText` and for a screen reader alike. Wide
              enough on a desktop for a long inventory name: at 220px "Haushalt (AI slice 2
              smoke)" was cut off beside a header that was otherwise empty. */}
          <Box style={{ flex: '1 1 auto', maxWidth: 420, minWidth: 0 }}>
            <InventorySwitcher {...(inv === undefined ? {} : { current: inv })} />
          </Box>

          {wide ? (
            <AccountNav
              wide
              name={session.data?.display_name ?? ''}
              pathname={pathname}
              onSignOut={signOutNow}
              onNavigate={close}
            />
          ) : null}
        </Group>
      </MantineAppShell.Header>

      <MantineAppShell.Navbar component="div" p="xs" id="app-navbar" ref={drawer}>
        <Stack gap="md" h="100%" style={{ overflowY: 'auto' }}>
          {inv === undefined ? null : (
            <InventoryNav
              inv={inv}
              base={base}
              pathname={pathname}
              ask={ai.ask}
              admin={admin}
              onNavigate={close}
            />
          )}
          {/* Below `sm` only, and then the ONLY copy: one `nav[aria-label="Account"]` in the
              document at a time, so neither a screen reader nor `getByRole` meets two. */}
          {wide ? null : (
            <AccountNav
              wide={false}
              name={session.data?.display_name ?? ''}
              pathname={pathname}
              onSignOut={signOutNow}
              onNavigate={close}
            />
          )}
        </Stack>
      </MantineAppShell.Navbar>

      <MantineAppShell.Main id="main" tabIndex={-1} ref={main}>
        <Box maw={CONTENT_WIDTH} mx="auto" data-testid="content-column">
          {/* First on every signed-in screen, above the verification banner the layout puts at
              the top of `children`: on a demo it is the one thing that is always true. Null off
              demo and for anybody who is not a guest. */}
          <DemoBanner />
          {children}
        </Box>
      </MantineAppShell.Main>
    </MantineAppShell>
  )
}

/**
 * The inventory's own screens. Look up, like Trash and Members, is offered to every role: every
 * member may read a lookup, and the one write behind it -- Restore, on a hit that is in the trash
 * -- is a control only a trashed hit draws at all. Trash, like Members, is offered to every role:
 * a viewer who cannot see what became of an item has no answer to "where did it go". Members is
 * offered to every role -- the screen is readable by all of them and carries "Leave this
 * inventory", and a viewer with no link to it is a viewer with no way out. Invites is behind
 * `caps.admin`, because the screen behind it is.
 */
function InventoryNav({
  inv,
  base,
  pathname,
  ask,
  admin,
  onNavigate,
}: {
  inv: string
  base: string
  pathname: string
  ask: boolean
  admin: boolean
  onNavigate: () => void
}) {
  const isSection = (suffix: string) => pathname.startsWith(`${base}${suffix}`)
  return (
    <nav aria-label="Inventory">
      {/* The overview's order (review r2): the things, finding one, the trash, the people and
          their codes, the printers, the settings -- with Ask, which the overview has no tile for,
          beside Look up, the other way of finding one. Each row carries the overview tile's
          icon, so the two ways in look like one set. */}
      <NavLinkLink
        to="/inv/$inv"
        params={{ inv }}
        label="Overview"
        leftSection={<NavIcon name="overview" />}
        active={pathname === base}
        onClick={onNavigate}
      />
      {/* No `parent`: the nav's Items link opens EVERYTHING, the default the apps open on too
          (review r1, P2 #15: the link said "This level" and "5 things" while a bare /items and both
          apps said "Everything" and "38 items" -- one word, two screens). */}
      <NavLinkLink
        to="/inv/$inv/items"
        params={{ inv }}
        search={{}}
        label="Items"
        leftSection={<NavIcon name="items" />}
        active={isSection('/items')}
        onClick={onNavigate}
      />
      <NavLinkLink
        to="/inv/$inv/lookup"
        params={{ inv }}
        search={{}}
        label="Look up"
        leftSection={<NavIcon name="lookup" />}
        active={isSection('/lookup')}
        onClick={onNavigate}
      />
      {/* Only where the server answers questions. `useAi()` reads as NO_AI while the capability
          query is loading and after it fails, so this cannot flash in and out, and it is never a
          link to a page that can only 503. */}
      {ask ? (
        <NavLinkLink
          to="/inv/$inv/ask"
          params={{ inv }}
          label={ASK_NAV}
          leftSection={<NavIcon name="ask" />}
          active={isSection('/ask')}
          onClick={onNavigate}
        />
      ) : null}
      <NavLinkLink
        to="/inv/$inv/trash"
        params={{ inv }}
        label="Trash"
        leftSection={<NavIcon name="trash" />}
        active={isSection('/trash')}
        onClick={onNavigate}
      />
      <NavLinkLink
        to="/inv/$inv/members"
        params={{ inv }}
        label="People"
        leftSection={<NavIcon name="people" />}
        active={isSection('/members')}
        onClick={onNavigate}
      />
      {admin ? (
        <NavLinkLink
          to="/inv/$inv/invites"
          params={{ inv }}
          label="Invite codes"
          leftSection={<NavIcon name="invites" />}
          active={isSection('/invites')}
          onClick={onNavigate}
        />
      ) : null}
      {/* Every role: the page shows a viewer the printers and hides the writes. */}
      <NavLinkLink
        to="/inv/$inv/printers"
        params={{ inv }}
        label={PRINTERS_TITLE}
        leftSection={<NavIcon name="printers" />}
        active={isSection('/printers')}
        onClick={onNavigate}
      />
      <NavLinkLink
        to="/inv/$inv/settings"
        params={{ inv }}
        label="Inventory settings"
        leftSection={<NavIcon name="settings" />}
        active={isSection('/settings')}
        onClick={onNavigate}
      />
    </nav>
  )
}

/**
 * Both account screens are offered to every role and on every signed-in screen: they belong to the
 * account rather than to an inventory, and Devices is the only place a token can be revoked -- the
 * one control that evicts a device somebody else is holding. `/scan` searches every inventory this
 * account is a member of, so it belongs here rather than in the inventory nav: it is the only screen
 * that answers "where is this label" when the reader has no idea which inventory to look in.
 *
 * A row of text links in the header from `sm` up; the bottom block of the ☰ drawer below it.
 */
function AccountNav({
  wide,
  name,
  pathname,
  onSignOut,
  onNavigate,
}: {
  wide: boolean
  name: string
  pathname: string
  onSignOut: () => void
  onNavigate: () => void
}) {
  if (wide) {
    return (
      <Group component="nav" aria-label="Account" gap="sm" wrap="nowrap" ml="auto">
        <Text size="sm" c="dimmed" visibleFrom="md" lineClamp={1} maw={160}>
          {name}
        </Text>
        {/* The router calls a link current when the location is UNDER it, so Account read as
            current on Devices too: exact for Account. */}
        <AnchorLink to="/account" size="sm" activeOptions={{ exact: true }}>
          Account
        </AnchorLink>
        <AnchorLink to="/account/tokens" size="sm">
          Devices
        </AnchorLink>
        <Button variant="default" size="compact-md" onClick={onSignOut}>
          Sign out
        </Button>
      </Group>
    )
  }
  return (
    <Box component="nav" aria-label="Account" mt="auto">
      <Divider mb="xs" />
      {name === '' ? null : (
        <Text size="sm" c="dimmed" px="sm" py={6} lineClamp={1}>
          {name}
        </Text>
      )}
      <NavLinkLink
        to="/account"
        label="Account"
        active={pathname === '/account'}
        onClick={onNavigate}
      />
      <NavLinkLink
        to="/account/tokens"
        label="Devices"
        active={pathname.startsWith('/account/tokens')}
        onClick={onNavigate}
      />
      <Button variant="default" fullWidth mt="sm" onClick={onSignOut}>
        Sign out
      </Button>
    </Box>
  )
}
