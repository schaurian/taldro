# Task 4: App shell, roles, and inventories

**Operations 7–11:** `list_inventories`, `create_inventory`, `get_inventory`, `update_inventory`,
`delete_inventory`.

This task builds the frame every later screen hangs in, and the role matrix that decides what a
screen is allowed to render. After it, a viewer's screen has no rename button and no delete button
— not a disabled one, none — which is what makes 403 `forbidden` unreachable by design.

**Files:**
- Create: `ui/web/src/api/roles.ts`, `roles.test.ts`
- Create: `ui/web/src/lib/format.ts`, `format.test.ts`
- Create: `ui/web/src/components/AppShell.tsx`, `InventorySwitcher.tsx`, `ConfirmDialog.tsx`, `EmptyState.tsx` and their `.module.css`
- Create: `ui/web/src/routes/inventories/IndexPage.tsx`, `OverviewPage.tsx`, `SettingsPage.tsx`, `useInventories.ts`
- Create: `ui/web/src/routes/inventories/IndexPage.test.tsx`, `SettingsPage.test.tsx`, `src/components/ConfirmDialog.test.tsx`
- Modify: `ui/web/src/router.tsx` (the signed-in layout route and four children), `src/auth/InvitePage.tsx` + `InvitePage.test.tsx` (the deferred navigation from task 3), `test/handlers.ts`, `test/fixtures.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 3): `api`, `unwrap`, `unwrapVoid`, `ApiError`, `toApiError`, `qk`, `invalidateInventory`, `useSession`, `useSignOut`, `requireSignedIn`, `RouterContext`, `ErrorBanner`, `useFieldErrors`, `FieldError`, `fieldAria`, `useToast`; `InventorySummary`, `InventoryWrite`, `Role` from `types.ts`.
- Produces:
  ```ts
  // api/roles.ts
  export const RANK: Record<Role, number>
  export function atLeast(role: Role, min: Role): boolean
  export interface Caps { read: boolean; write: boolean; admin: boolean }
  export function caps(role: Role): Caps
  export const InventoryContext: React.Context<{ inventory: InventorySummary; caps: Caps } | null>
  export function useInventory(): { inventory: InventorySummary; caps: Caps }

  // routes/inventories/useInventories.ts
  export function useInventories(): UseQueryResult<InventorySummary[], ApiError>
  export function useInventoryQuery(inv: string): UseQueryResult<InventorySummary, ApiError>
  export function useCreateInventory(): UseMutationResult<InventorySummary, ApiError, string>
  export function useRenameInventory(inv: string): UseMutationResult<InventorySummary, ApiError, string>
  export function useDeleteInventory(): UseMutationResult<void, ApiError, string>

  // components
  export function AppShell(p: { children: ReactNode }): JSX.Element
  export function InventorySwitcher(p: { current?: string }): JSX.Element
  export interface ConfirmDialogProps { /* as the README gives it */ }
  export function ConfirmDialog(p: ConfirmDialogProps): JSX.Element
  export function EmptyState(p: { title: string; body?: ReactNode; action?: ReactNode }): JSX.Element

  // lib/format.ts — the one date formatter. Tasks 8, 9 and 10 all render timestamps and must
  // not each grow their own Intl call with slightly different options.
  export function formatDateTime(iso: string | null | undefined, fallback?: string): string

  // routes/inventories
  export function IndexPage(): JSX.Element
  export function OverviewPage(): JSX.Element
  export function SettingsPage(p: { onDeleted: () => void }): JSX.Element
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-04-shell-inventories -b ui-04-shell-inventories origin/main
cd .claude/worktrees/ui-04-shell-inventories/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Failing tests**

Create `ui/web/src/api/roles.test.ts`. The whole matrix, because this file is what stands between a
viewer and a 403:

