# Task 9: Members and invites

**Operations 22–27:** `list_members`, `update_member`, `remove_member`, `list_invites`,
`create_invite`, `revoke_invite`.

Sharing an inventory is the point of having roles at all. This task also handles the one 409 with
a genuinely interesting body — `last_owner` — and renders the invite link as a QR code so it can
be handed to a phone across a table.

**Files:**
- Create: `ui/web/src/routes/members/useMembers.ts`, `MembersPage.tsx`, `MembersPage.test.tsx`
- Create: `ui/web/src/routes/invites/useInvites.ts`, `InvitesPage.tsx`, `InvitesPage.test.tsx`
- Create: `ui/web/src/lib/qrcode.ts`, `qrcode.test.ts`, `src/components/QrCode.tsx`
- Modify: `ui/web/src/router.tsx` (`/inv/$inv/members`, `/inv/$inv/invites`), `test/handlers.ts`, `test/fixtures.ts`, `src/styles/reset.css`

**Interfaces:**
- Consumes (2, 4): `api`, `unwrap`, `unwrapVoid`, `ApiError`, `toApiError`, `qk`, `useSession`, `useInventory`, `caps`, `formatDateTime`, `ErrorBanner`, `useFieldErrors`, `FieldError`, `fieldAria`, `ConfirmDialog`, `EmptyState`, `useToast`; `MemberDto`, `InviteDto`, `InviteWrite`, `Role`, `RoleWrite` from `types.ts`. `formatDate` in the code below is `formatDateTime` from `@/lib/format`, imported under that name — no second formatter is introduced.
- Produces:
  ```ts
  // routes/members/useMembers.ts
  export function useMembers(inv: string): UseQueryResult<MemberDto[], ApiError>
  export function useUpdateMember(inv: string):
    UseMutationResult<MemberDto, ApiError, { user: string; role: Role }>
  export function useRemoveMember(inv: string): UseMutationResult<void, ApiError, string>

  // routes/invites/useInvites.ts
  export function useInvites(inv: string): UseQueryResult<InviteDto[], ApiError>
  export function useCreateInvite(inv: string): UseMutationResult<InviteDto, ApiError, InviteWrite>
  export function useRevokeInvite(inv: string): UseMutationResult<void, ApiError, string>
  export function inviteUrl(code: string, origin?: string): string

  // lib/qrcode.ts
  export function qrSvgPath(text: string): { d: string; size: number }
  // components/QrCode.tsx
  export function QrCode(p: { text: string; label: string }): JSX.Element

  // the two screens
  export function MembersPage(p: { onLeft: () => void }): JSX.Element
  export function InvitesPage(): JSX.Element
  ```
  `MembersPage`'s `onLeft` is wired by the route to `navigate({ to: '/inventories', replace: true })`:
  after leaving, every key under this inventory names something the account can no longer see, so
  staying on the page would render a 404 on the next refetch.

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-09-members-invites -b ui-09-members-invites origin/main
cd .claude/worktrees/ui-09-members-invites/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: The QR encoder**

A dependency is not worth it here: the payload is one short ASCII URL, which byte mode at error
correction L encodes in a small version, and every QR library in npm carries a canvas renderer and
a decoder we do not need. `zxing-wasm` (task 11) *decodes*; it does not encode.

Create `ui/web/src/lib/qrcode.test.ts` first:

