# Task 3: Register and the three-state invite flow

**Operations 4–6:** `register`, `preview_invite`, `accept_invite`.

Registration is invite-only (API spec section 5), so the invite link is the front door. It has to
work for someone who is signed out, has no account, and pasted the link into a phone — and it has
to survive the hop through sign-in or registration without losing the code.

**Files:**
- Create: `ui/web/src/auth/RegisterPage.tsx`, `auth/InvitePage.tsx`, `auth/useInvite.ts`
- Create: `ui/web/src/auth/RegisterPage.test.tsx`, `auth/InvitePage.test.tsx`
- Modify: `ui/web/src/router.tsx` (the `/register` and `/invite/$code` routes, the guard and the shell split), `test/handlers.ts`, `test/fixtures.ts`
- Test: the two `.test.tsx` above

**Interfaces:**
- Consumes (task 2): `api`, `unwrap`, `ApiError`, `toApiError`, `qk`, `useSession`, `useSignIn`, `defaultTokenName`, `ErrorBanner`, `useFieldErrors`, `FieldError`, `fieldAria`, `useToast`, `SignInPage`; `InvitePreview`, `RegisterResponseNoToken`, `InventorySummary` from `types.ts`; `server`, `handlers`, `base`, `envelope` from the test kit.
- Produces:
  ```ts
  // auth/useInvite.ts
  export function useInvitePreview(code: string): UseQueryResult<InvitePreview, ApiError>
  export function useAcceptInvite(): UseMutationResult<InventorySummary, ApiError, string>
  export interface RegisterInput {
    email: string; password: string; displayName: string
    inviteCode: string | null; tokenName: string; remember: boolean
  }
  export function useRegister(): UseMutationResult<RegisterResponseNoToken, ApiError, RegisterInput>

  // auth/RegisterPage.tsx
  export function RegisterPage(p: {
    initialInviteCode?: string
    onRegistered: (r: RegisterResponseNoToken) => void
  }): JSX.Element

  // auth/InvitePage.tsx
  export function InvitePage(p: { code: string }): JSX.Element

  // router.tsx
  export const registerRoute, inviteRoute   // added to routeTree
  export function requireSignedIn(): void   // throws redirect({ to: '/signin', search: { next } })
  ```

- [ ] **Step 1: Worktree**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/ui-03-register-invite -b ui-03-register-invite origin/main
cd .claude/worktrees/ui-03-register-invite/ui/web && npm ci && cd ../..
```

- [ ] **Step 2: Failing tests**

Add to `ui/web/test/fixtures.ts`:

```ts
import type { InvitePreview } from '@/api/types'

export const invitePreview: InvitePreview = { inventory_name: 'Garage', role: 'editor' }
export const INVITE_CODE = 'kx7f2p9q'
```

Add to `ui/web/test/handlers.ts`:

```ts
import { INVITE_CODE, invitePreview, inventory, user } from './fixtures'

// appended to `handlers`
  http.get(`${base}/invites/:code`, ({ params }) =>
    params.code === INVITE_CODE
      ? HttpResponse.json(invitePreview)
      : HttpResponse.json(
          { error: { code: 'not_found', message: 'no such invite', details: { resource: 'invite' }, request_id: 'r' } },
          { status: 404 },
        ),
  ),
  http.post(`${base}/invites/:code/accept`, () => HttpResponse.json(inventory)),
  http.post(`${base}/auth/register`, () => HttpResponse.json({ user, inventory }, { status: 201 })),
```

Create `ui/web/src/auth/InvitePage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InvitePage } from '@/auth/InvitePage'
import { INVITE_CODE, envelope } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrap(node: ReactNode) {
  return render(<QueryClientProvider client={makeQueryClient()}>{node}</QueryClientProvider>)
}

function signedOut() {
  server.use(
    http.get(`${base}/me`, () =>
      HttpResponse.json(envelope('unauthorized', 'no token'), { status: 401 }),
    ),
  )
}