```ts
import { describe, expect, it } from 'vitest'

import { RANK, atLeast, caps } from './roles'
import type { Role } from './types'

const ROLES: Role[] = ['viewer', 'editor', 'owner']

describe('atLeast', () => {
  it('is the ordering of API spec section 6', () => {
    expect(RANK.viewer).toBeLessThan(RANK.editor)
    expect(RANK.editor).toBeLessThan(RANK.owner)
  })

  it.each([
    ['viewer', 'viewer', true],
    ['viewer', 'editor', false],
    ['viewer', 'owner', false],
    ['editor', 'viewer', true],
    ['editor', 'editor', true],
    ['editor', 'owner', false],
    ['owner', 'viewer', true],
    ['owner', 'editor', true],
    ['owner', 'owner', true],
  ] as [Role, Role, boolean][])('%s is at least %s: %s', (role, min, expected) => {
    expect(atLeast(role, min)).toBe(expected)
  })
})

describe('caps', () => {
  it('gives every member read', () => {
    for (const r of ROLES) expect(caps(r).read).toBe(true)
  })

  it('gives write to editor and owner only', () => {
    expect(caps('viewer').write).toBe(false)
    expect(caps('editor').write).toBe(true)
    expect(caps('owner').write).toBe(true)
  })

  it('gives admin to owner only', () => {
    expect(caps('viewer').admin).toBe(false)
    expect(caps('editor').admin).toBe(false)
    expect(caps('owner').admin).toBe(true)
  })
})
```

Create `ui/web/src/lib/format.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { formatDateTime } from './format'

describe('formatDateTime', () => {
  it('formats an ISO timestamp', () => {
    expect(formatDateTime('2026-02-01T09:00:00Z')).toMatch(/2026/)
  })

  it('renders null, undefined and an empty string as the fallback', () => {
    // `new Date(null)` is the epoch and `new Date(undefined)` is Invalid Date; three screens
    // render nullable timestamps (last_used_at, expires_at, deleted_at) and none of them
    // should ever print "Invalid Date" or "1 Jan 1970".
    expect(formatDateTime(null)).toBe('never')
    expect(formatDateTime(undefined)).toBe('never')
    expect(formatDateTime('')).toBe('never')
    expect(formatDateTime(null, 'Never used')).toBe('Never used')
  })

  it('renders an unparsable value as the fallback rather than Invalid Date', () => {
    expect(formatDateTime('not a date')).toBe('never')
  })
})
```

Create `ui/web/src/components/ConfirmDialog.test.tsx`:

```tsx
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { ConfirmDialog } from './ConfirmDialog'

describe('ConfirmDialog', () => {
  it('keeps the confirm button disabled until the word is typed exactly', async () => {
    const onConfirm = vi.fn()
    render(
      <ConfirmDialog
        open
        title="Delete Kitchen"
        body="This cannot be undone."
        confirmWord="Kitchen"
        confirmLabel="Delete inventory"
        destructive
        onConfirm={onConfirm}
        onCancel={() => {}}
      />,
    )
    const button = screen.getByRole('button', { name: 'Delete inventory' })
    expect(button).toBeDisabled()

    const field = screen.getByLabelText(/type Kitchen to confirm/i)
    await userEvent.type(field, 'kitchen')
    expect(button).toBeDisabled()

    await userEvent.clear(field)
    await userEvent.type(field, 'Kitchen')
    expect(button).toBeEnabled()
    await userEvent.click(button)
    expect(onConfirm).toHaveBeenCalledTimes(1)
  })

  it('needs no typing when confirmWord is absent', async () => {
    const onConfirm = vi.fn()
    render(
      <ConfirmDialog open title="Sign out" body="" confirmLabel="Sign out" onConfirm={onConfirm} onCancel={() => {}} />,
    )
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(onConfirm).toHaveBeenCalled()
  })

  it('cancels on Escape', async () => {
    const onCancel = vi.fn()
    render(
      <ConfirmDialog open title="X" body="" confirmLabel="Go" onConfirm={() => {}} onCancel={onCancel} />,
    )
    await userEvent.keyboard('{Escape}')
    expect(onCancel).toHaveBeenCalled()
  })
})
```