```ts
import { describe, expect, it } from 'vitest'

import { qrSvgPath } from './qrcode'

describe('qrSvgPath', () => {
  it('produces a square module grid with the standard quiet zone', () => {
    const { d, size } = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    // Version 1 is 21 modules, and each version adds 4. Plus 4 modules of quiet zone each side.
    expect((size - 8 - 21) % 4).toBe(0)
    expect(d.length).toBeGreaterThan(0)
    expect(d.startsWith('M')).toBe(true)
  })

  it('grows the version with the payload rather than throwing', () => {
    const short = qrSvgPath('https://ui.taldro.com/invite/aaaaaaaa')
    const long = qrSvgPath(`https://ui.taldro.com/invite/${'a'.repeat(200)}`)
    expect(long.size).toBeGreaterThan(short.size)
  })

  it('refuses a payload no version can carry, rather than emitting a broken code', () => {
    // A QR that scans as garbage is worse than no QR: the reader believes it worked.
    expect(() => qrSvgPath('x'.repeat(3000))).toThrow(/too long/i)
  })

  it('is deterministic', () => {
    const a = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    const b = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    expect(a).toEqual(b)
  })

  it('round-trips through a decoder', async () => {
    // The assertion that matters: a code that renders is not necessarily a code that scans.
    // zxing-wasm is a devDependency from task 11; when implementing task 9 before it, add it
    // to devDependencies here and task 11 promotes it to a dependency.
    const { readBarcodes } = await import('zxing-wasm/reader')
    const text = 'https://ui.taldro.com/invite/kx7f2p9q'
    const { d, size } = qrSvgPath(text)
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${size} ${size}" width="${size * 8}" height="${size * 8}"><rect width="100%" height="100%" fill="#fff"/><path d="${d}" fill="#000"/></svg>`
    const png = await rasterise(svg, size * 8)
    const results = await readBarcodes(png, { formats: ['QRCode'] })
    expect(results[0]?.text).toBe(text)
  })
})

/** jsdom has no canvas rasteriser; `@napi-rs/canvas` is added as a devDependency for this one test. */
async function rasterise(svg: string, px: number): Promise<Blob> {
  const { createCanvas, loadImage } = await import('@napi-rs/canvas')
  const img = await loadImage(Buffer.from(svg))
  const canvas = createCanvas(px, px)
  canvas.getContext('2d').drawImage(img, 0, 0, px, px)
  return new Blob([canvas.toBuffer('image/png')], { type: 'image/png' })
}
```

Implement `ui/web/src/lib/qrcode.ts` as a byte-mode, error-correction-L encoder: Reed–Solomon over
GF(256) with the standard generator polynomials, the version tables for 1–10 (which cover a
`https://<host>/invite/<code>` URL comfortably at level L: version 10 carries 271 bytes), the four
standard mask patterns evaluated by the penalty rules, and the finder, timing, alignment and format
modules. Emit one SVG path `d` of `M<x> <y>h1v1h-1z` runs, merged along rows. Throw
`new Error('payload too long for a QR code')` past version 10 rather than emitting a code that
scans as garbage.

This is roughly 180 lines and is the only piece of real algorithmic code in the whole plan. Write
it against the round-trip test above: a QR that renders but does not decode is the failure mode,
and only the decoder can tell you.

```tsx
// components/QrCode.tsx
import { useMemo } from 'react'

import { qrSvgPath } from '@/lib/qrcode'

export function QrCode({ text, label }: { text: string; label: string }) {
  const qr = useMemo(() => {
    try {
      return qrSvgPath(text)
    } catch {
      return null
    }
  }, [text])
  if (qr === null) return null
  return (
    <svg
      className="qr"
      viewBox={`0 0 ${qr.size} ${qr.size}`}
      role="img"
      aria-label={label}
      // shape-rendering keeps the modules crisp at any size; without it a scaled QR blurs and
      // a phone camera struggles with it.
      shapeRendering="crispEdges"
    >
      <rect width="100%" height="100%" fill="#fff" />
      <path d={qr.d} fill="#000" />
    </svg>
  )
}
```

The white `<rect>` is not decoration: a QR rendered transparent over a dark-mode background is
inverted, and most readers refuse an inverted code. The colours are hard-coded rather than
tokenised for exactly that reason.

- [ ] **Step 3: Fixtures, handlers, failing screen tests**

Add to `ui/web/test/fixtures.ts`:

```ts
import type { InviteDto, MemberDto, Role } from '@/api/types'

export function member(n: number, role: Role): MemberDto {
  return {
    user_id: `55555555-5555-7555-8555-${String(n).padStart(12, '0')}`,
    email: `person${n}@taldro.test`,
    display_name: `Person ${n}`,
    role,
    joined_at: '2026-01-05T00:00:00Z',
  }
}

export function invite(n: number, over: Partial<InviteDto> = {}): InviteDto {
  return {
    id: `66666666-6666-7666-8666-${String(n).padStart(12, '0')}`,
    code: `code${n}`,
    role: 'editor',
    uses: 0,
    max_uses: 1,
    expires_at: '2026-12-31T00:00:00Z',
    created_at: '2026-01-05T00:00:00Z',
    ...over,
  }
}
```