describe('InvitePage', () => {
  it('previews anonymously, naming the inventory and the role', async () => {
    // GET /invites/{code} needs no auth (API spec section 7), which is the whole point: a
    // stranger with the link must be able to see what they are being offered.
    signedOut()
    wrap(<InvitePage code={INVITE_CODE} />)
    expect(await screen.findByText(/Garage/)).toBeInTheDocument()
    expect(screen.getByText(/editor/)).toBeInTheDocument()
  })

  it('offers both branches when signed out and carries the code into each', async () => {
    signedOut()
    wrap(<InvitePage code={INVITE_CODE} />)
    const create = await screen.findByRole('link', { name: /create an account/i })
    const signIn = screen.getByRole('link', { name: /sign in/i })
    expect(create).toHaveAttribute('href', expect.stringContaining(`invite=${INVITE_CODE}`))
    expect(signIn).toHaveAttribute('href', expect.stringContaining(`next=`))
    expect(signIn.getAttribute('href')).toContain(encodeURIComponent(`/invite/${INVITE_CODE}`))
  })

  it('offers Join when signed in, and reports the inventory it joined', async () => {
    wrap(<InvitePage code={INVITE_CODE} />)
    await userEvent.click(await screen.findByRole('button', { name: /join/i }))
    expect(await screen.findByText(/Kitchen/)).toBeInTheDocument()
  })

  it('renders a 410 invite_expired as a terminal state, not a retryable error', async () => {
    // invite_expired is a 410, not a 409. Branching on status would miss it entirely.
    signedOut()
    server.use(
      http.get(`${base}/invites/:code`, () =>
        HttpResponse.json(envelope('invite_expired', 'This invite is no longer valid.'), {
          status: 410,
        }),
      ),
    )
    wrap(<InvitePage code={INVITE_CODE} />)
    expect(await screen.findByText(/no longer valid/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /retry/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /join/i })).not.toBeInTheDocument()
  })

  it('renders an unknown code as a plain not-found', async () => {
    signedOut()
    wrap(<InvitePage code="nope" />)
    expect(await screen.findByText(/no invite with that code/i)).toBeInTheDocument()
  })
})
```

Create `ui/web/src/auth/RegisterPage.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { RegisterPage } from '@/auth/RegisterPage'
import { INVITE_CODE, envelope, inventory, user } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrap(node: ReactNode) {
  return render(<QueryClientProvider client={makeQueryClient()}>{node}</QueryClientProvider>)
}