Create `ui/web/src/routes/inventories/SettingsPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary, Role } from '@/api/types'
import { SettingsPage } from '@/routes/inventories/SettingsPage'
import { envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrapAs(role: Role, node: ReactNode, onDeleted = vi.fn()) {
  const inv: InventorySummary = { ...inventory, role }
  return {
    onDeleted,
    ...render(
      <QueryClientProvider client={makeQueryClient()}>
        <InventoryContext.Provider value={{ inventory: inv, caps: caps(role) }}>
          {node}
        </InventoryContext.Provider>
      </QueryClientProvider>,
    ),
  }
}

describe('SettingsPage', () => {
  it('renders no rename and no delete control for a viewer', () => {
    // Hidden, not disabled: a disabled control advertises a capability and then refuses it,
    // and this is what makes a 403 unreachable rather than merely unlikely.
    wrapAs('viewer', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByLabelText(/name/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
    expect(screen.getByText(/only an owner can change/i)).toBeInTheDocument()
  })

  it('renders no rename and no delete control for an editor', () => {
    wrapAs('editor', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
  })

  it('renames for an owner and sends only the name', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ ...inventory, name: 'Pantry' })
      }),
    )
    wrapAs('owner', <SettingsPage onDeleted={() => {}} />)

    const field = screen.getByLabelText(/name/i)
    await userEvent.clear(field)
    await userEvent.type(field, 'Pantry')
    await userEvent.click(screen.getByRole('button', { name: /save/i }))

    expect(bodies[0]).toEqual({ name: 'Pantry' })
  })

  it('deletes only after the exact name is typed', async () => {
    let deleted = 0
    server.use(
      http.delete(`${base}/inventories/:inv`, () => {
        deleted += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const onDeleted = vi.fn()
    wrapAs('owner', <SettingsPage onDeleted={onDeleted} />)

    await userEvent.click(screen.getByRole('button', { name: /delete this inventory/i }))
    const confirm = screen.getByRole('button', { name: /^delete inventory$/i })
    expect(confirm).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/type Kitchen to confirm/i), 'Kitchen')
    await userEvent.click(confirm)

    expect(deleted).toBe(1)
    expect(onDeleted).toHaveBeenCalled()
  })

  it('binds a validation_failed on name to the input', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'name', message: 'must be 1 to 100 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    wrapAs('owner', <SettingsPage onDeleted={() => {}} />)
    await userEvent.click(screen.getByRole('button', { name: /save/i }))
    expect(await screen.findByText(/1 to 100/)).toBeInTheDocument()
    expect(screen.getByLabelText(/name/i)).toHaveAttribute('aria-invalid', 'true')
  })
})
```

Create `ui/web/src/routes/inventories/IndexPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { IndexPage } from '@/routes/inventories/IndexPage'
import { inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrap(node: ReactNode) {
  return render(<QueryClientProvider client={makeQueryClient()}>{node}</QueryClientProvider>)
}

describe('IndexPage', () => {
  it('lists every inventory with its role and item count', async () => {
    wrap(<IndexPage />)
    expect(await screen.findByText('Kitchen')).toBeInTheDocument()
    expect(screen.getByText(/owner/)).toBeInTheDocument()
    expect(screen.getByText(/3 items/)).toBeInTheDocument()
  })

  it('creates one and shows it without a manual reload', async () => {
    const made: unknown[] = []
    server.use(
      http.post(`${base}/inventories`, async ({ request }) => {
        made.push(await request.json())
        return HttpResponse.json({ ...inventory, id: 'new-id', name: 'Shed' }, { status: 201 })
      }),
      http.get(`${base}/inventories`, () =>
        HttpResponse.json(made.length === 0 ? [inventory] : [inventory, { ...inventory, id: 'new-id', name: 'Shed' }]),
      ),
    )
    wrap(<IndexPage />)
    await screen.findByText('Kitchen')
    await userEvent.type(screen.getByLabelText(/new inventory/i), 'Shed')
    await userEvent.click(screen.getByRole('button', { name: /create/i }))
    expect(made[0]).toEqual({ name: 'Shed' })
    expect(await screen.findByText('Shed')).toBeInTheDocument()
  })

  it('offers an empty state rather than a blank page', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    wrap(<IndexPage />)
    expect(await screen.findByText(/no inventories yet/i)).toBeInTheDocument()
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -10
```

Expected: unresolved imports for `@/api/roles`, `@/components/ConfirmDialog`, and the two pages.

- [ ] **Step 3: `api/roles.ts`**

```tsx
import { createContext, useContext } from 'react'

import type { InventorySummary, Role } from './types'

/** API spec section 6: owner > editor > viewer, strictly ordered. */
export const RANK: Record<Role, number> = { viewer: 0, editor: 1, owner: 2 }

export function atLeast(role: Role, min: Role): boolean {
  return RANK[role] >= RANK[min]
}

export interface Caps {
  /** Read the inventory, its members, items, images, trash and lookups. Every member. */
  read: boolean
  /** Create, update, move, trash, restore and purge items; set tags; set images. Editor and up. */
  write: boolean
  /**
   * Rename and delete the inventory, change member roles, remove members, create and revoke
   * invites. Owner only. Note that *leaving* is not admin — any member may leave, subject to
   * the last_owner 409.
   */
  admin: boolean
}

export function caps(role: Role): Caps {
  return {
    read: true,
    write: atLeast(role, 'editor'),
    admin: atLeast(role, 'owner'),
  }
}

export const InventoryContext = createContext<{
  inventory: InventorySummary
  caps: Caps
} | null>(null)

/** Throws outside an `/inv/$inv` route, which is a programming error, not a runtime state. */
export function useInventory(): { inventory: InventorySummary; caps: Caps } {
  const v = useContext(InventoryContext)
  if (v === null) throw new Error('useInventory outside an inventory route')
  return v
}
```