Add to `ui/web/test/handlers.ts`:

```ts
import { invite, member } from './fixtures'

export const members = [member(1, 'owner'), member(2, 'editor'), member(3, 'viewer')]
export const invites = [invite(1), invite(2, { role: 'viewer', max_uses: null, expires_at: null })]

// appended to `handlers`
  http.get(`${base}/inventories/:inv/members`, () => HttpResponse.json(members)),
  http.patch(`${base}/inventories/:inv/members/:user`, async ({ params, request }) => {
    const body = (await request.json()) as { role: Role }
    const found = members.find((m) => m.user_id === params.user)
    return HttpResponse.json({ ...(found ?? members[0]!), role: body.role })
  }),
  http.delete(`${base}/inventories/:inv/members/:user`, () => new HttpResponse(null, { status: 204 })),
  http.get(`${base}/inventories/:inv/invites`, () => HttpResponse.json(invites)),
  http.post(`${base}/inventories/:inv/invites`, () => HttpResponse.json(invite(9), { status: 201 })),
  http.delete(`${base}/inventories/:inv/invites/:id`, () => new HttpResponse(null, { status: 204 })),
```

`MembersPage.test.tsx` must cover:

```tsx
it('lists every member with email, display name, role and joined date', …)

it('shows a role select and Remove only for an owner', async () => {
  wrapAs('editor', <MembersPage />)
  await screen.findByText('Person 1')
  expect(screen.queryByRole('combobox', { name: /role of Person 2/i })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /^remove Person 2$/i })).not.toBeInTheDocument()
})

it('shows Leave this inventory to every role, including a viewer', async () => {
  // API spec section 6: any signed-in member may leave. Leaving is remove_member on your own
  // id, so gating it behind `caps.admin` would trap a viewer in an inventory for good.
  wrapAs('viewer', <MembersPage />)
  expect(await screen.findByRole('button', { name: /leave this inventory/i })).toBeInTheDocument()
})

it('changes a role and sends only { role }', …)

it('marks your own row and does not offer to remove yourself twice', …)

it('renders last_owner with its details rather than a generic conflict', async () => {
  server.use(
    http.patch(`${base}/inventories/:inv/members/:user`, () =>
      HttpResponse.json(
        envelope('last_owner', 'an inventory must keep an owner', { inventory_ids: [inventory.id] }),
        { status: 409 },
      ),
    ),
  )
  // … assert the message names *this inventory* and says to promote someone else first,
  // and that no generic red banner is shown instead.
})

it('confirms a removal by typing the member display name', …)
```

`InvitesPage.test.tsx` must cover:

```tsx
it('lists invites with role, uses, cap and expiry, saying "never" where the field is null', …)

it('creates an invite with the chosen role, expiry and cap', async () => {
  // expires_in_hours 1..8760 or omitted; max_uses 1..1000 or omitted. The two "never" and
  // "unlimited" options OMIT the field rather than sending null.
  // … assert the POST body for: editor + 24h + 5 uses  => { role, expires_in_hours: 24, max_uses: 5 }
  // …                          viewer + never + unlimited => { role: 'viewer' }
})

it('renders the invite link against the public origin and offers a copy button', async () => {
  // … assert the link text is `https://<location.origin>/invite/<code>`
})

it('renders a QR that decodes back to the invite link', …)   // reuses the round-trip helper

it('revokes an invite after a confirm', …)

it('shows a spent invite as spent rather than hiding it', …)  // uses === max_uses

it('renders nothing for an editor, because invites are owner-only', async () => {
  wrapAs('editor', <InvitesPage />)
  expect(await screen.findByText(/only an owner/i)).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /create invite/i })).not.toBeInTheDocument()
})
```

- [ ] **Step 4: The two hook modules**

```ts
// routes/members/useMembers.ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { MemberDto, Role } from '@/api/types'

export function useMembers(inv: string): UseQueryResult<MemberDto[], ApiError> {
  return useQuery<MemberDto[], ApiError>({
    queryKey: qk.members(inv),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}/members', { params: { path: { inv } } })),
  })
}

