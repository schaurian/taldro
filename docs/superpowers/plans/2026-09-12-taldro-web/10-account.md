# Task 10: Account and active sessions

**Operations 28–32:** `update_me`, `change_password`, `delete_me`, `list_tokens`, `revoke_token`.

The account screen is also the only place a taldro token can be revoked. That matters more here
than in most apps: the API's `tal_` bearer never expires, so `/account/tokens` is the whole
lifecycle-management surface for every device that has ever signed in — including the phone in
somebody's pocket.

**Files:**
- Create: `ui/web/src/routes/account/useAccount.ts`, `AccountPage.tsx`, `TokensPage.tsx`
- Create: `ui/web/src/routes/account/AccountPage.test.tsx`, `TokensPage.test.tsx`
- Modify: `ui/web/src/router.tsx` (`/account`, `/account/tokens`), `test/handlers.ts`, `test/fixtures.ts`

**Interfaces:**
- Consumes (2, 4): `api`, `unwrap`, `unwrapVoid`, `ApiError`, `toApiError`, `qk`, `useSession`, `useSignOut`, `formatDateTime`, `ErrorBanner`, `useFieldErrors`, `FieldError`, `fieldAria`, `ConfirmDialog`, `EmptyState`, `useToast`; `UserDto`, `TokenDto` from `types.ts`.
- Produces:
  ```ts
  // routes/account/useAccount.ts
  export function useUpdateMe(): UseMutationResult<UserDto, ApiError, string>
  export function useChangePassword():
    UseMutationResult<void, ApiError, { currentPassword: string; newPassword: string }>
  export function useDeleteMe(): UseMutationResult<void, ApiError, string>
  export function useTokens(): UseQueryResult<TokenDto[], ApiError>
  export function useRevokeToken(): UseMutationResult<void, ApiError, string>

  // routes/account/AccountPage.tsx, TokensPage.tsx
  export function AccountPage(p: { onDeleted: () => void }): JSX.Element
  export function TokensPage(p: { onSignedOut: () => void }): JSX.Element
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-10-account -b ui-10-account origin/main
cd .claude/worktrees/ui-10-account/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Fixtures, handlers, failing tests**

Add to `ui/web/test/fixtures.ts`:

```ts
import type { TokenDto } from '@/api/types'

export function token(n: number, over: Partial<TokenDto> = {}): TokenDto {
  return {
    id: `77777777-7777-7777-8777-${String(n).padStart(12, '0')}`,
    name: `Device ${n}`,
    created_at: '2026-01-01T00:00:00Z',
    last_used_at: '2026-02-01T09:00:00Z',
    current: false,
    ...over,
  }
}
```

Add to `ui/web/test/handlers.ts`:

```ts
import { token } from './fixtures'

export const tokens = [
  token(1, { name: 'Firefox on Linux', current: true }),
  token(2, { name: 'Pixel 8', last_used_at: null }),
]

// appended to `handlers`
  http.get(`${base}/me/tokens`, () => HttpResponse.json(tokens)),
  http.delete(`${base}/me/tokens/:id`, () => new HttpResponse(null, { status: 204 })),
  http.patch(`${base}/me`, async ({ request }) => {
    const body = (await request.json()) as { display_name: string }
    return HttpResponse.json({ ...user, display_name: body.display_name })
  }),
  http.post(`${base}/me/password`, () => new HttpResponse(null, { status: 204 })),
  http.delete(`${base}/me`, () => new HttpResponse(null, { status: 204 })),
```

`AccountPage.test.tsx` covers:

```tsx
it('prefills the display name from the session and sends only display_name', async () => {
  // … assert the PATCH body is exactly { display_name: 'New Name' }
})

it('updates the header name without a reload', async () => {
  // … the mutation seeds qk.me(), so the shell's greeting changes immediately.
})

it('binds a validation_failed on display_name to that input', …)

it('sends current_password and new_password, and clears both fields on success', async () => {
  // Leaving a typed password in the DOM after a successful change is the kind of thing a
  // shoulder-surfer or a screenshot picks up.
})

it('refuses to submit when the confirmation does not match, without calling the API', async () => {
  // The API has no `confirm` field; this check is local, so it must not send anything.
  // … assert zero requests were made.
})