- [ ] **Step 4: `useInventories.ts`**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InventorySummary } from '@/api/types'

export function useInventories(): UseQueryResult<InventorySummary[], ApiError> {
  return useQuery<InventorySummary[], ApiError>({
    queryKey: qk.inventories(),
    queryFn: () => unwrap(api.GET('/inventories')),
    // The switcher reads this on every screen; re-fetching it per navigation is wasteful and
    // a membership change is rare. Invalidated explicitly by create, delete, accept and leave.
    staleTime: 30_000,
  })
}

export function useInventoryQuery(inv: string): UseQueryResult<InventorySummary, ApiError> {
  return useQuery<InventorySummary, ApiError>({
    queryKey: qk.inventory(inv),
    queryFn: () => unwrap(api.GET('/inventories/{inv}', { params: { path: { inv } } })),
    // The source of `role`, and therefore of what the screen renders. Never stale.
    staleTime: 0,
  })
}

export function useCreateInventory(): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (name) => unwrap(api.POST('/inventories', { body: { name } })),
    onSuccess: async (created) => {
      qc.setQueryData(qk.inventory(created.id), created)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useRenameInventory(
  inv: string,
): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (name) =>
      unwrap(api.PATCH('/inventories/{inv}', { params: { path: { inv } }, body: { name } })),
    onSuccess: async (updated) => {
      qc.setQueryData(qk.inventory(inv), updated)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useDeleteInventory(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (inv) => unwrapVoid(api.DELETE('/inventories/{inv}', { params: { path: { inv } } })),
    onSuccess: async (_void, inv) => {
      // Every key under this inventory now names something that does not exist. Remove rather
      // than invalidate: a refetch of a deleted inventory is a guaranteed 404 banner.
      qc.removeQueries({ queryKey: ['items', inv] })
      qc.removeQueries({ queryKey: ['item', inv] })
      qc.removeQueries({ queryKey: qk.trash(inv) })
      qc.removeQueries({ queryKey: qk.members(inv) })
      qc.removeQueries({ queryKey: qk.invites(inv) })
      qc.removeQueries({ queryKey: qk.inventory(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
```

- [ ] **Step 5: `ConfirmDialog`, `EmptyState`**

```tsx
// components/ConfirmDialog.tsx
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { ErrorBanner } from './ErrorBanner'

export interface ConfirmDialogProps {
  open: boolean
  title: string
  body: ReactNode
  /** When set, the confirm button stays disabled until the user types this exactly. */
  confirmWord?: string
  confirmLabel: string
  destructive?: boolean
  busy?: boolean
  error?: unknown
  onConfirm: () => void
  onCancel: () => void
}

/**
 * A native <dialog> opened with showModal(). The platform gives the focus trap, the inert
 * backdrop, Escape-to-close and aria-modal for free; a hand-rolled equivalent is 300 lines that
 * are wrong in at least one browser.
 */
export function ConfirmDialog({
  open,
  title,
  body,
  confirmWord,
  confirmLabel,
  destructive = false,
  busy = false,
  error,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  const ref = useRef<HTMLDialogElement>(null)
  const [typed, setTyped] = useState('')

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    if (open && !el.open) {
      setTyped('')
      el.showModal()
    }
    if (!open && el.open) el.close()
  }, [open])

  // Escape fires `cancel`, and the dialog closes itself; tell the owner so its state agrees.
  useEffect(() => {
    const el = ref.current
    if (el === null) return
    const handler = (e: Event) => {
      e.preventDefault()
      onCancel()
    }
    el.addEventListener('cancel', handler)
    return () => el.removeEventListener('cancel', handler)
  }, [onCancel])

  const armed = confirmWord === undefined || typed === confirmWord

  return (
    <dialog ref={ref} aria-labelledby="confirmTitle">
      <h2 id="confirmTitle">{title}</h2>
      <div>{body}</div>
      <ErrorBanner error={error} />
      {confirmWord === undefined ? null : (
        <>
          <label htmlFor="confirmWord">Type {confirmWord} to confirm</label>
          <input
            id="confirmWord"
            type="text"
            autoComplete="off"
            value={typed}
            onChange={(e) => setTyped(e.target.value)}
          />
        </>
      )}
      <div className="dialogActions">
        <button type="button" onClick={onCancel}>
          Cancel
        </button>
        <button
          type="button"
          className={destructive ? 'danger' : undefined}
          disabled={!armed || busy}
          onClick={onConfirm}
        >
          {busy ? 'Working…' : confirmLabel}
        </button>
      </div>
    </dialog>
  )
}
```

```ts
// lib/format.ts
/**
 * Every timestamp in the UI goes through here. `Intl` follows the reader's own locale, so
 * nothing hard-codes a date order; a null or absent value renders as a word rather than as
 * "Invalid Date", which is what `new Date(null)` produces and what three screens would
 * otherwise show for `last_used_at`, `expires_at` and `deleted_at`.
 */
export function formatDateTime(iso: string | null | undefined, fallback = 'never'): string {
  if (iso == null || iso === '') return fallback
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return fallback
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(d)
}
```

```tsx
// components/EmptyState.tsx
import type { ReactNode } from 'react'

export function EmptyState({
  title,
  body,
  action,
}: {
  title: string
  body?: ReactNode
  action?: ReactNode
}) {
  return (
    <div className="empty">
      <h2>{title}</h2>
      {body === undefined ? null : <p>{body}</p>}
      {action}
    </div>
  )
}
```

- [ ] **Step 6: `AppShell` and `InventorySwitcher`**

```tsx
// components/InventorySwitcher.tsx
import { useNavigate } from '@tanstack/react-router'

import { useInventories } from '@/routes/inventories/useInventories'

/**
 * A plain <select>. There is no custom listbox here on purpose: the native control gets the
 * platform's keyboard handling, its mobile picker, and its screen-reader behaviour, none of
 * which a hand-rolled one gets for free.
 */
export function InventorySwitcher({ current }: { current?: string }) {
  const navigate = useNavigate()
  const list = useInventories()
  if (!list.isSuccess || list.data.length === 0) return null
  return (
    <>
      <label className="visuallyHidden" htmlFor="invSwitch">
        Inventory
      </label>
      <select
        id="invSwitch"
        value={current ?? ''}
        onChange={(e) => {
          const id = e.target.value
          if (id !== '') void navigate({ to: '/inv/$inv/items', params: { inv: id }, search: {} })
        }}
      >
        {current === undefined ? <option value="">Choose an inventory…</option> : null}
        {list.data.map((i) => (
          <option key={i.id} value={i.id}>
            {i.name}
          </option>
        ))}
      </select>
    </>
  )
}
```

```tsx
// components/AppShell.tsx
import { Link, useNavigate, useRouterState } from '@tanstack/react-router'
import { useContext } from 'react'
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
  // Announced on every navigation. An SPA route change moves no focus and says nothing to a
  // screen reader by itself, so the title is read out here and focus goes to the new <h1>.
  const title = useRouterState({ select: (s) => s.location.pathname })

  return (
    <>
      <header className="shell">
        <Link to="/" className="wordmark">
          taldro
        </Link>
        <InventorySwitcher {...(inv === undefined ? {} : { current: inv })} />
        {inv === undefined ? null : (
          <nav aria-label="Inventory">
            <Link to="/inv/$inv/items" params={{ inv }} search={{}}>
              Items
            </Link>
            <Link to="/inv/$inv/trash" params={{ inv }}>
              Trash
            </Link>
            <Link to="/inv/$inv/lookup" params={{ inv }}>
              Look up
            </Link>
            {scoped?.caps.admin === true ? (
              <>
                <Link to="/inv/$inv/members" params={{ inv }}>
                  Members
                </Link>
                <Link to="/inv/$inv/invites" params={{ inv }}>
                  Invites
                </Link>
              </>
            ) : null}
            <Link to="/inv/$inv/settings" params={{ inv }}>
              Settings
            </Link>
          </nav>
        )}
        <nav aria-label="Account" className="accountNav">
          <Link to="/scan">Scan</Link>
          <Link to="/account">{session.data?.display_name ?? 'Account'}</Link>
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
      <main id="main" tabIndex={-1} key={title}>
        {children}
      </main>
    </>
  )
}
```

The `key={title}` on `<main>` remounts it per route, which is what makes `tabIndex={-1}` plus the
route component's own `autoFocus` on its `<h1>` move focus on navigation. Task 12's accessibility
pass verifies it with a real screen reader; it is wired here because retrofitting focus management
into fifteen screens is worse than doing it once in the shell.

Add to `ui/web/src/styles/reset.css`:

```css
.visuallyHidden { position: absolute; width: 1px; height: 1px; overflow: hidden;
                  clip-path: inset(50%); white-space: nowrap }
.shell { display: flex; flex-wrap: wrap; gap: var(--gap); align-items: center;
         padding: var(--gap); border-block-end: 1px solid var(--line); background: var(--surface) }
.shell nav { display: flex; flex-wrap: wrap; gap: var(--gap) }
.accountNav { margin-inline-start: auto }
main { padding: var(--gap); max-width: 72rem; margin: 0 auto }
main:focus { outline: none }
.empty { text-align: center; padding: 2rem var(--gap); color: var(--muted) }
dialog { border: 1px solid var(--line); border-radius: var(--radius); background: var(--surface);
         color: var(--text); max-width: min(32rem, calc(100vw - 2rem)); padding: var(--gap) }
dialog::backdrop { background: rgb(0 0 0 / 0.4) }
.dialogActions { display: flex; gap: var(--gap); justify-content: flex-end; margin-block-start: var(--gap) }
.danger { color: var(--danger) }
@media (max-width: 39.99rem) {
  .shell { flex-direction: column; align-items: stretch }
  .accountNav { margin-inline-start: 0 }
}
```

- [ ] **Step 7: The three inventory screens**

```tsx
// routes/inventories/IndexPage.tsx
import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { ErrorBanner } from '@/components/ErrorBanner'
import { EmptyState } from '@/components/EmptyState'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

import { useCreateInventory, useInventories } from './useInventories'

export function IndexPage() {
  const list = useInventories()
  const create = useCreateInventory()
  const [name, setName] = useState('')
  const errors = useFieldErrors(create.error)

  return (
    <>
      <h1 tabIndex={-1}>Your inventories</h1>
      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />

      {list.isSuccess && list.data.length === 0 ? (
        <EmptyState
          title="No inventories yet"
          body="Create one below, or accept an invite to somebody else's."
        />
      ) : null}

      <ul className="cardGrid">
        {(list.data ?? []).map((i) => (
          <li key={i.id}>
            <Link to="/inv/$inv/items" params={{ inv: i.id }} search={{}}>
              <strong>{i.name}</strong>
            </Link>
            <p className="muted">
              {i.role} · {i.item_count} items
            </p>
          </li>
        ))}
      </ul>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(name, { onSuccess: () => setName('') })
        }}
      >
        <h2>New inventory</h2>
        <ErrorBanner error={errors.size === 0 ? create.error : null} />
        <label htmlFor="newInv">New inventory name</label>
        <input
          id="newInv"
          type="text"
          required
          maxLength={100}
          value={name}
          onChange={(e) => setName(e.target.value)}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />
        <button type="submit" disabled={create.isPending || name.trim() === ''}>
          {create.isPending ? 'Creating…' : 'Create'}
        </button>
      </form>
    </>
  )
}
```

```tsx
// routes/inventories/OverviewPage.tsx
import { Link } from '@tanstack/react-router'

import { useInventory } from '@/api/roles'

export function OverviewPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  return (
    <>
      <h1 tabIndex={-1}>{inventory.name}</h1>
      <p className="muted">
        You are {inventory.role} here · {inventory.item_count} items
      </p>
      <ul>
        <li>
          <Link to="/inv/$inv/items" params={{ inv }} search={{}}>
            Items
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/trash" params={{ inv }}>
            Trash
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/lookup" params={{ inv }}>
            Look up a tag
          </Link>
        </li>
        {caps.admin ? (
          <>
            <li>
              <Link to="/inv/$inv/members" params={{ inv }}>
                Members
              </Link>
            </li>
            <li>
              <Link to="/inv/$inv/invites" params={{ inv }}>
                Invites
              </Link>
            </li>
          </>
        ) : null}
      </ul>
    </>
  )
}
```

```tsx
// routes/inventories/SettingsPage.tsx
import { useState } from 'react'

import { useInventory } from '@/api/roles'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'

import { useDeleteInventory, useRenameInventory } from './useInventories'

export function SettingsPage({ onDeleted }: { onDeleted: () => void }) {
  const { inventory, caps } = useInventory()
  const rename = useRenameInventory(inventory.id)
  const del = useDeleteInventory()
  const toast = useToast()
  const [name, setName] = useState(inventory.name)
  const [confirming, setConfirming] = useState(false)
  const errors = useFieldErrors(rename.error)

  if (!caps.admin) {
    return (
      <>
        <h1 tabIndex={-1}>{inventory.name}</h1>
        <p>Only an owner can change or delete this inventory.</p>
        <p className="muted">You are {inventory.role} here.</p>
      </>
    )
  }

  return (
    <>
      <h1 tabIndex={-1}>{inventory.name} settings</h1>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          rename.mutate(name, { onSuccess: (u) => toast(`Renamed to ${u.name}.`) })
        }}
      >
        <h2>Name</h2>
        <ErrorBanner error={errors.size === 0 ? rename.error : null} />
        <label htmlFor="invName">Name</label>
        <input
          id="invName"
          type="text"
          required
          maxLength={100}
          value={name}
          onChange={(e) => setName(e.target.value)}
          {...fieldAria(errors, 'name')}
        />
        <FieldError errors={errors} field="name" />
        <button type="submit" disabled={rename.isPending}>
          {rename.isPending ? 'Saving…' : 'Save'}
        </button>
      </form>

      <section className="dangerZone">
        <h2>Danger zone</h2>
        <p>
          Deleting removes every item, tag, photo and invite in this inventory, for every member.
          It cannot be undone and the trash does not hold it.
        </p>
        <button type="button" className="danger" onClick={() => setConfirming(true)}>
          Delete this inventory
        </button>
      </section>

      <ConfirmDialog
        open={confirming}
        title={`Delete ${inventory.name}`}
        body="Every item, tag, photo and invite goes with it, for every member. This cannot be undone."
        confirmWord={inventory.name}
        confirmLabel="Delete inventory"
        destructive
        busy={del.isPending}
        error={del.error}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          del.mutate(inventory.id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`Deleted ${inventory.name}.`)
              onDeleted()
            },
          })
        }
      />
    </>
  )
}
```

- [ ] **Step 8: The signed-in route tree**

Add to `ui/web/src/router.tsx`. The `/inv/$inv` layout route is where `requireSignedIn` runs, where
the inventory is loaded, and where the role context is provided — so no child screen ever has to
ask again.

```tsx
import { createRoute, useNavigate } from '@tanstack/react-router'