describe('RegisterPage', () => {
  it('prefills the invite code and sends it', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    const onRegistered = vi.fn()
    wrap(<RegisterPage initialInviteCode={INVITE_CODE} onRegistered={onRegistered} />)

    expect(screen.getByLabelText(/invite code/i)).toHaveValue(INVITE_CODE)
    await userEvent.type(screen.getByLabelText(/^email/i), 'new@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'New Person')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(bodies[0]).toMatchObject({
      email: 'new@taldro.test',
      password: 'hunter2hunter2',
      display_name: 'New Person',
      invite_code: INVITE_CODE,
    })
    expect(onRegistered).toHaveBeenCalledTimes(1)
  })

  it('omits invite_code entirely when the field is empty', async () => {
    // The very first user of an instance registers without one, and the field is nullable in
    // the schema — but sending "" would be a 422 on a field the user left blank on purpose.
    const bodies: Record<string, unknown>[] = []
    server.use(
      http.post(`${base}/auth/register`, async ({ request }) => {
        bodies.push((await request.json()) as Record<string, unknown>)
        return HttpResponse.json({ user, inventory }, { status: 201 })
      }),
    )
    wrap(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'first@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'First')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(bodies[0]).not.toHaveProperty('invite_code')
  })

  it('binds email_taken to the email field and links to sign in', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('email_taken', 'That email already has an account.'), {
          status: 409,
        }),
      ),
    )
    wrap(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'seed@taldro.test')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'Seed')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/^email/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByText(/already has an account/i)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /sign in/i })).toBeInTheDocument()
  })

  it('binds each validation_failed field to its own input', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'password', message: 'must be 8 to 128 characters' },
            { field: 'display_name', message: 'must not be empty' },
          ]),
          { status: 422 },
        ),
      ),
    )
    wrap(<RegisterPage onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'short')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByText(/8 to 128/)).toBeInTheDocument()
    expect(screen.getByText(/must not be empty/)).toBeInTheDocument()
    expect(screen.getByLabelText(/^password/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByLabelText(/display name/i)).toHaveAttribute('aria-invalid', 'true')
  })

  it('renders invite_expired against the invite field', async () => {
    server.use(
      http.post(`${base}/auth/register`, () =>
        HttpResponse.json(envelope('invite_expired', 'This invite is no longer valid.'), {
          status: 410,
        }),
      ),
    )
    wrap(<RegisterPage initialInviteCode="expired" onRegistered={() => {}} />)

    await userEvent.type(screen.getByLabelText(/^email/i), 'a@b.c')
    await userEvent.type(screen.getByLabelText(/^password/i), 'hunter2hunter2')
    await userEvent.type(screen.getByLabelText(/display name/i), 'X')
    await userEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByLabelText(/invite code/i)).toHaveAttribute('aria-invalid', 'true')
  })
})
```

```bash
cd ui/web && npm run test 2>&1 | tail -10
```

Expected: failures resolving `@/auth/InvitePage` and `@/auth/RegisterPage`.

- [ ] **Step 3: `useInvite.ts`**

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { InventorySummary, InvitePreview, RegisterResponseNoToken } from '@/api/types'

/** Anonymous: the preview needs no auth, which is what makes a pasted link work. */
export function useInvitePreview(code: string): UseQueryResult<InvitePreview, ApiError> {
  return useQuery<InvitePreview, ApiError>({
    queryKey: qk.invitePreview(code),
    queryFn: () => unwrap(api.GET('/invites/{code}', { params: { path: { code } } })),
    // A 404 and a 410 are both final answers about this code; retrying either says nothing new.
    retry: false,
    enabled: code.length > 0,
  })
}

export function useAcceptInvite(): UseMutationResult<InventorySummary, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<InventorySummary, ApiError, string>({
    mutationFn: (code) =>
      unwrap(api.POST('/invites/{code}/accept', { params: { path: { code } } })),
    onSuccess: async (summary) => {
      // The response IS the summary, so the switcher can show the new inventory without
      // waiting for a list refetch — but the list is now wrong, so invalidate it too.
      qc.setQueryData(qk.inventory(summary.id), summary)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

export interface RegisterInput {
  email: string
  password: string
  displayName: string
  /** `null` or an empty string omits the field: the first user of an instance has no code. */
  inviteCode: string | null
  tokenName: string
  remember: boolean
}

export function useRegister(): UseMutationResult<RegisterResponseNoToken, ApiError, RegisterInput> {
  const qc = useQueryClient()
  return useMutation<RegisterResponseNoToken, ApiError, RegisterInput>({
    mutationFn: async ({ email, password, displayName, inviteCode, tokenName, remember }) => {
      const code = inviteCode?.trim() ?? ''
      return unwrap(
        api.POST('/auth/register', {
          body: {
            email,
            password,
            display_name: displayName,
            token_name: tokenName,
            // Omit, never send "": the schema types it nullable, but an empty string is a
            // value the API validates and refuses, and the user left it blank deliberately.
            ...(code === '' ? {} : { invite_code: code }),
          },
          params: remember ? {} : { query: { remember: '0' } },
        }),
      ) as Promise<RegisterResponseNoToken>
    },
    onSuccess: async (data) => {
      qc.setQueryData(qk.me(), data.user)
      qc.setQueryData(qk.inventory(data.inventory.id), data.inventory)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
```

- [ ] **Step 4: `RegisterPage.tsx`**