it('renders a 401 invalid_credentials on the current-password field, not as a sign-out', async () => {
  // A wrong current password is a 401, and the global 401 handling signs the user out. That
  // would be catastrophic here: mistyping your password would log you out.
  server.use(
    http.post(`${base}/me/password`, () =>
      HttpResponse.json(envelope('invalid_credentials', 'wrong password'), { status: 401 }),
    ),
  )
  // … assert the message is on the current-password field and `useSession` still has a user.
})

it('refetches the token list after a password change', async () => {
  // The API may have revoked other tokens; the list on the sibling screen is now wrong.
})

it('deletes the account only after the password is given and the word typed', …)
```

`TokensPage.test.tsx` covers:

```tsx
it('lists each token with its name, created date, last used and a current badge', async () => {
  // … 'Never used' where last_used_at is null, not an empty cell.
})

it('revokes another token with one confirm', …)

it('warns specially before revoking the current one, and signs out afterwards', async () => {
  // Revoking the token this browser is using is a sign-out with extra steps. Saying so, and
  // then actually doing it, is the difference between a feature and a mystery.
  // … assert the confirm body mentions signing out, and that onSignedOut fires after the 204.
})

it('keeps the list sorted with the current token first', …)

it('shows a 404 on revoke as a stale list rather than an error', …)
```

- [ ] **Step 3: `useAccount.ts`**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { TokenDto, UserDto } from '@/api/types'

export function useUpdateMe(): UseMutationResult<UserDto, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<UserDto, ApiError, string>({
    mutationFn: (displayName) =>
      unwrap(api.PATCH('/api/v1/me', { body: { display_name: displayName } })),
    // The response IS the user, and the shell's greeting reads the same key — so seed it
    // rather than invalidating and paying a round trip for a body already in hand.
    onSuccess: (updated) => qc.setQueryData(qk.me(), updated),
  })
}

export function useChangePassword(): UseMutationResult<
  void,
  ApiError,
  { currentPassword: string; newPassword: string }
> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, { currentPassword: string; newPassword: string }>({
    mutationFn: ({ currentPassword, newPassword }) =>
      unwrapVoid(
        api.POST('/api/v1/me/password', {
          body: { current_password: currentPassword, new_password: newPassword },
        }),
      ),
    // A password change may revoke other tokens server-side, so the sibling screen's list is
    // now wrong even though nothing on this screen shows it.
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.tokens() }),
  })
}

export function useDeleteMe(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (password) => unwrapVoid(api.DELETE('/api/v1/me', { body: { password } })),
    // The account is gone. Everything cached belongs to a user that no longer exists.
    onSuccess: () => {
      qc.clear()
      qc.setQueryData(qk.me(), null)
    },
  })
}

export function useTokens(): UseQueryResult<TokenDto[], ApiError> {
  return useQuery<TokenDto[], ApiError>({
    queryKey: qk.tokens(),
    queryFn: () => unwrap(api.GET('/api/v1/me/tokens')),
    // `last_used_at` moves with every request, so a cached list goes stale immediately — and
    // this is the screen where "is that old phone still signed in?" has to be answered honestly.
    staleTime: 0,
  })
}

export function useRevokeToken(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => unwrapVoid(api.DELETE('/api/v1/me/tokens/{id}', { params: { path: { id } } })),
    onSuccess: async () => qc.invalidateQueries({ queryKey: qk.tokens() }),
    onError: async (e) => {
      // Already revoked elsewhere: the list is stale, not the request.
      if (e.code === 'not_found') await qc.invalidateQueries({ queryKey: qk.tokens() })
    },
  })
}
```

- [ ] **Step 4: `AccountPage.tsx`**

