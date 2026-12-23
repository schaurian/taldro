import type { QueryClient } from '@tanstack/react-query'
import { fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { CreateTokenDialog } from '@/routes/account/CreateTokenDialog'

import { createdToken, envelope } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const SECRET = 'tal_EXAMPLE_ONLY_not_a_real_token'

function dialog(): HTMLElement {
  const el = document.querySelector('[role="dialog"]')
  if (el === null) throw new Error('no dialog is open')
  return el as HTMLElement
}

/**
 * The dialog as a screen actually uses it: the OPEN flag is state somebody else owns, so closing
 * and reopening goes through the same path `TokensPage` does. `renderWithRouter`'s `rerender`
 * cannot be used for this -- it replaces the whole tree with the bare element, which drops
 * `MantineProvider` and every Mantine component under it throws.
 */
function Harness({ onClose }: { onClose: () => void }) {
  const [open, setOpen] = useState(true)
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        reopen
      </button>
      <CreateTokenDialog
        open={open}
        onClose={() => {
          setOpen(false)
          onClose()
        }}
      />
    </>
  )
}

/**
 * Every token secret TanStack is still holding. `getMutationCache().getAll()` is the whole store:
 * a mutation stays there after its component unmounts, until `reset` removes it or garbage
 * collection does -- minutes later, by default.
 */
function secretsInCache(qc: QueryClient): (string | undefined)[] {
  return qc
    .getMutationCache()
    .getAll()
    .map((m) => (m.state.data as { token?: string } | undefined)?.token)
    .filter((t) => t !== undefined)
}

async function create(name = 'Backup script') {
  await userEvent.type(await screen.findByLabelText(/^name$/i), name)
  await userEvent.click(screen.getByRole('button', { name: 'Create script key' }))
}