```tsx
import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { RegisterResponseNoToken } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

import { useRegister } from './useInvite'
import { defaultTokenName } from './useSession'

export function RegisterPage({
  initialInviteCode,
  onRegistered,
}: {
  initialInviteCode?: string
  onRegistered: (r: RegisterResponseNoToken) => void
}) {
  const register = useRegister()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [inviteCode, setInviteCode] = useState(initialInviteCode ?? '')
  const [tokenName, setTokenName] = useState(() => defaultTokenName())
  const [remember, setRemember] = useState(true)

  const fieldErrors = useFieldErrors(register.error)
  const err = register.error === null ? null : toApiError(register.error)
  // Two 4xx codes belong on a specific field rather than in the banner; the rest go to the
  // banner because they are about the request, not about one input.
  const emailTaken = err?.code === 'email_taken'
  const inviteBad = err?.code === 'invite_expired' || err?.code === 'not_found'
  const banner = err !== null && !emailTaken && !inviteBad && fieldErrors.size === 0 ? err : null

  return (
    <main className="card">
      <h1>Create your taldro account</h1>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          register.mutate(
            { email, password, displayName, inviteCode, tokenName, remember },
            { onSuccess: onRegistered },
          )
        }}
      >
        <ErrorBanner error={banner} />

        <label htmlFor="email">Email</label>
        <input
          id="email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          {...(emailTaken
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-email-taken' }
            : fieldAria(fieldErrors, 'email'))}
        />
        {emailTaken ? (
          <p className="fieldError" id="err-email-taken">
            {err.message}{' '}
            <Link to="/signin" search={{}}>
              Sign in
            </Link>{' '}
            instead.
          </p>
        ) : (
          <FieldError errors={fieldErrors} field="email" />
        )}

        <label htmlFor="password">Password</label>
        <input
          id="password"
          type="password"
          autoComplete="new-password"
          required
          minLength={8}
          maxLength={128}
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          {...fieldAria(fieldErrors, 'password')}
        />
        <FieldError errors={fieldErrors} field="password" />
        <p className="hint">8 to 128 characters.</p>

        <label htmlFor="displayName">Display name</label>
        <input
          id="displayName"
          type="text"
          autoComplete="name"
          required
          maxLength={100}
          value={displayName}
          onChange={(e) => setDisplayName(e.target.value)}
          {...fieldAria(fieldErrors, 'display_name')}
        />
        <FieldError errors={fieldErrors} field="display_name" />

        <label htmlFor="inviteCode">Invite code</label>
        <input
          id="inviteCode"
          type="text"
          value={inviteCode}
          onChange={(e) => setInviteCode(e.target.value)}
          {...(inviteBad
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-invite' }
            : fieldAria(fieldErrors, 'invite_code'))}
        />
        {inviteBad ? (
          <p className="fieldError" id="err-invite">
            {err.message}
          </p>
        ) : (
          <FieldError errors={fieldErrors} field="invite_code" />
        )}
        <p className="hint">
          Required, unless you are the very first person on this taldro instance.
        </p>

        <label htmlFor="tokenName">Name for this device</label>
        <input
          id="tokenName"
          type="text"
          maxLength={100}
          value={tokenName}
          onChange={(e) => setTokenName(e.target.value)}
          {...fieldAria(fieldErrors, 'token_name')}
        />
        <FieldError errors={fieldErrors} field="token_name" />

        <label className="checkbox">
          <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} />
          Stay signed in for 30 days
        </label>

        <button type="submit" disabled={register.isPending}>
          {register.isPending ? 'Creating…' : 'Create account'}
        </button>
      </form>
      <p>
        Already have an account?{' '}
        <Link to="/signin" search={{}}>
          Sign in
        </Link>
        .
      </p>
    </main>
  )
}
```

- [ ] **Step 5: `InvitePage.tsx` — the three states**