```tsx
import { useEffect, useState } from 'react'

import { toApiError } from '@/api/errors'
import { useSession } from '@/auth/useSession'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'

import { useChangePassword, useDeleteMe, useUpdateMe } from './useAccount'

export function AccountPage({ onDeleted }: { onDeleted: () => void }) {
  const session = useSession()
  const updateMe = useUpdateMe()
  const changePassword = useChangePassword()
  const deleteMe = useDeleteMe()
  const toast = useToast()

  const [displayName, setDisplayName] = useState('')
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [mismatch, setMismatch] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [deletePassword, setDeletePassword] = useState('')

  useEffect(() => {
    if (session.data != null) setDisplayName(session.data.display_name)
  }, [session.data])

  const nameErrors = useFieldErrors(updateMe.error)
  const pwErrors = useFieldErrors(changePassword.error)
  const pwErr = changePassword.error === null ? null : toApiError(changePassword.error)
  /**
   * A wrong current password is a **401 invalid_credentials**, and the app's global 401
   * handling signs the user out. Here that would mean mistyping your own password logs you
   * out — so this one code is caught on the field and never reaches the global handler.
   */
  const wrongCurrent = pwErr?.code === 'invalid_credentials'

  return (
    <>
      <h1 tabIndex={-1}>Your account</h1>
      <p className="muted">{session.data?.email}</p>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          updateMe.mutate(displayName, { onSuccess: () => toast('Name updated.') })
        }}
      >
        <h2>Display name</h2>
        <ErrorBanner error={nameErrors.size === 0 ? updateMe.error : null} />
        <label htmlFor="displayName">Display name</label>
        <input
          id="displayName"
          type="text"
          required
          maxLength={100}
          value={displayName}
          onChange={(e) => setDisplayName(e.target.value)}
          {...fieldAria(nameErrors, 'display_name')}
        />
        <FieldError errors={nameErrors} field="display_name" />
        <button type="submit" disabled={updateMe.isPending}>
          {updateMe.isPending ? 'Saving…' : 'Save'}
        </button>
        <p className="hint">
          This is what other members of an inventory see. Your email cannot be changed.
        </p>
      </form>

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (next !== confirm) {
            // Local only: the API has no confirmation field, so a mismatch must not produce a
            // request at all.
            setMismatch(true)
            return
          }
          setMismatch(false)
          changePassword.mutate(
            { currentPassword: current, newPassword: next },
            {
              onSuccess: () => {
                // Never leave a typed password sitting in the DOM after a successful change.
                setCurrent('')
                setNext('')
                setConfirm('')
                toast('Password changed.')
              },
            },
          )
        }}
      >
        <h2>Password</h2>
        <ErrorBanner
          error={pwErrors.size === 0 && !wrongCurrent ? changePassword.error : null}
        />

        <label htmlFor="currentPassword">Current password</label>
        <input
          id="currentPassword"
          type="password"
          autoComplete="current-password"
          required
          value={current}
          onChange={(e) => setCurrent(e.target.value)}
          {...(wrongCurrent
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-current' }
            : fieldAria(pwErrors, 'current_password'))}
        />
        {wrongCurrent ? (
          <p className="fieldError" id="err-current">
            That is not your current password.
          </p>
        ) : (
          <FieldError errors={pwErrors} field="current_password" />
        )}

        <label htmlFor="newPassword">New password</label>
        <input
          id="newPassword"
          type="password"
          autoComplete="new-password"
          required
          minLength={8}
          maxLength={128}
          value={next}
          onChange={(e) => setNext(e.target.value)}
          {...fieldAria(pwErrors, 'new_password')}
        />
        <FieldError errors={pwErrors} field="new_password" />
        <p className="hint">8 to 128 characters.</p>

        <label htmlFor="confirmPassword">Repeat the new password</label>
        <input
          id="confirmPassword"
          type="password"
          autoComplete="new-password"
          required
          value={confirm}
          onChange={(e) => setConfirm(e.target.value)}
          aria-invalid={mismatch ? 'true' : undefined}
          aria-describedby={mismatch ? 'err-confirm' : undefined}
        />
        {mismatch ? (
          <p className="fieldError" id="err-confirm">
            The two new passwords do not match.
          </p>
        ) : null}

        <button type="submit" disabled={changePassword.isPending}>
          {changePassword.isPending ? 'Changing…' : 'Change password'}
        </button>
      </form>

      <section className="dangerZone">
        <h2>Delete your account</h2>
        <p>
          Every inventory you are the only owner of goes with it, along with its items, photos and
          tags. Inventories with another owner stay, and you are removed from them. This cannot be
          undone.
        </p>
        <button type="button" className="danger" onClick={() => setDeleting(true)}>
          Delete my account
        </button>
      </section>

      <ConfirmDialog
        open={deleting}
        title="Delete your account"
        body={
          <>
            <p>This is permanent.</p>
            <label htmlFor="deletePassword">Your password</label>
            <input
              id="deletePassword"
              type="password"
              autoComplete="current-password"
              value={deletePassword}
              onChange={(e) => setDeletePassword(e.target.value)}
            />
          </>
        }
        confirmWord={session.data?.email}
        confirmLabel="Delete my account"
        destructive
        busy={deleteMe.isPending}
        error={deleteMe.error}
        onCancel={() => {
          setDeleting(false)
          setDeletePassword('')
        }}
        onConfirm={() =>
          deleteMe.mutate(deletePassword, {
            onSuccess: () => {
              setDeletePassword('')
              onDeleted()
            },
          })
        }
      />
    </>
  )
}
```

