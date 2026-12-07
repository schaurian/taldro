import { AppShell as MantineAppShell, Box, Burger, Button, Group, Text } from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useContext, useEffect, useRef } from 'react'
import type { ReactNode } from 'react'

import { ASK_NAV } from '@/ai/copy'
import { InventoryContext } from '@/api/roles'
import { useAi } from '@/api/useServerInfo'
import { useSession, useSignOut } from '@/auth/useSession'
import { AnchorLink, NavLinkLink } from '@/components/links'
import { DemoBanner } from '@/demo/DemoBanner'
import { PRINTERS_TITLE } from '@/routes/printers/printCopy'

import { InventorySwitcher } from './InventorySwitcher'
import { BrandMark } from './BrandMark'

export function AppShell({ children }: { children: ReactNode }) {
  const session = useSession()
  const signOut = useSignOut()
  const navigate = useNavigate()
  const scoped = useContext(InventoryContext)
  const ai = useAi()
  const inv = scoped?.inventory.id
  const pathname = useRouterState({ select: (s) => s.location.pathname })
  const main = useRef<HTMLElement>(null)
  const navigated = useRef(false)
  const [opened, { toggle, close }] = useDisclosure(false)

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
    main.current?.focus()
  }, [pathname])

  /**
   * Which nav entry is highlighted. Computed from the live pathname rather than from TanStack's
   * `activeProps`, because the nav's Items entry carries `?parent=root` and an exact match on
   * the whole location would drop the highlight the moment the reader opens a sub-level.
   */
  // `/inv/` with no id when there is no inventory: the navbar is not rendered in that case,
  // and no real pathname can start with it, so every entry reads as inactive.
  const base = `/inv/${inv ?? ''}`
  const isSection = (suffix: string) => pathname.startsWith(`${base}${suffix}`)

  return (
    <MantineAppShell
      // Two rows on a phone, one from `sm` up. At 412px the wordmark, the switcher, both
      // account links and Sign out do not fit on one line -- they were being clipped -- and
      // every one of them is offered on every signed-in screen by design, so none can be
      // dropped. The header grows instead.
      header={{ height: { base: 104, sm: 60 } }}
      /**
       * The nav is a column from `sm` up and a burger-revealed drawer below it -- which is the
       * phone, which is where this app is used. Declared only inside an inventory: the shell
       * outside one has nothing to put in it, and `AppShell.test` asserts that a signed-in
       * screen with no inventory has no navigation named "Inventory" at all.
       */
      {...(inv === undefined
        ? {}
        : {
            navbar: {
              width: 240,
              breakpoint: 'sm' as const,
              collapsed: { mobile: !opened },
            },
          })}
      padding="md"
    >
      <MantineAppShell.Header>
        <Group h="100%" px="md" py="xs" gap="sm" wrap="wrap" align="center">
          {inv === undefined ? null : (
            <Burger
              opened={opened}
              onClick={toggle}
              hiddenFrom="sm"
              size="sm"
              aria-label="Inventory menu"
            />
          )}
          {/* `/`, not `/inventories`: the index route is what "home" means here -- it resumes the
              last inventory when there is one and hands over the list when there is not. */}
          <AnchorLink
            to="/"
            underline="never"
            fw={750}
            fz="lg"
            style={{ letterSpacing: '-0.02em' }}
          >
            <BrandMark /> taldro
          </AnchorLink>

          {/* Exactly one switcher in the whole shell. A second copy inside the navbar for
              narrow widths would put two controls named "Inventory" in the accessible tree at
              once, which is ambiguous for `getByLabelText` and for a screen reader alike. */}
          <Box style={{ flex: '1 1 140px', maxWidth: 220, minWidth: 0 }}>
            <InventorySwitcher {...(inv === undefined ? {} : { current: inv })} />
          </Box>

          {/* Both account screens are offered to every role and on every signed-in screen: they
              belong to the account rather than to an inventory, and Devices is the only place a
              token can be revoked -- the one control that evicts a device somebody else is
              holding. Neither is gated, because there is nothing here another member's role can
              refuse. */}
          <Group component="nav" aria-label="Account" gap="sm" wrap="nowrap" ml="auto">
            <Text size="sm" c="dimmed" visibleFrom="md" lineClamp={1} maw={160}>
              {session.data?.display_name ?? ''}
            </Text>
            {/* `/scan` searches every inventory this account is a member of, so it belongs here
                rather than in the inventory nav -- it is not scoped to one, and it is the only
                screen that answers "where is this label" when the reader has no idea which
                inventory to look in. */}
            {/* The router calls a link current when the location is UNDER it, with the same
                search: so Account read as current on Devices too, and Scan not at all once a tag
                was in the search. Exact for Account, any search for Scan. */}
            <AnchorLink to="/scan" search={{}} size="sm" activeOptions={{ includeSearch: false }}>
              Scan
            </AnchorLink>
            <AnchorLink to="/account" size="sm" activeOptions={{ exact: true }}>
              Account
            </AnchorLink>
            <AnchorLink to="/account/tokens" size="sm">
              Devices
            </AnchorLink>
            <Button
              variant="default"
              size="compact-md"
              onClick={() =>
                signOut.mutate(undefined, {
                  onSettled: () => {
                    void navigate({ to: '/signin', search: {}, replace: true })
                  },
                })
              }
            >
              Sign out
            </Button>
          </Group>
        </Group>
      </MantineAppShell.Header>

      {inv === undefined ? null : (
        // `component="div"`: `AppShell.Navbar` is a `<nav>` by default, and a second unnamed
        // navigation landmark wrapping the named one is a landmark that says nothing. The
        // `<nav aria-label="Inventory">` inside is the one the whole app -- and every test --
        // means by "the inventory nav".
        <MantineAppShell.Navbar component="div" p="xs">
          <nav aria-label="Inventory">
            {/* Look up, like Trash and Members, is offered to every role: every member may read
                a lookup, and the one write behind it -- Restore, on a hit that is in the trash
                -- is a control only a trashed hit draws at all.
                Trash, like Members, is offered to every role: every member may read the trash,
                and a viewer who cannot see what became of an item has no answer to "where did it
                go". Members is offered to every role -- the screen is readable by all of them
                and carries "Leave this inventory", and a viewer with no link to it is a viewer
                with no way out. Invites is behind `caps.admin`, because the screen behind it is. */}
            <NavLinkLink
              to="/inv/$inv"
              params={{ inv }}
              label="Overview"
              active={pathname === base}
              onClick={close}
            />
            {/* `parent: 'root'` rather than no search at all: the nav's Items link means "the top
                of this inventory", not the API's flat listing of every live item. */}
            <NavLinkLink
              to="/inv/$inv/items"
              params={{ inv }}
              search={{ parent: 'root' }}
              label="Items"
              active={isSection('/items')}
              onClick={close}
            />
            <NavLinkLink
              to="/inv/$inv/lookup"
              params={{ inv }}
              search={{}}
              label="Look up"
              active={isSection('/lookup')}
              onClick={close}
            />
            <NavLinkLink
              to="/inv/$inv/trash"
              params={{ inv }}
              label="Trash"
              active={isSection('/trash')}
              onClick={close}
            />
            {/* Only where the server answers questions. `useAi()` reads as NO_AI while the
                capability query is loading and after it fails, so this cannot flash in and out,
                and it is never a link to a page that can only 503. */}
            {ai.ask ? (
              <NavLinkLink
                to="/inv/$inv/ask"
                params={{ inv }}
                label={ASK_NAV}
                active={isSection('/ask')}
                onClick={close}
              />
            ) : null}
            <NavLinkLink
              to="/inv/$inv/settings"
              params={{ inv }}
              label="Inventory settings"
              active={isSection('/settings')}
              onClick={close}
            />
            {/* Every role: the page shows a viewer the printers and hides the writes. */}
            <NavLinkLink
              to="/inv/$inv/printers"
              params={{ inv }}
              label={PRINTERS_TITLE}
              active={isSection('/printers')}
              onClick={close}
            />
            <NavLinkLink
              to="/inv/$inv/members"
              params={{ inv }}
              label="People"
              active={isSection('/members')}
              onClick={close}
            />
            {scoped?.caps.admin === true ? (
              <NavLinkLink
                to="/inv/$inv/invites"
                params={{ inv }}
                label="Invite codes"
                active={isSection('/invites')}
                onClick={close}
              />
            ) : null}
          </nav>
        </MantineAppShell.Navbar>
      )}

      <MantineAppShell.Main id="main" tabIndex={-1} ref={main}>
        <Box maw={1100} mx="auto">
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