describe('CreateTokenDialog', () => {
  /**
   * The body the API declares, with the two options this dialog exists for. `expires_in_days` is
   * OMITTED for "never" rather than sent as null -- the schema's own description says omitted
   * means never, and it is the shape that survives the day the range validation stops making an
   * exception for null (same trade as `InvitesPage::writeOf`). `read_only` is always sent,
   * because the person made a choice about it.
   * Mutation: send `expires_in_days: null` for never -> `expect(bodies[0]).toEqual({ name: 'Backup script', read_only: true })`
   * fails with the extra key.
   */
  it('sends the name, the read-only choice, and omits the expiry for never', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/tokens`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(createdToken({ read_only: true }), { status: 201 })
      }),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await userEvent.click(await screen.findByRole('switch', { name: 'Read-only' }))
    await create()

    expect(bodies[0]).toEqual({ name: 'Backup script', read_only: true })
  })

  it('sends the expiry the reader picked', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/me/tokens`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(createdToken(), { status: 201 })
      }),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await userEvent.selectOptions(await screen.findByLabelText(/^expires$/i), '90')
    await create()

    expect(bodies[0]).toEqual({
      name: 'Backup script',
      expires_in_days: 90,
      read_only: false,
    })
  })

  /**
   * The secret is shown once, with a copy control and the sentence that says so. The form is gone
   * by then: a second Create from the same dialog would make a second token nobody asked for.
   * Mutation: keep the form mounted beside the secret -> `expect(within(dialog()).queryByLabelText(/^name$/i)).not.toBeInTheDocument()`
   * fails.
   */
  it('shows the secret exactly once, with a copy control and the warning', async () => {
    const copied: string[] = []
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: (t: string) => (copied.push(t), Promise.resolve()) },
      configurable: true,
    })
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()

    expect(await screen.findByText(SECRET)).toBeInTheDocument()
    expect(screen.getByText('Copy it now. This is the only time it is shown.')).toBeInTheDocument()
    expect(within(dialog()).queryByLabelText(/^name$/i)).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
    expect(copied).toEqual([SECRET])
  })

  /**
   * Closing forgets the secret. Nothing about a token ever goes into page storage, and a dialog
   * that handed the last one back on reopening would be a store of exactly that kind with extra
   * steps.
   *
   * The mutation that holds the secret now lives in `CreateTokenDialog` itself, above the body
   * the `Modal` unmounts, so unmounting is no longer one of the things keeping the secret out of
   * the reopened dialog: `create.reset()` is the only one.
   * Mutation: drop `create.reset()` from `close` ->
   * `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()` fails after reopening, finding
   * `<code>tal_EXAMPLE_ONLY_not_a_real_token</code>` still on screen.
   */
  it('forgets the secret when it closes', async () => {
    const onClose = vi.fn()
    await renderWithRouter(<Harness onClose={onClose} />)
    await create()
    await screen.findByText(SECRET)

    await userEvent.click(screen.getByRole('button', { name: 'Done' }))
    expect(onClose).toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'reopen' }))

    expect(screen.queryByText(SECRET)).not.toBeInTheDocument()
    expect(await screen.findByLabelText(/^name$/i)).toHaveValue('')
  })

  /**
   * The header's X, Escape and a click on the overlay are exits Mantine drives itself, and it
   * drives them by calling the `Modal`'s `onClose`. Wired straight to the caller's `onClose`, all
   * three skipped the reset, and the secret stayed in TanStack's mutation cache until garbage
   * collection -- reachable from the devtools and from any code holding the QueryClient, for
   * minutes, after a reader pressed Escape to get rid of it.
   *
   * The cache, not the screen, is the assertion: the screen is empty either way, because the
   * `Modal` unmounts its children. And `reset` alone does not empty it -- it detaches this
   * component and leaves the mutation behind -- which is why `close` removes the mutation by key.
   * Mutation: drop the `cache.remove` loop from `close` ->
   * `expect(secretsInCache(qc)).toEqual([])` fails with
   * `[ 'tal_EXAMPLE_ONLY_not_a_real_token' ]`.
   */
  it('forgets the secret when Escape or the X closes it', async () => {
    const qc = makeQueryClient()
    const onClose = vi.fn()
    await renderWithRouter(<Harness onClose={onClose} />, qc)
    await create()
    await screen.findByText(SECRET)
    expect(secretsInCache(qc)).toEqual([SECRET])

    await userEvent.keyboard('{Escape}')
    expect(onClose).toHaveBeenCalled()
    expect(secretsInCache(qc)).toEqual([])

    await userEvent.click(screen.getByRole('button', { name: 'reopen' }))
    await create('Second script')
    await screen.findByText(SECRET)
    await userEvent.click(within(dialog()).getByRole('button', { name: 'Close' }))
    expect(secretsInCache(qc)).toEqual([])
  })

  /**
   * A name the account already uses is a 409 of its own, and it belongs on the name field.
   * Mutation: send it to `ErrorBanner` -> `expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription(/already have a token with that name/)`
   * fails.
   */
  it('puts a taken name on the name field', async () => {
    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('token_name_taken', 'taken', { name: 'Backup script' }), {
          status: 409,
        }),
      ),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()

    await screen.findByText('You already have a key with that name.')
    expect(await screen.findByLabelText(/^name$/i)).toHaveAccessibleDescription(
      /already have a key with that name/,
    )
  })

  /**
   * The two 403s the API can answer here, in the reader's words rather than in a status. The
   * read-only one is the one the spec's testing section names: a read-only token may only GET and
   * HEAD, and the extractor refuses this POST before any handler runs.
   * Mutation: answer `SESSION_REQUIRED` for every forbidden -> the first arm fails on
   * `expect(await screen.findByText('This key is read-only. It can read, and nothing else.'))`.
   */
  it('says why a read-only token and an API token are refused', async () => {
    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('forbidden', 'read only', { reason: 'token_read_only' }), {
          status: 403,
        }),
      ),
    )
    const first = await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()
    expect(
      await screen.findByText('This key is read-only. It can read, and nothing else.'),
    ).toBeInTheDocument()
    // The form stays: the refusal is about the credential, not about what was typed.
    expect(screen.getByLabelText(/^name$/i)).toBeInTheDocument()
    first.unmount()

    server.use(
      http.post(`${base}/me/tokens`, () =>
        HttpResponse.json(envelope('forbidden', 'session only', { reason: 'session_required' }), {
          status: 403,
        }),
      ),
    )
    await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
    await create()
    expect(
      await screen.findByText(
        'Only a signed-in browser can create a key. A script key cannot create another one.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * The nightly Stryker survivors of #196 in this file: what the form shows when nothing has gone
   * wrong yet, which failures go to the banner and which to a field, the four expiry options, the
   * copy toasts, and the close that forgets only its own mutation.
   */
  describe('the rest of the dialog', () => {
    /**
     * Mutations: `create.error === null ? null : ...` -> `false` -> a network banner on a fresh
     * form; `ours === null || nameTaken ? null : ...` -> `false` -> an empty alert beside it.
     */
    it('opens with no alert at all', async () => {
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      await screen.findByLabelText(/^name$/i)
      expect(within(dialog()).queryByRole('alert')).not.toBeInTheDocument()
    })

    /**
     * Mutations: `banner = err !== null && ... ? err : null` -> `false`, or `err !== null` ->
     * `err === null`, or `ours === null` -> `ours !== null` -> the server's own failure is never
     * shown.
     */
    it('puts a failure it has no sentence for in the banner', async () => {
      server.use(
        http.post(`${base}/me/tokens`, () =>
          HttpResponse.json(envelope('internal', 'the database is down'), { status: 500 }),
        ),
      )
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      await create()
      expect(await within(dialog()).findByRole('alert')).toHaveTextContent('the database is down')
    })

    /**
     * Mutations: `banner = ... ? err : null` -> `true`, or `ours === null` -> `true`, or either
     * `&&` -> `||` -> the taken name is said twice, once more in the banner.
     */
    it('does not also put a taken name in the banner', async () => {
      server.use(
        http.post(`${base}/me/tokens`, () =>
          HttpResponse.json(envelope('token_name_taken', 'name in use', { name: 'x' }), {
            status: 409,
          }),
        ),
      )
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      await create()
      await screen.findByText('You already have a key with that name.')
      expect(screen.queryByText('name in use')).not.toBeInTheDocument()
    })

    /**
     * Mutations: `errors.size === 0` -> `true` -> a validation failure is in the banner as well;
     * `fieldError(errors, 'name')` -> `fieldError(errors, '')` -> it is on no field.
     */
    it('puts a validation failure on its field and nowhere else', async () => {
      server.use(
        http.post(`${base}/me/tokens`, () =>
          HttpResponse.json(
            envelope('validation_failed', 'invalid body', [
              { field: 'name', message: 'must be at most 64 characters' },
            ]),
            { status: 422 },
          ),
        ),
      )
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      await create()
      await waitForDescription(/must be at most 64 characters/)
      expect(screen.queryByText('invalid body')).not.toBeInTheDocument()
    })

    /** Mutation: drop `e.preventDefault()` -> the browser submits the form and leaves the page. */
    it('keeps the submit in the page', async () => {
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      const form = (await screen.findByLabelText(/^name$/i)).closest('form')
      expect(form).not.toBeNull()
      // `dispatchEvent` answers false when a listener called `preventDefault`.
      expect(fireEvent.submit(form as HTMLFormElement)).toBe(false)
    })

    /** Mutations: any option's `{ value, label }` -> `{}`, or its value -> `''`. */
    it('offers the four expiries, by the number of days', async () => {
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      const select = await screen.findByLabelText(/^expires$/i)
      const options = within(select).getAllByRole('option') as HTMLOptionElement[]
      expect(options.map((o) => [o.value, o.textContent])).toEqual([
        ['never', 'Never'],
        ['30', 'In 30 days'],
        ['90', 'In 90 days'],
        ['365', 'In a year'],
      ])
    })

    /**
     * Mutations: either toast callback -> `() => undefined`, or the failure's `'error'` -> `''`
     * (the toast then reads as a success).
     */
    it('says whether the copy worked', async () => {
      let ok = true
      Object.defineProperty(navigator, 'clipboard', {
        value: { writeText: () => (ok ? Promise.resolve() : Promise.reject(new Error('denied'))) },
        configurable: true,
      })
      await renderWithRouter(<CreateTokenDialog open onClose={vi.fn()} />)
      await create()
      await screen.findByText(SECRET)
      // The secret wraps rather than running out of the dialog.
      expect(screen.getByText(SECRET)).toHaveStyle({ overflowWrap: 'anywhere' })

      await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
      expect(await screen.findByText('Key copied.')).toBeInTheDocument()

      ok = false
      await userEvent.click(screen.getByRole('button', { name: 'Copy' }))
      const failed = await screen.findByText('Could not copy. Select the key and copy it by hand.')
      expect(failed.closest('.toast')).toHaveAttribute('data-tone', 'error')
    })

    /**
     * Mutation: `findAll({ mutationKey: CREATE_TOKEN_MUTATION })` -> `findAll({})` -> closing the
     * dialog throws away every other mutation in the app as well.
     */
    it('forgets only its own mutation', async () => {
      const qc = makeQueryClient()
      const other = qc.getMutationCache().build(qc, { mutationKey: ['someone-else'] })
      await renderWithRouter(<Harness onClose={vi.fn()} />, qc)
      await create()
      await screen.findByText(SECRET)
      await userEvent.click(screen.getByRole('button', { name: 'Done' }))
      expect(qc.getMutationCache().getAll()).toEqual([other])
    })
  })
})

async function waitForDescription(text: RegExp): Promise<void> {
  const input = await screen.findByLabelText(/^name$/i)
  await vi.waitFor(() => expect(input).toHaveAccessibleDescription(text))
}