- [ ] **Step 5: `TokensPage.tsx`**

```tsx
import { useState } from 'react'

import type { TokenDto } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { useToast } from '@/components/Toasts'
import { formatDateTime } from '@/lib/format'

import { useRevokeToken, useTokens } from './useAccount'

export function TokensPage({ onSignedOut }: { onSignedOut: () => void }) {
  const tokens = useTokens()
  const revoke = useRevokeToken()
  const toast = useToast()
  const [target, setTarget] = useState<TokenDto | null>(null)

  // Current first, then most recently used. The one you are holding is the one you look for.
  const list = [...(tokens.data ?? [])].sort((a, b) => {
    if (a.current !== b.current) return a.current ? -1 : 1
    return (b.last_used_at ?? '').localeCompare(a.last_used_at ?? '')
  })

  return (
    <>
      <h1 tabIndex={-1}>Signed-in devices</h1>
      <p className="hint">
        Every sign-in creates a token that does not expire on its own. Revoking one signs that
        device out immediately.
      </p>

      <ErrorBanner
        error={revoke.error?.code === 'not_found' ? null : (tokens.error ?? revoke.error)}
        onRetry={tokens.isError ? () => void tokens.refetch() : undefined}
      />
      {revoke.error?.code === 'not_found' ? (
        <p role="status">That device was already signed out. The list has been refreshed.</p>
      ) : null}

      {tokens.isSuccess && list.length === 0 ? (
        <EmptyState title="No devices" body="Nothing is signed in, which should be impossible." />
      ) : null}

      <ul className="rows" aria-label="Signed-in devices">
        {list.map((t) => (
          <li key={t.id}>
            <div>
              <strong>{t.name}</strong>
              {t.current ? <span className="badge">this browser</span> : null}
              <p className="muted">
                Added {formatDateTime(t.created_at)} · last used{' '}
                {formatDateTime(t.last_used_at, 'never')}
              </p>
            </div>
            <div className="rowActions">
              <button type="button" className="danger" onClick={() => setTarget(t)}>
                Revoke {t.name}
              </button>
            </div>
          </li>
        ))}
      </ul>

      <ConfirmDialog
        open={target !== null}
        title={target?.current === true ? 'Sign this browser out' : `Revoke ${target?.name ?? ''}`}
        body={
          target?.current === true
            ? // Revoking the current token is a sign-out with extra steps. Saying so beforehand
              // is the difference between a feature and a mystery.
              'This is the token this browser is using, so you will be signed out straight away and will have to sign in again.'
            : `${target?.name ?? 'That device'} is signed out immediately and has to sign in again to get back.`
        }
        confirmWord={target?.current === true ? target.name : undefined}
        confirmLabel={target?.current === true ? 'Sign out this browser' : 'Revoke'}
        destructive
        busy={revoke.isPending}
        error={revoke.error?.code === 'not_found' ? null : revoke.error}
        onCancel={() => setTarget(null)}
        onConfirm={() => {
          const t = target
          if (t === null) return
          revoke.mutate(t.id, {
            onSettled: () => setTarget(null),
            onSuccess: () => {
              if (t.current) {
                // The cookie still holds a token the API no longer knows, so the next request
                // would be a 401 from a page that thinks it is signed in. Go now, deliberately.
                onSignedOut()
              } else {
                toast(`${t.name} signed out.`)
              }
            },
          })
        }}
      />
    </>
  )
}
```

Add both routes to `router.tsx` as children of `appRoute`:

```tsx
export const accountRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/account',
  component: function Account() {
    const navigate = useNavigate()
    return <AccountPage onDeleted={() => void navigate({ to: '/signin', search: {}, replace: true })} />
  },
})

export const tokensRoute = createRoute({
  getParentRoute: () => appRoute,
  path: '/account/tokens',
  component: function Tokens() {
    const navigate = useNavigate()
    const signOut = useSignOut()
    return (
      <TokensPage
        onSignedOut={() => {
          // The proxy's cookie still holds the revoked token; clearing it is what makes the
          // next page load render the sign-in form rather than a 401 loop.
          signOut.mutate(undefined, {
            onSettled: () => void navigate({ to: '/signin', search: {}, replace: true }),
          })
        }}
      />
    )
  },
})
```