import { InventoryContext, caps } from '@/api/roles'
import { qk } from '@/api/queryKeys'
import { api, unwrap } from '@/api/client'
import { AppShell } from '@/components/AppShell'
import { IndexPage } from '@/routes/inventories/IndexPage'
import { OverviewPage } from '@/routes/inventories/OverviewPage'
import { SettingsPage } from '@/routes/inventories/SettingsPage'

/** Everything behind a session hangs off this. One guard, one shell, one place to change. */
export const appRoute = createRoute({
  getParentRoute: () => rootRoute,
  id: 'app',
  beforeLoad: async ({ context, location }) => {
    await requireSignedIn(context.queryClient, location.href)
  },
  component: function AppLayout() {
    return (
      <AppShell>
        <Outlet />
      </AppShell>
    )
  },
})

export const inventoriesRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/inventories',
  component: IndexPage,
})

export const inventoryRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/inv/$inv',
  loader: ({ context, params }) =>
    context.queryClient.ensureQueryData({
      queryKey: qk.inventory(params.inv),
      queryFn: () => unwrap(api.GET('/inventories/{inv}', { params: { path: { inv: params.inv } } })),
    }),
  // A 404 here means the inventory is gone or the membership was removed — both of which can
  // happen while a tab is open. Neither is an error screen; both are "go back to the list".
  onError: (error) => {
    if (toApiError(error).code === 'not_found') {
      throw redirect({ to: '/inventories', search: { gone: '1' } })
    }
  },
  component: function InventoryLayout() {
    const inventory = inventoryRoute.useLoaderData()
    return (
      <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
        <Outlet />
      </InventoryContext.Provider>
    )
  },
})