```tsx
import { Link, useNavigate } from '@tanstack/react-router'

import { toApiError } from '@/api/errors'
import { useSession } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'

import { useAcceptInvite, useInvitePreview } from './useInvite'

/**
 * Three states, chosen by the boot query rather than by a router guard, because this is the one
 * route that must render for a signed-out stranger AND for a signed-in member.
 *
 * The code is carried across the auth hop in the URL, never in memory: a sign-in is a full
 * navigation and anything held in a component is gone by the time it returns. `?invite=` for the
 * register branch (the field prefills), `?next=` for the sign-in branch (which lands back here).
 */
export function InvitePage({ code }: { code: string }) {
  const session = useSession()
  const preview = useInvitePreview(code)
  const accept = useAcceptInvite()
  const navigate = useNavigate()

  if (preview.isPending || session.isPending) {
    return (
      <main className="card">
        <p>Loading the invite…</p>
      </main>
    )
  }

  if (preview.isError) {
    const e = toApiError(preview.error)
    // Both are final answers about this code, so neither offers a retry — a Retry button here
    // would invite the reader to press it forever.
    const message =
      e.code === 'invite_expired'
        ? 'This invite is no longer valid. It expired, or it has been used as many times as it allows.'
        : e.code === 'not_found'
          ? 'There is no invite with that code. Check the link, or ask for a new one.'
          : e.message
    return (
      <main className="card">
        <h1>Invite</h1>
        <p role="alert">{message}</p>
        <p>
          <Link to="/signin" search={{}}>
            Sign in
          </Link>
        </p>
      </main>
    )
  }

  const { inventory_name: name, role } = preview.data
  const signedIn = session.data !== null && session.data !== undefined

  return (
    <main className="card">
      <h1>Join {name}</h1>
      <p>
        You have been invited to <strong>{name}</strong> as <strong>{role}</strong>.
      </p>

      {signedIn ? (
        <>
          <ErrorBanner error={accept.error} />
          {accept.isSuccess ? (
            <p role="status">
              You are now a member of <strong>{accept.data.name}</strong>.
            </p>
          ) : (
            <button
              type="button"
              disabled={accept.isPending}
              onClick={() =>
                accept.mutate(code, {
                  onSuccess: (summary) => {
                    void navigate({ to: '/inv/$inv', params: { inv: summary.id } })
                  },
                })
              }
            >
              {accept.isPending ? 'Joining…' : 'Join this inventory'}
            </button>
          )}
          <p className="hint">
            Signed in as {session.data?.email}. Joining adds this inventory to your account.
          </p>
        </>
      ) : (
        <>
          <p>You need a taldro account to accept it.</p>
          <p>
            <Link to="/register" search={{ invite: code }}>
              Create an account
            </Link>
          </p>
          <p>
            Already have one?{' '}
            <Link to="/signin" search={{ next: `/invite/${code}` }}>
              Sign in
            </Link>{' '}
            and you will come straight back here.
          </p>
        </>
      )}
    </main>
  )
}
```

Note what `navigate({ to: '/inv/$inv' })` needs: that route does not exist until task 4. Until it
does, the success branch renders the "You are now a member" line and stops — which is why the test
asserts on that line rather than on a navigation. Task 4's step that adds `/inv/$inv` also
uncomments the `navigate` call and extends this test to assert the redirect.

- [ ] **Step 6: The routes and the signed-out/signed-in split**

Rewrite `ui/web/src/router.tsx`'s route list:

```tsx
import { createRoute, redirect, useNavigate } from '@tanstack/react-router'

import { InvitePage } from '@/auth/InvitePage'
import { RegisterPage } from '@/auth/RegisterPage'

export const registerRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/register',
  validateSearch: (search: Record<string, unknown>): { invite?: string } =>
    typeof search.invite === 'string' && search.invite !== '' ? { invite: search.invite } : {},
  component: function Register() {
    const { invite } = registerRoute.useSearch()
    const navigate = useNavigate()
    return (
      <RegisterPage
        {...(invite === undefined ? {} : { initialInviteCode: invite })}
        onRegistered={() => {
          void navigate({ to: '/', replace: true })
        }}
      />
    )
  },
})

export const inviteRoute = createRoute({
  getParentRoute: () => rootRoute,
  // `$code` is a single path segment, so TanStack Router percent-decodes it for us and a code
  // containing a `/` could not have been a valid code in the first place.
  path: '/invite/$code',
  component: function Invite() {
    const { code } = inviteRoute.useParams()
    return <InvitePage code={code} />
  },
})

export const routeTree = rootRoute.addChildren([
  indexRoute,
  signInRoute,
  registerRoute,
  inviteRoute,
])
```

and add the guard every signed-in route will use from task 4 on. It lives here so exactly one
place decides what "signed out" does:

```tsx
import type { QueryClient } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import { toApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { UserDto } from '@/api/types'

/**
 * The single sign-in guard. It uses the router context's QueryClient rather than a hook,
 * because `beforeLoad` runs outside React — and it fetches through the same query key the
 * shell reads, so a guarded navigation costs no extra request.
 *
 * `next` carries the whole href, so a deep link into an item survives the sign-in hop.
 */
export async function requireSignedIn(qc: QueryClient, href: string): Promise<UserDto> {
  const user = await qc.ensureQueryData<UserDto | null>({
    queryKey: qk.me(),
    queryFn: async () => {
      try {
        return await unwrap(api.GET('/me'))
      } catch (e) {
        if (toApiError(e).code === 'unauthorized') return null
        throw e
      }
    },
  })
  if (user === null) throw redirect({ to: '/signin', search: { next: href } })
  return user
}
```

