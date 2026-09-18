import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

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

async function create(name = 'Backup script') {
  await userEvent.type(await screen.findByLabelText(/^name$/i), name)
  await userEvent.click(screen.getByRole('button', { name: 'Create token' }))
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
   * THREE mechanisms hold this up, and the test is deliberately about the observable property
   * rather than any one of them -- measured, each on its own leaves the test green: Mantine's
   * `Modal` unmounts its children when closed; `{open ? <Body /> : null}` unmounts the body
   * again, so the mutation holding the secret dies with it; and `close` calls `create.reset()`.
   * Mutation (all three, which is the single conceptual change "keep the dialog mounted so the
   * form remembers what was typed"): `keepMounted` on the `Modal`, `<Body />` unguarded, and no
   * `create.reset()` -> `expect(screen.queryByText(SECRET)).not.toBeInTheDocument()` fails after
   * reopening, finding `<code>tal_EXAMPLE_ONLY_not_a_real_token</code>` still on screen.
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

    await screen.findByText('You already have a token with that name.')
    expect(await screen.findByLabelText(/^name$/i)).toHaveAccessibleDescription(
      /already have a token with that name/,
    )
  })

  /**
   * The two 403s the API can answer here, in the reader's words rather than in a status. The
   * read-only one is the one the spec's testing section names: a read-only token may only GET and
   * HEAD, and the extractor refuses this POST before any handler runs.
   * Mutation: answer `SESSION_REQUIRED` for every forbidden -> the first arm fails on
   * `expect(await screen.findByText('This token is read-only. It can read, and nothing else.'))`.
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
      await screen.findByText('This token is read-only. It can read, and nothing else.'),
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
        'Only a signed-in browser can create a token. An API token cannot create another one.',
      ),
    ).toBeInTheDocument()
  })
})