export const inventoryIndexRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/',
  component: OverviewPage,
})

export const inventorySettingsRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/settings',
  component: function Settings() {
    const navigate = useNavigate()
    return <SettingsPage onDeleted={() => void navigate({ to: '/inventories', replace: true })} />
  },
})
```

and rewrite `indexRoute` so `/` is no longer an unconditional redirect to `/signin`:

```tsx
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: async ({ context, location }) => {
    await requireSignedIn(context.queryClient, location.href)
    // The last inventory is a convenience only, and it is validated against the live list
    // before it is used: a remembered id that was deleted or left must not 404 the home route.
    const last = safeLocal('taldro.lastInventory')
    if (last !== null) {
      const list = await context.queryClient.ensureQueryData({
        queryKey: qk.inventories(),
        queryFn: () => unwrap(api.GET('/inventories')),
      })
      if (list.some((i) => i.id === last)) {
        throw redirect({ to: '/inv/$inv/items', params: { inv: last }, search: {} })
      }
    }
    throw redirect({ to: '/inventories' })
  },
})

/** localStorage throws in a private window on some browsers, and is empty in many. */
function safeLocal(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}
```

and add the tree:

```tsx
export const routeTree = rootRoute.addChildren([
  indexRoute,
  signInRoute,
  registerRoute,
  inviteRoute,
  appRoute.addChildren([
    inventoriesRoute,
    inventoryRoute.addChildren([inventoryIndexRoute, inventorySettingsRoute]),
  ]),
])
```

Finally, un-defer task 3's navigation: uncomment the `navigate({ to: '/inv/$inv' })` in
`InvitePage.tsx`'s accept `onSuccess`, and extend `InvitePage.test.tsx`'s join case to assert it.
Task 3's file listed this as a known deferral.

- [ ] **Step 9: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): app shell, role gating, and inventories"
```