Wire the `QueryClient` into the router context so `beforeLoad` can reach it — `main.tsx` becomes:

```tsx
const queryClient = makeQueryClient()

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>
  </StrictMode>,
)
```

and `router.tsx`'s root route declares the context type:

```tsx
export interface RouterContext {
  queryClient: QueryClient
}

const rootRoute = createRootRouteWithContext<RouterContext>()({ component: App })

export const router = createRouter({
  routeTree,
  defaultPreload: false,
  context: { queryClient: undefined! },   // replaced by RouterProvider's `context` prop
})
```

- [ ] **Step 7: Green, lint, commit**

```bash
cd ui/web && npm run test && npm run lint && npm run typecheck && npm run build
cd ../.. && git add ui && git commit -m "feat(ui): register and the three-state invite flow"
```

- [ ] **Step 8: Gate — the invite link end to end on staging**

Create an invite against staging by hand, then walk it as a stranger would. `TOKEN` is the staging
seed owner's (Bitwarden: "taldro staging seed owner"); `INV` is any inventory it owns.

```bash
API=https://staging.api.taldro.com/api/v1
TOKEN=…    # never paste this into a PR
INV="$(curl -sS "$API/inventories" -H "authorization: Bearer $TOKEN" | python3 -c 'import json,sys;print(json.load(sys.stdin)[0]["id"])')"
CODE="$(curl -sS -X POST "$API/inventories/$INV/invites" \
  -H "authorization: Bearer $TOKEN" -H 'content-type: application/json' \
  -d '{"role":"editor","max_uses":1,"expires_in_hours":24}' \
  | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')"
echo "https://staging.ui.taldro.com/invite/$CODE"
```

In a **private window** (no session), open that URL and confirm:

1. It renders "Join &lt;inventory&gt;" and "as editor" without any sign-in.
2. Devtools → Network: `GET /api/v1/invites/<code>` was a 200 **with no `Authorization` header on
   the request** — the preview is genuinely anonymous.
3. "Create an account" lands on `/register?invite=<code>` with the field prefilled.
4. Register a throwaway account (`web-invite-<date>@taldro.test`). It lands signed in.
5. `GET /api/v1/inventories` now lists the invited inventory with `"role":"editor"`.
6. In a **second** private window, open the same invite URL again: because `max_uses: 1` is
   reached, the page renders the terminal "no longer valid" state with no Retry and no Join.
7. Repeat with a *fresh* invite and the "Sign in" branch instead: it goes to
   `/signin?next=%2Finvite%2F<code>`, and signing in lands **back on the invite page**, not on the
   home route. That is the property the whole three-state design exists for.

Clean up:

```bash
NEW_USER_TOKEN=…   # from the registration, read out of the browser is not possible (httpOnly);
                   # instead log in with curl as the throwaway account to get one
curl -sS -X DELETE "$API/me" -H "authorization: Bearer $NEW_USER_TOKEN" \
  -H 'content-type: application/json' -d '{"password":"…"}' -o /dev/null -w '%{http_code}\n'
curl -sS "$API/inventories/$INV/invites" -H "authorization: Bearer $TOKEN" | python3 -m json.tool
```

Expected: `204`, and no leftover unused invites on that inventory. Paste the observations into the
PR; open it, wait for green, merge.

## Plan defects found

1. **`invite_expired` is a 410, not a 409.** API spec section 11 lists it under 410 and the
   OpenAPI document agrees. Any code that branched on `status === 409` would treat an expired
   invite as a generic conflict and render the wrong sentence. This is the concrete reason the
   Global Constraint says branch on `code`, never on `status`; the test in step 2 pins it.
2. **`InvitePage` cannot navigate to `/inv/$inv` yet.** That route arrives in task 4. Step 5 says
   so explicitly and the test asserts on the success text instead, so this task's gate does not
   depend on a route it does not deliver. Task 4's step that adds the route also extends this
   test — it is listed in task 4's file list for that reason.
3. **The code must travel in the URL, not in memory or `sessionStorage`.** A sign-in is a full
   navigation; a component holding the code is gone before it returns, and page storage is
   forbidden by the Global Constraints. `?invite=` and `?next=` are the whole mechanism, which is
   also why they are typed by `validateSearch` rather than read ad hoc.
</content>
</invoke>
