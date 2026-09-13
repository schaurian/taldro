import { Link, useNavigate, useRouterState } from '@tanstack/react-router'
import { useContext, useEffect, useRef } from 'react'
import type { ReactNode } from 'react'

import { InventoryContext } from '@/api/roles'
import { useSession, useSignOut } from '@/auth/useSession'

import { InventorySwitcher } from './InventorySwitcher'

export function AppShell({ children }: { children: ReactNode }) {
  const session = useSession()
  const signOut = useSignOut()
  const navigate = useNavigate()
  const scoped = useContext(InventoryContext)
  const inv = scoped?.inventory.id
  const pathname = useRouterState({ select: (s) => s.location.pathname })
  const main = useRef<HTMLElement>(null)
  const navigated = useRef(false)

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

  return (
    <>
      <header className="shell">
        {/* `/`, not `/inventories`: the index route is what "home" means here -- it resumes the
            last inventory when there is one and hands over the list when there is not. */}
        <Link to="/" className="wordmark">
          taldro
        </Link>
        <InventorySwitcher {...(inv === undefined ? {} : { current: inv })} />
        {inv === undefined ? null : (
          // Look up, like Trash and Members, is offered to every role: every member may read a
          // lookup, and the one write behind it -- Restore, on a hit that is in the trash -- is
          // a control only a trashed hit draws at all.
          // Trash, like Members, is offered to every role: every member may read the trash, and
          // a viewer who cannot see what became of an item has no answer to "where did it go".
          // Members is offered to every role -- the screen is readable by all of them and
          // carries "Leave this inventory", and a viewer with no link to it is a viewer with no
          // way out. Invites is behind `caps.admin`, because the screen behind it is.
          <nav aria-label="Inventory">
            <Link to="/inv/$inv" params={{ inv }}>
              Overview
            </Link>
            {/* `parent: 'root'` rather than no search at all: the header's Items link means
                "the top of this inventory", not the API's flat listing of every live item. */}
            <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
              Items
            </Link>
            <Link to="/inv/$inv/lookup" params={{ inv }} search={{}}>
              Look up
            </Link>
            <Link to="/inv/$inv/trash" params={{ inv }}>
              Trash
            </Link>
            <Link to="/inv/$inv/settings" params={{ inv }}>
              Settings
            </Link>
            <Link to="/inv/$inv/members" params={{ inv }}>
              Members
            </Link>
            {scoped?.caps.admin === true ? (
              <Link to="/inv/$inv/invites" params={{ inv }}>
                Invites
              </Link>
            ) : null}
          </nav>
        )}
        {/* Both account screens are offered to every role and on every signed-in screen: they
            belong to the account rather than to an inventory, and Devices is the only place a
            token can be revoked -- the one control that evicts a device somebody else is
            holding. Neither is gated, because there is nothing here another member's role can
            refuse. */}
        <nav aria-label="Account" className="accountNav">
          <span className="muted">{session.data?.display_name ?? ''}</span>
          {/* `/scan` searches every inventory this account is a member of, so it belongs here
              rather than in the inventory nav -- it is not scoped to one, and it is the only
              screen that answers "where is this label" when the reader has no idea which
              inventory to look in. */}
          <Link to="/scan" search={{}}>
            Scan
          </Link>
          <Link to="/account">Account</Link>
          <Link to="/account/tokens">Devices</Link>
          <button
            type="button"
            onClick={() =>
              signOut.mutate(undefined, {
                onSettled: () => {
                  void navigate({ to: '/signin', search: {}, replace: true })
                },
              })
            }
          >
            Sign out
          </button>
        </nav>
      </header>
      <main id="main" tabIndex={-1} ref={main}>
        {children}
      </main>
    </>
  )
}