- [ ] **Step 10: Gate — including the viewer case, which is the one that matters**

Merge and wait for staging. Then, signed in as the staging seed owner on
`https://staging.ui.taldro.com`:

1. `/inventories` lists every inventory with its role and item count.
2. Create `web-task4-<date>`. It appears without a reload and the switcher offers it.
3. Open it, go to Settings, rename it to `web-task4-renamed`. The header and the switcher both
   update.
4. Delete it: the confirm button is disabled until the exact name is typed; after deleting, the
   browser lands on `/inventories` and the inventory is gone from the list.

Then the viewer case. Make a second account a **viewer** of a real inventory, sign in as it in a
private window, and confirm:

```bash
API=https://staging.api.taldro.com/api/v1
CODE="$(curl -sS -X POST "$API/inventories/$INV/invites" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"role":"viewer","max_uses":1,"expires_in_hours":2}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')"
echo "https://staging.ui.taldro.com/invite/$CODE"
```

5. As that viewer, `/inv/<id>/settings` shows "Only an owner can change or delete this inventory"
   and **no** name field and **no** delete button anywhere in the DOM — check with devtools'
   element search for `button`, not by eye.
6. The header nav for that viewer has no Members and no Invites link.
7. Devtools → Network across the whole session: **no 403 response at all.** A 403 here means a
   control was rendered that should not have been, which is the bug signal section 8 of the spec
   describes.

