# Task 8: Trash, restore and purge

**Operations 18–21:** `list_trash`, `restore_item`, `purge_item`, `purge_all`.

The trash is where the API's most surprising semantics live, and the screen has to be honest about
all of them: the listing shows only the root of each trashed subtree, `contains` and `child_count`
count different things and legitimately disagree, and restoring re-parents to the nearest live
ancestor rather than putting the item back where it visually was.

**Files:**
- Create: `ui/web/src/routes/trash/useTrash.ts`, `TrashPage.tsx`, `TrashPage.test.tsx`
- Modify: `ui/web/src/router.tsx` (the `/inv/$inv/trash` route), `test/handlers.ts`, `test/fixtures.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 4, 5, 6, 7): `api`, `unwrap`, `unwrapVoid`, `ApiError`, `toApiError`, `qk`, `invalidateInventory`, `useInventory`, `formatDateTime`, `ErrorBanner`, `EmptyState`, `ConfirmDialog`, `useToast`, `Photo` (task 7 — this task depends on it for the row thumbnails). `TrashEntry`, `ItemDto` from `types.ts`.
- Produces:
  ```ts
  // routes/trash/useTrash.ts
  export function useTrash(inv: string): UseQueryResult<TrashEntry[], ApiError>
  export function useRestoreItem(inv: string): UseMutationResult<ItemDto, ApiError, string>
  export function usePurgeItem(inv: string): UseMutationResult<void, ApiError, string>
  export function usePurgeAll(inv: string): UseMutationResult<void, ApiError, void>

  // routes/trash/TrashPage.tsx
  export function TrashPage(): JSX.Element
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-08-trash -b ui-08-trash origin/main
cd .claude/worktrees/ui-08-trash/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Fixtures and handlers**

Add to `ui/web/test/fixtures.ts`:

```ts
import type { TrashEntry } from '@/api/types'

export function trashEntry(n: number, contains: number, over: Partial<ItemDto> = {}): TrashEntry {
  return {
    item: item(n, { deleted_at: '2026-02-01T10:00:00Z', ...over }),
    contains,
  }
}
```

Add to `ui/web/test/handlers.ts`:

```ts
import { trashEntry } from './fixtures'

export const trashEntries = [
  // A shelf whose whole subtree went with it: child_count counts LIVE children, so it is 0,
  // while `contains` counts the descendants trashed by the same operation. They disagree, and
  // the disagreement is correct (API spec section 9).
  trashEntry(900, 4, { name: 'Shelf B', child_count: 0 }),
  trashEntry(901, 0, { name: 'Loose screw' }),
]

// appended to `handlers`
  http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json(trashEntries)),
  http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) =>
    HttpResponse.json({ ...item(0), id: params.id as string, deleted_at: null }),
  ),
  http.delete(`${base}/inventories/:inv/trash/:id`, () => new HttpResponse(null, { status: 204 })),
  http.delete(`${base}/inventories/:inv/trash`, () => new HttpResponse(null, { status: 204 })),
```

- [ ] **Step 3: Failing tests**