export function useUpdateMember(
  inv: string,
): UseMutationResult<MemberDto, ApiError, { user: string; role: Role }> {
  const qc = useQueryClient()
  return useMutation<MemberDto, ApiError, { user: string; role: Role }>({
    mutationFn: ({ user, role }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/members/{user}', {
          params: { path: { inv, user } },
          body: { role },
        }),
      ),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: qk.members(inv) })
      // Changing your *own* role changes what every screen may render, and that comes from
      // GET /inventories/{inv}. Without this the nav keeps offering Members to a demoted user.
      await qc.invalidateQueries({ queryKey: qk.inventory(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export function useRemoveMember(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (user) =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/members/{user}', { params: { path: { inv, user } } })),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: qk.members(inv) })
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
```

```ts
// routes/invites/useInvites.ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InviteDto, InviteWrite } from '@/api/types'

export function useInvites(inv: string): UseQueryResult<InviteDto[], ApiError> {
  return useQuery<InviteDto[], ApiError>({
    queryKey: qk.invites(inv),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}/invites', { params: { path: { inv } } })),
  })
}

export function useCreateInvite(inv: string): UseMutationResult<InviteDto, ApiError, InviteWrite> {
  const qc = useQueryClient()
  return useMutation<InviteDto, ApiError, InviteWrite>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/invites', { params: { path: { inv } }, body })),
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.invites(inv) }),
  })
}

export function useRevokeInvite(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/invites/{id}', { params: { path: { inv, id } } })),
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.invites(inv) }),
  })
}

/**
 * The link handed to a person. `window.location.origin` rather than a configured value: the UI
 * is same-origin by construction, so the origin a reader is on is the origin an invitee should
 * be sent to — and a hard-coded `ui.taldro.com` would send a staging tester to production.
 */
export function inviteUrl(code: string, origin: string = window.location.origin): string {
  return `${origin}/invite/${encodeURIComponent(code)}`
}
```

- [ ] **Step 5: `MembersPage.tsx`**

The shape, with the parts that carry a decision written out:

```tsx
export function MembersPage({ onLeft }: { onLeft: () => void }) {
  const { inventory, caps } = useInventory()
  const session = useSession()
  const list = useMembers(inventory.id)
  const update = useUpdateMember(inventory.id)
  const remove = useRemoveMember(inventory.id)
  const [removing, setRemoving] = useState<MemberDto | null>(null)
  const [leaving, setLeaving] = useState(false)

  const meId = session.data?.id
  const lastOwnerOf = (e: ApiError | null) =>
    e?.code === 'last_owner' ? (e.objectDetail()?.inventory_ids ?? null) : null
  const blocked = lastOwnerOf(update.error) ?? lastOwnerOf(remove.error)

  return (
    <>
      <h1 tabIndex={-1}>Members of {inventory.name}</h1>

      {/* 409 last_owner is the one conflict with a body worth rendering. A generic banner here
          leaves the reader with no idea what to do; the specific one names the fix. */}
      {blocked === null ? (
        <ErrorBanner error={update.error ?? remove.error} />
      ) : (
        <p className="fieldError" role="alert">
          An inventory always has to keep at least one owner. Make somebody else an owner first,
          then try again.
        </p>
      )}

      <ul className="rows" aria-label="Members">
        {(list.data ?? []).map((m) => (
          <li key={m.user_id}>
            <div>
              <strong>{m.display_name}</strong>
              {m.user_id === meId ? <span className="badge">you</span> : null}
              <p className="muted">
                {m.email} · joined {formatDate(m.joined_at)}
              </p>
            </div>
            {caps.admin ? (
              <div className="rowActions">
                <label className="visuallyHidden" htmlFor={`role-${m.user_id}`}>
                  Role of {m.display_name}
                </label>
                <select
                  id={`role-${m.user_id}`}
                  value={m.role}
                  disabled={update.isPending}
                  onChange={(e) =>
                    update.mutate({ user: m.user_id, role: e.target.value as Role })
                  }
                >
                  <option value="viewer">viewer</option>
                  <option value="editor">editor</option>
                  <option value="owner">owner</option>
                </select>
                {/* Removing yourself is "leave", which every role gets below. Offering both on
                    your own row is two buttons doing the same thing with different wording. */}
                {m.user_id === meId ? null : (
                  <button type="button" className="danger" onClick={() => setRemoving(m)}>
                    Remove {m.display_name}
                  </button>
                )}
              </div>
            ) : (
              <span className="muted">{m.role}</span>
            )}
          </li>
        ))}
      </ul>

      {/* Not behind caps.admin. API spec section 6: any signed-in member may leave, subject to
          the last_owner rule. Gating this on admin would trap a viewer in an inventory. */}
      <section className="dangerZone">
        <h2>Leave</h2>
        <p>You lose access to every item, photo and tag in {inventory.name}.</p>
        <button type="button" className="danger" onClick={() => setLeaving(true)}>
          Leave this inventory
        </button>
      </section>

      <ConfirmDialog
        open={removing !== null}
        title={`Remove ${removing?.display_name ?? ''}`}
        body={`${removing?.display_name ?? 'They'} loses access to ${inventory.name}. Items they created stay.`}
        confirmWord={removing?.display_name}
        confirmLabel="Remove member"
        destructive
        busy={remove.isPending}
        error={lastOwnerOf(remove.error) === null ? remove.error : null}
        onCancel={() => setRemoving(null)}
        onConfirm={() => { /* remove.mutate(removing.user_id, { onSuccess: … }) */ }}
      />

      <ConfirmDialog
        open={leaving}
        title={`Leave ${inventory.name}`}
        body="You will need a new invite to come back."
        confirmWord={inventory.name}
        confirmLabel="Leave"
        destructive
        busy={remove.isPending}
        error={lastOwnerOf(remove.error) === null ? remove.error : null}
        onCancel={() => setLeaving(false)}
        onConfirm={() => { /* remove.mutate(meId, { onSuccess: onLeft }) */ }}
      />
    </>
  )
}
```

- [ ] **Step 6: `InvitesPage.tsx`**

The create form's two "never/unlimited" options are the part worth writing out, because they omit
rather than send null:

```tsx
const [role, setRole] = useState<Role>('editor')
const [expiry, setExpiry] = useState<'24' | '168' | '720' | 'never'>('168')
const [cap, setCap] = useState<'1' | '5' | '25' | 'unlimited'>('1')