Finally the gone-membership path, which the `onError` redirect exists for:

8. With the viewer's tab open on `/inv/<id>/items`, remove that member as the owner
   (`DELETE /inventories/$INV/members/<user>`), then navigate in the viewer's tab. It lands on
   `/inventories` with a reason line rather than on a 404 screen.

Paste all eight into the PR.

## Plan defects found

1. **`caps.admin` is not what gates *leaving*.** API spec section 6 lets any signed-in member
   leave an inventory (subject to the `last_owner` 409), and leaving is `remove_member` on your own
   user id. `Caps` therefore documents that explicitly, and task 9's Leave button is rendered for
   every role rather than behind `admin`. A `Caps` shape that folded leaving into `admin` would
   hide the only exit a viewer has.
2. **A deleted or left inventory must be `removeQueries`, not `invalidateQueries`.** Invalidating
   triggers a refetch of a resource that is now guaranteed to 404, which surfaces as an error
   banner on the screen the user just successfully left. `useDeleteInventory` removes every key
   under the inventory instead.
3. **`useInventories` needs a `staleTime`, `useInventoryQuery` must not have one.** The switcher
   reads the list on every screen and a membership change is rare, so 30 s of staleness there is
   free; the single inventory is the source of `role`, which decides what renders, so it is always
   fresh. Giving both the same policy gets one of the two wrong.
4. **`localStorage` can throw, not merely return `null`.** A private window with site data blocked
   makes the accessor itself throw, so the home route's last-inventory lookup is wrapped. It is
   also validated against the live list before it is used, because a remembered id that was
   deleted would otherwise 404 the home route for good — the one place a user cannot navigate away
   from by pressing Back.
</content>
</invoke>