Add a link to `/account/tokens` from the account screen and from the shell's account nav.

- [ ] **Step 6: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): account settings and active sessions"
```

- [ ] **Step 7: Gate — on staging, with a throwaway account**

Do **not** run the delete-account step against the seed owner. Register a throwaway first:

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…; INV=…
CODE="$(curl -sS -X POST "$API/inventories/$INV/invites" -H "authorization: Bearer $TOKEN" \
  -H 'content-type: application/json' -d '{"role":"viewer","max_uses":1,"expires_in_hours":2}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')"
echo "https://staging.ui.taldro.com/register?invite=$CODE"
```

Register `web-task10-<date>@taldro.test` through that link, then in the browser:

1. `/account` shows the email and the display name from registration.
2. Change the display name to `Renamed Person`, Save. Devtools → the PATCH body is exactly
   `{"display_name":"Renamed Person"}`. **The header updates without a reload.**
3. `/account/tokens` lists one token, named from the browser (`Firefox on Linux` or similar) with
   a **this browser** badge and a recent "last used".
4. Sign in to the same account from a **second browser** (or a private window). Reload
   `/account/tokens` in the first: two rows, one badged, and the second one's name comes from the
   other browser's user agent. This is the operation 31 evidence.
5. Change the password: current + new + repeat. Type a **mismatched** repeat first — the page says
   so and devtools shows **no request**. Then type a **wrong current password** — the page marks
   that field and **you stay signed in** (this is the one that matters; a 401 here must not sign
   you out). Then do it correctly: fields clear, toast appears.
6. Sign out and sign back in with the **new** password. It works.
7. On `/account/tokens`, revoke the **other** browser's token. That browser's next action lands on
   the sign-in form.
8. Revoke the **current** token. The confirm says you will be signed out and asks you to type the
   token name; after confirming, this browser lands on `/signin`. Confirm with the API that the
   old token is dead:
   ```bash
   curl -sS -o /dev/null -w '%{http_code}\n' "$API/me" -H "authorization: Bearer $OLD_TOKEN"
   ```
   Expected `401`.
9. Sign in again, then `/account` → **Delete my account**: it asks for the password *and* for the
   email to be typed. Confirm. The browser lands on `/signin` and:
   ```bash
   curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$API/auth/login" \
     -H 'content-type: application/json' \
     -d '{"email":"web-task10-<date>@taldro.test","password":"<new>","token_name":"probe"}'
   ```
   Expected `401` — the account is gone.
10. Confirm the seed owner's inventory survived (the deleted account was only a viewer):
    ```bash
    curl -sS "$API/inventories/$INV" -H "authorization: Bearer $TOKEN" | python3 -m json.tool
    ```

Paste steps 1–10 into the PR.

## Plan defects found

1. **A wrong current password is a 401, and the global 401 handling signs the user out.** Left
   alone, mistyping your own password on the change-password form would log you out — a
   spectacular own goal. `invalid_credentials` is therefore caught on the field in
   `AccountPage`, before the global handler sees it. The same applies to `DELETE /me`, whose
   password check answers 401 for the same reason.
2. **Revoking the current token leaves a cookie holding a dead bearer.** The proxy would keep
   attaching it and every request would 401 from a page that believes it is signed in. `TokensPage`
   therefore calls `useSignOut` on that path, which clears the cookie, rather than merely
   navigating.
3. **`DELETE /me` takes a body.** `DeleteMeRequest` requires `password`, which is unusual for a
   DELETE and is easy to miss — `api.DELETE('/api/v1/me', { body: { password } })`, not
   `api.DELETE('/api/v1/me')`. A body-less call is a 400, not a 401, which reads as a routing bug.
4. **The password fields must be cleared on success.** A successful change that leaves the old and
   new passwords in the DOM is a screenshot or a shoulder-surf away from being an incident, and
   nothing about the page hints that they are still there.
5. **The confirmation field is local only.** `ChangePasswordRequest` has `current_password` and
   `new_password` and nothing else, so a mismatch must be caught before a request rather than sent
   and rejected — there is no field for the API to reject it on.