const body: InviteWrite = {
  role,
  // `expires_in_hours` is 1..8760 when given and "omitted means the invite never expires"
  // (the schema says so). Sending null would be a value the API validates and refuses.
  ...(expiry === 'never' ? {} : { expires_in_hours: Number(expiry) }),
  // Same for `max_uses`: 1..1000 when given, omitted means unlimited.
  ...(cap === 'unlimited' ? {} : { max_uses: Number(cap) }),
}
```

and the row, which says "never" and "unlimited" where the API says `null`:

```tsx
<li key={i.id}>
  <div>
    <code>{inviteUrl(i.code)}</code>
    <p className="muted">
      {i.role} · used {i.uses}
      {i.max_uses == null ? ' time(s), unlimited' : ` of ${i.max_uses}`}
      {' · '}
      {i.expires_at == null ? 'never expires' : `expires ${formatDate(i.expires_at)}`}
      {i.max_uses != null && i.uses >= i.max_uses ? ' · spent' : null}
    </p>
  </div>
  <div className="rowActions">
    <button
      type="button"
      onClick={() => {
        // Clipboard can be refused (permissions, insecure context, Firefox without a user
        // gesture), and a silent failure here means a link that was never copied.
        navigator.clipboard.writeText(inviteUrl(i.code)).then(
          () => toast('Invite link copied.'),
          () => toast('Could not copy. Select the link and copy it by hand.', 'error'),
        )
      }}
    >
      Copy link
    </button>
    <button type="button" className="danger" onClick={() => setRevoking(i)}>
      Revoke
    </button>
  </div>
  <QrCode text={inviteUrl(i.code)} label={`QR code for the invite to ${inventory.name}`} />
</li>
```

A **spent** invite is shown as spent rather than filtered out: the API keeps returning it, and a
row that silently disappears looks like a revocation nobody performed.

Add both routes to `router.tsx` as children of `inventoryRoute`, each with a `beforeLoad` that is
*not* a role guard — the pages render their own "only an owner" state, because a redirect would
make a bookmarked `/members` link bounce with no explanation.

- [ ] **Step 7: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): members, invites and the invite QR"
```

