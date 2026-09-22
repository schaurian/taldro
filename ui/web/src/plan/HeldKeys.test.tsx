import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { HeldKeys } from '@/plan/HeldKeys'
import { KEY_ALREADY_REMOVED, KEY_REMOVED, REMOVE_FAILED, heldLine } from '@/plan/copy'

import { HOME_KEY_ID, envelope, heldPlan } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const TEAMS = heldPlan()
const HOME = heldPlan({ key_id: HOME_KEY_ID, plan: 'home', licensee: 'The Schauers' })

function recordDeletes(status = 204, body: ReturnType<typeof envelope> | null = null): string[] {
  const urls: string[] = []
  server.use(
    http.delete(`${base}/me/plan`, ({ request }) => {
      urls.push(request.url)
      return status === 204
        ? new HttpResponse(null, { status: 204 })
        : HttpResponse.json(body, { status })
    }),
  )
  return urls
}

describe('HeldKeys', () => {
  it('lists every key the account holds, with its term and its state', async () => {
    const lapsedHome = { ...HOME, status: 'lapsed' as const }
    await renderWithRouter(<HeldKeys held={[TEAMS, lapsedHome]} />)
    const list = screen.getByRole('list', { name: 'Your plan keys' })
    expect(within(list).getAllByRole('listitem')).toHaveLength(2)
    expect(within(list).getByText(heldLine(TEAMS))).toBeInTheDocument()
    expect(within(list).getByText(heldLine(lapsedHome))).toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MB3.** Removing a key is behind a confirmation, and the confirmation
   * says the one thing that makes it safe: the plan can be pasted back. Nothing is sent until
   * the reader confirms, and what is sent names the key they chose.
   * Mutation: `onClick={() => release.mutate(h.key_id)}` on **Remove key…** -> no dialog opens
   * and `await screen.findByRole('dialog')` rejects. Nothing else opens it: `target` is set by
   * that one handler.
   */
  it('removes a key only after a confirmation that says it can be pasted back', async () => {
    const deletes = recordDeletes()
    await renderWithRouter(<HeldKeys held={[TEAMS, HOME]} />)

    await userEvent.click(
      screen.getByRole('button', { name: 'Remove the Home key for The Schauers' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('Remove this plan key?')).toBeInTheDocument()
    expect(dialog).toHaveTextContent('paste the same key again at any time')
    expect(deletes).toHaveLength(0)

    await userEvent.click(within(dialog).getByRole('button', { name: 'Remove key' }))
    await waitFor(() => expect(deletes).toHaveLength(1))
    expect(new URL(deletes[0]!).searchParams.get('key_id')).toBe(HOME_KEY_ID)
    expect(await screen.findByText(KEY_REMOVED)).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  })

  /**
   * Released from another device already: the reader's intent is true, so the dialog closes
   * and says so, rather than showing a failure about a key that is gone.
   * Mutation: treat 404 like any failure -> the toast is never shown and the dialog stays open.
   */
  it('says a key someone already removed is gone, and closes', async () => {
    recordDeletes(404, envelope('not_found', 'no such key', { resource: 'plan key' }))
    await renderWithRouter(<HeldKeys held={[TEAMS]} />)
    await userEvent.click(
      screen.getByRole('button', { name: 'Remove the Teams key for Acme GmbH' }),
    )
    await userEvent.click(
      within(await screen.findByRole('dialog')).getByRole('button', { name: 'Remove key' }),
    )
    expect(await screen.findByText(KEY_ALREADY_REMOVED)).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  })

  it('keeps the dialog open with a sentence when the removal fails', async () => {
    recordDeletes(500, envelope('internal', 'boom'))
    await renderWithRouter(<HeldKeys held={[TEAMS]} />)
    await userEvent.click(
      screen.getByRole('button', { name: 'Remove the Teams key for Acme GmbH' }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Remove key' }))
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(REMOVE_FAILED)
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })
})