Create `ui/web/src/routes/trash/TrashPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { ToastProvider } from '@/components/Toasts'
import { TrashPage } from '@/routes/trash/TrashPage'
import { envelope, inventory } from '../../../test/fixtures'
import { base, trashEntries } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrapAs(role: Role, node: ReactNode) {
  return render(
    <QueryClientProvider client={makeQueryClient()}>
      <ToastProvider>
        <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
          {node}
        </InventoryContext.Provider>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

describe('TrashPage', () => {
  it('lists each trashed root with what went with it', async () => {
    wrapAs('owner', <TrashPage />)
    expect(await screen.findByText('Shelf B')).toBeInTheDocument()
    expect(screen.getByText(/4 items? went with it/i)).toBeInTheDocument()
    expect(screen.getByText('Loose screw')).toBeInTheDocument()
  })

  it('explains that the listing shows subtree roots only', async () => {
    // Otherwise "I trashed 5 things and the trash shows 2" reads as data loss.
    wrapAs('owner', <TrashPage />)
    expect(await screen.findByText(/only the top of each group/i)).toBeInTheDocument()
  })

  it('restores a row and removes it from the list', async () => {
    let restored: string | null = null
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) => {
        restored = params.id as string
        return HttpResponse.json({ ...trashEntries[1]!.item, deleted_at: null })
      }),
      // After the restore the listing no longer carries it.
      http.get(`${base}/inventories/:inv/trash`, () =>
        HttpResponse.json(restored === null ? trashEntries : [trashEntries[0]!]),
      ),
    )
    wrapAs('owner', <TrashPage />)
    const row = (await screen.findByText('Loose screw')).closest('li')!
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(restored).toBe(trashEntries[1]!.item.id)
    await screen.findByText(/restored/i)
  })

  it('says where a restore put things, because it is not always where they were', async () => {
    // API spec section 9: if the parent is still trashed, the item is re-parented to the
    // nearest live ancestor, or to the root. A silent restore leaves people hunting.
    wrapAs('owner', <TrashPage />)
    const row = (await screen.findByText('Loose screw')).closest('li')!
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(await screen.findByText(/nearest surviving container/i)).toBeInTheDocument()
  })

  it('treats a 409 not_trashed as a stale list, not as an error banner', async () => {
    // Someone else restored it in another tab. The list is wrong, not the request.
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/restore`, () =>
        HttpResponse.json(envelope('not_trashed', 'that item is live'), { status: 409 }),
      ),
    )
    wrapAs('owner', <TrashPage />)
    const row = (await screen.findByText('Loose screw')).closest('li')!
    await userEvent.click(within(row).getByRole('button', { name: /restore/i }))
    expect(await screen.findByText(/already been restored/i)).toBeInTheDocument()
  })

  it('purges one row only after its name is typed', async () => {
    let purged = 0
    server.use(
      http.delete(`${base}/inventories/:inv/trash/:id`, () => {
        purged += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    wrapAs('owner', <TrashPage />)
    const row = (await screen.findByText('Shelf B')).closest('li')!
    await userEvent.click(within(row).getByRole('button', { name: /delete forever/i }))
    const confirm = screen.getByRole('button', { name: /^delete forever$/i })
    expect(confirm).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/type Shelf B to confirm/i), 'Shelf B')
    await userEvent.click(confirm)
    expect(purged).toBe(1)
  })

  it('empties the trash only after the word is typed', async () => {
    let emptied = 0
    server.use(
      http.delete(`${base}/inventories/:inv/trash`, () => {
        emptied += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    wrapAs('owner', <TrashPage />)
    await userEvent.click(await screen.findByRole('button', { name: /empty the trash/i }))
    const confirm = screen.getByRole('button', { name: /^empty the trash$/i, hidden: false })
    await userEvent.type(screen.getByLabelText(/type empty to confirm/i), 'empty')
    await userEvent.click(confirm)
    expect(emptied).toBe(1)
  })

  it('shows a viewer the list and no destructive control at all', async () => {
    wrapAs('viewer', <TrashPage />)
    await screen.findByText('Shelf B')
    expect(screen.queryByRole('button', { name: /restore/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete forever/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /empty the trash/i })).not.toBeInTheDocument()
  })

  it('offers an empty state rather than a bare heading', async () => {
    server.use(http.get(`${base}/inventories/:inv/trash`, () => HttpResponse.json([])))
    wrapAs('owner', <TrashPage />)
    expect(await screen.findByText(/the trash is empty/i)).toBeInTheDocument()
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -10
```

Expected: unresolved import for `@/routes/trash/TrashPage`.

- [ ] **Step 4: `useTrash.ts`**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, qk } from '@/api/queryKeys'
import type { ItemDto, TrashEntry } from '@/api/types'

/**
 * Not paginated, and capped at 1000 entries by the API (spec section 9). There is no cursor and
 * no `next_cursor` here, so this is a plain query rather than an infinite one.
 */
export function useTrash(inv: string): UseQueryResult<TrashEntry[], ApiError> {
  return useQuery<TrashEntry[], ApiError>({
    queryKey: qk.trash(inv),
    queryFn: () => unwrap(api.GET('/inventories/{inv}/trash', { params: { path: { inv } } })),
  })
}

export function useRestoreItem(inv: string): UseMutationResult<ItemDto, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<ItemDto, ApiError, string>({
    mutationFn: (id) =>
      unwrap(api.POST('/inventories/{inv}/items/{id}/restore', { params: { path: { inv, id } } })),
    // A restore brings a whole subtree back and may re-parent it, so every list in the
    // inventory is now wrong — not only the trash.
    onSuccess: async () => invalidateInventory(qc, inv),
    // A 409 not_trashed means the list we rendered is stale. Refresh it so the row disappears
    // instead of sitting there inviting another failing press.
    onError: async (e) => {
      if (e.code === 'not_trashed') await qc.invalidateQueries({ queryKey: qk.trash(inv) })
    },
  })
}

export function usePurgeItem(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(api.DELETE('/inventories/{inv}/trash/{id}', { params: { path: { inv, id } } })),
    onSuccess: async () => invalidateInventory(qc, inv),
    onError: async (e) => {
      if (e.code === 'not_trashed' || e.code === 'not_found') {
        await qc.invalidateQueries({ queryKey: qk.trash(inv) })
      }
    },
  })
}

export function usePurgeAll(inv: string): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: () => unwrapVoid(api.DELETE('/inventories/{inv}/trash', { params: { path: { inv } } })),
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}
```

- [ ] **Step 5: `TrashPage.tsx`**

```tsx
import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { useInventory } from '@/api/roles'
import type { TrashEntry } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { Photo } from '@/components/Photo'
import { useToast } from '@/components/Toasts'
import { formatDateTime } from '@/lib/format'

import { usePurgeAll, usePurgeItem, useRestoreItem, useTrash } from './useTrash'

export function TrashPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const trash = useTrash(inv)
  const restore = useRestoreItem(inv)
  const purge = usePurgeItem(inv)
  const purgeAll = usePurgeAll(inv)
  const toast = useToast()

  const [purging, setPurging] = useState<TrashEntry | null>(null)
  const [emptying, setEmptying] = useState(false)

  const entries = trash.data ?? []

  return (
    <>
      <h1 tabIndex={-1}>Trash</h1>
      {/* The retention period is a server setting the API does not expose, so this says that
          items are removed eventually without naming a number it cannot know. */}
      <p className="hint">
        Trashed items are removed automatically after a while. This list shows only the top of
        each group: when a container went to the trash, everything inside it went too and is
        listed with it rather than separately.
      </p>

      <ErrorBanner error={trash.error} onRetry={() => void trash.refetch()} />
      <ErrorBanner
        error={
          restore.error?.code === 'not_trashed' || purge.error?.code === 'not_trashed'
            ? null
            : (restore.error ?? purge.error ?? purgeAll.error)
        }
      />
      {restore.error?.code === 'not_trashed' || purge.error?.code === 'not_trashed' ? (
        <p role="status">
          That item has already been restored somewhere else. The list has been refreshed.
        </p>
      ) : null}

      {trash.isSuccess && entries.length === 0 ? (
        <EmptyState
          title="The trash is empty"
          body="Anything you move to the trash shows up here, with everything that was filed inside it."
        />
      ) : null}

      <ul className="rows" aria-label="Trashed items">
        {entries.map(({ item, contains }) => (
          <li key={item.id}>
            <Photo image={item.image ?? null} alt={item.name} size="thumb" />
            <div>
              <Link to="/inv/$inv/items/$id" params={{ inv, id: item.id }}>
                {item.name}
              </Link>
              <p className="muted">
                {`Trashed ${formatDateTime(item.deleted_at, 'at some point')}`}
                {contains === 0 ? null : ` · ${contains} item${contains === 1 ? '' : 's'} went with it`}
              </p>
            </div>
            {caps.write ? (
              <div className="rowActions">
                <button
                  type="button"
                  disabled={restore.isPending}
                  onClick={() =>
                    restore.mutate(item.id, {
                      onSuccess: (back) =>
                        toast(
                          // Where it landed is not always where it was: if its parent is still
                          // trashed, the API re-parents it to the nearest live ancestor, or to
                          // the top level. Saying so is cheaper than being asked.
                          back.parent_id == null
                            ? `${back.name} is back, at the top level — its container is still in the trash, so it went to the nearest surviving container.`
                            : `${back.name} is back, in its nearest surviving container.`,
                        ),
                    })
                  }
                >
                  Restore
                </button>
                <button
                  type="button"
                  className="danger"
                  onClick={() => setPurging({ item, contains })}
                >
                  Delete forever
                </button>
              </div>
            ) : null}
          </li>
        ))}
      </ul>

      {caps.write && entries.length > 0 ? (
        <section className="dangerZone">
          <h2>Empty the trash</h2>
          <p>
            This permanently removes every item in this list and everything filed inside them. It
            cannot be undone.
          </p>
          <button type="button" className="danger" onClick={() => setEmptying(true)}>
            Empty the trash
          </button>
        </section>
      ) : null}

      <ConfirmDialog
        open={purging !== null}
        title={`Delete ${purging?.item.name ?? ''} forever`}
        body={
          purging === null
            ? ''
            : purging.contains === 0
              ? 'This cannot be undone.'
              : `${purging.contains} item${purging.contains === 1 ? '' : 's'} filed inside go too. This cannot be undone.`
        }
        confirmWord={purging?.item.name}
        confirmLabel="Delete forever"
        destructive
        busy={purge.isPending}
        error={purge.error?.code === 'not_trashed' ? null : purge.error}
        onCancel={() => setPurging(null)}
        onConfirm={() => {
          const target = purging
          if (target === null) return
          purge.mutate(target.item.id, {
            onSettled: () => setPurging(null),
            onSuccess: () => toast(`${target.item.name} is gone for good.`),
          })
        }}
      />

      <ConfirmDialog
        open={emptying}
        title="Empty the trash"
        body={`${entries.length} group${entries.length === 1 ? '' : 's'} and everything inside them are removed permanently.`}
        confirmWord="empty"
        confirmLabel="Empty the trash"
        destructive
        busy={purgeAll.isPending}
        error={purgeAll.error}
        onCancel={() => setEmptying(false)}
        onConfirm={() =>
          purgeAll.mutate(undefined, {
            onSuccess: () => {
              setEmptying(false)
              toast('The trash is empty.')
            },
          })
        }
      />
    </>
  )
}
```

Add the route in `router.tsx`, as a child of `inventoryRoute`:

```tsx
export const trashRoute = createRoute({
  getParentRoute: () => inventoryRoute,
  path: '/trash',
  component: TrashPage,
})
```

Add to `ui/web/src/styles/reset.css`:

```css
.rows { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--gap) }
.rows > li { display: grid; grid-template-columns: 64px 1fr; gap: var(--gap); align-items: center;
             background: var(--surface); border: 1px solid var(--line);
             border-radius: var(--radius); padding: 0.5rem }
.rows .thumb { width: 64px; height: 64px }
.rowActions { display: flex; flex-wrap: wrap; gap: 0.5rem; grid-column: 1 / -1 }
@media (min-width: 40rem) {
  .rows > li { grid-template-columns: 64px 1fr auto }
  .rowActions { grid-column: auto }
}
.dangerZone { border: 1px solid var(--danger); border-radius: var(--radius);
              padding: var(--gap); margin-block-start: 2rem }
```

- [ ] **Step 6: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): trash with restore, purge and empty"
```

- [ ] **Step 7: Gate — the full trash cycle on staging, including the re-parenting**

Build the tree the semantics are interesting for: a shelf containing a box containing a screw.

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…
INV="$(curl -sS -X POST "$API/inventories" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"name":"web-task8"}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"
mk() { local b; if [ -n "${2:-}" ]; then b="$(printf '{"name":"%s","parent_id":"%s"}' "$1" "$2")"; else b="$(printf '{"name":"%s"}' "$1")"; fi
  curl -sS -X POST "$API/inventories/$INV/items" -H "authorization: Bearer $TOKEN" \
    -H 'content-type: application/json' -d "$b" | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])'; }
SHELF="$(mk 'Shelf')"; BOX="$(mk 'Box' "$SHELF")"; SCREW="$(mk 'Screw' "$BOX")"
echo "https://staging.ui.taldro.com/inv/$INV/trash"
```

In the browser:

1. Trash **Shelf** from its detail page (typed confirm). `/inv/$INV/trash` lists **one** row,
   `Shelf`, with "2 items went with it" — not three rows. Confirm the explanatory line about
   groups is on the page, because otherwise this looks like two things were lost.
2. Note that the Shelf row shows no "inside" count on the item itself: `child_count` counts live
   children and is `0`, while `contains` is `2`. Both numbers are correct and they mean different
   things (API spec section 9).
3. **Restore** Shelf. The trash empties, and `/inv/$INV/items?parent=root` shows Shelf with Box
   inside and Screw inside that — the whole subtree came back.
4. Now the re-parenting case. Trash **Box** (which takes Screw). Then, separately, trash
   **Shelf**. The trash now lists **two** rows — Box and Shelf — because they carry different
   `deletion_id`s.
5. Restore **Box**. Its parent, Shelf, is still trashed, so the API re-parents Box to the nearest
   live ancestor — here, the top level. The toast says so in those words. Confirm with the API:
   ```bash
   curl -sS "$API/inventories/$INV/items/$BOX" -H "authorization: Bearer $TOKEN" \
     | python3 -c 'import json,sys; d=json.load(sys.stdin); print("parent_id:", d["parent_id"], "path:", d["path"])'
   ```
   Expected: `parent_id: None`. **This is the step the toast exists for** — without it, Box
   appears to have vanished from inside Shelf.
6. Restore **Shelf**. It comes back at the top level, now empty of Box.
7. Trash Shelf again, then **Delete forever** with the typed confirm. It is gone from the trash
   and from every listing; `GET /items/$SHELF` answers 404.
8. Trash Box and Screw, then **Empty the trash** (type `empty`). Both go; the page shows the
   empty state.
9. Race the 409: open the trash in two tabs, restore a row in tab A, then press Restore on the
   same row in tab B. Tab B shows "That item has already been restored somewhere else" and the
   row disappears — not a red error banner.
10. As a viewer (reuse task 4's viewer account), open the trash: the list renders and there is no
    Restore, no Delete forever and no Empty the trash anywhere in the DOM.

Clean up:

```bash
curl -sS -X DELETE "$API/inventories/$INV" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```

Paste steps 1–10 into the PR.

## Plan defects found

1. **`contains` and `child_count` disagree, and the screen must not "fix" it.** For a trashed root
   whose whole subtree went with it, `child_count` is 0 (it counts **live** children) and
   `contains` is the number of descendants sharing its `deletion_id`. Showing `child_count` on a
   trash row would read as "nothing inside", which is exactly wrong. The row shows `contains` and
   says what it counts.
2. **The trash listing is not paginated and has no cursor.** It is capped at 1000 entries by the
   API. Reaching for `useInfiniteItems` here would send a `cursor` parameter the endpoint does not
   accept.
3. **A restore does not always put the item back where it was.** If the parent is still trashed,
   the API re-parents to the nearest live ancestor or to the root. A silent restore therefore
   looks like the item disappeared. The toast reads `back.parent_id` from the restore response —
   which is why `useRestoreItem` returns `ItemDto` rather than `void`.
4. **409 `not_trashed` is a stale-list signal, not an error.** It means the row was restored
   elsewhere. Rendering the standard red banner for it would be technically accurate and
   practically wrong; the mutation invalidates the listing and the page says so in one line.
5. **Purge is `DELETE /trash/{id}`, not `DELETE /items/{id}`.** The latter is *trash*, which on an
   already-trashed item is a 409 `not_trashed` rather than a permanent delete. Two delete verbs on
   nearly the same path is the easiest mistake in this whole API to make.
</content>
</invoke>