- [ ] **Step 8: Gate — a two-account run that hits `last_owner` deliberately**

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…              # account A, the seed owner
INV="$(curl -sS -X POST "$API/inventories" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"name":"web-task9"}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"
```

As **account A** in the browser:

1. `/inv/$INV/invites`: create an invite, role `editor`, expires in 7 days, 1 use. It appears with
   `editor · used 0 of 1 · expires <date>`.
2. Create a second one with **never** and **unlimited**. Devtools → the POST body is exactly
   `{"role":"viewer"}` — no `expires_in_hours`, no `max_uses`, and **no nulls**.
3. The row reads `viewer · used 0 time(s), unlimited · never expires`.
4. **Copy link** puts `https://staging.ui.taldro.com/invite/<code>` on the clipboard.
5. Scan the QR with a phone camera. It opens the invite page. (This is the round-trip the unit
   test also asserts; do it on real glass once.)

As **account B** in a private window:

6. Open the copied link, register or sign in, join. Account A's `/inv/$INV/members` now lists B as
   editor.
7. As A, change B to **owner** via the row select. Devtools → the PATCH body is `{"role":"owner"}`.
8. As A, change **yourself** to `viewer`. The page reloads its role: the Members and Invites links
   vanish from the nav, and the members list shows roles as plain text with no selects. That is
   the `qk.inventory(inv)` invalidation doing its job.
9. As B (now the only owner), try to change B's own role to `editor`. The API answers 409
   `last_owner`, and the page says *"An inventory always has to keep at least one owner. Make
   somebody else an owner first…"* — **not** a generic banner. Confirm the body carried
   `details.inventory_ids`:
   ```bash
   curl -sS -X PATCH "$API/inventories/$INV/members/<b-user-id>" \
     -H "authorization: Bearer $TOKEN_B" -H 'content-type: application/json' \
     -d '{"role":"editor"}' | python3 -m json.tool
   ```
10. As B, try **Leave this inventory**. Same 409, same specific message — proving the
    `last_owner` handling covers both routes and that Leave is reachable at all.
11. As B, promote A back to owner, then Leave successfully. B lands on `/inventories` and the
    inventory is gone from B's list.
12. As A, revoke both invites. Opening the copied link now shows the terminal "no longer valid"
    state from task 3.
13. As a **viewer** on any inventory: the Members link is absent from the nav, `/inv/<id>/members`
    typed by hand renders the list read-only with **Leave this inventory** present, and
    `/inv/<id>/invites` renders "only an owner…".

Clean up:

```bash
curl -sS -X DELETE "$API/inventories/$INV" -H "authorization: Bearer $TOKEN" -o /dev/null -w '%{http_code}\n'
```

Paste steps 1–13 into the PR.

## Plan defects found

1. **Leaving is not an admin capability.** `remove_member` on your own id is how a member leaves,
   and API spec section 6 grants it to *any signed-in user*. Rendering Leave behind `caps.admin` —
   the obvious reading of "Remove is owner-only" — traps a viewer in an inventory with no way out.
   The page therefore renders Leave unconditionally and Remove-somebody-else behind `admin`.
2. **Changing your own role must invalidate `qk.inventory(inv)`, not only `qk.members(inv)`.** The
   role that gates every screen comes from `GET /inventories/{inv}`; without that invalidation a
   self-demotion leaves the nav still offering Members and the selects still rendered, and the
   next press is a 403 — the exact outcome the hide-don't-disable rule exists to prevent.
3. **"Never" and "unlimited" omit the field; they do not send `null`.** `InviteWrite` types both as
   nullable, but the schema's own descriptions say *omitted* means never/unlimited, and the API
   validates a sent value against 1..8760 and 1..1000. Sending null is a 422 on a form the user
   filled in correctly.
4. **`navigator.clipboard.writeText` can reject.** An insecure context, a denied permission, or
   Firefox without a user gesture all reject, and an unhandled rejection here means a link the
   reader believes was copied. Both arms are handled and the failure tells them what to do
   instead.
5. **The QR needs an opaque white background and `shapeRendering="crispEdges"`.** A transparent QR
   over a dark-mode page is inverted, and most readers refuse an inverted code; a scaled QR
   without crisp edges blurs at the module boundaries and a phone camera struggles. Both are
   hard-coded rather than tokenised, because this is the one element that must not follow the
   theme.
