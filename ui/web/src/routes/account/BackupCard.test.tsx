import { screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import type { BackupStatus } from '@/api/types'

import { base } from '../../../test/handlers'
import { render } from '../../../test/render'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import { BackupCard, BackupLine } from './BackupCard'

const NOW = new Date('2026-12-25T12:00:00Z')

function status(over: Partial<BackupStatus> = {}): BackupStatus {
  return {
    state: 'ok',
    interval_seconds: 86_400,
    keep: 7,
    last_attempt_at: '2026-12-25T09:00:00Z',
    last_success_at: '2026-12-25T09:00:00Z',
    inventories: 2,
    last_error: null,
    last_error_at: null,
    ...over,
  }
}

/** Scheduled backups spec, B7: one line, warning style only when the server says so. */
describe('BackupLine', () => {
  /**
   * MUST-RUN mutation (W1): render `ok` in the warning branch (or drop the `stale` case's
   * `data-warning`) -> one of the two `data-warning` assertions fails.
   */
  it('reads quietly when the last backup is recent and warns when it is stale', () => {
    const ok = render(<BackupLine status={status()} now={NOW} />)
    const quiet = screen.getByText(/Last backup: 3 hours ago/)
    expect(quiet).not.toHaveAttribute('data-warning')
    ok.unmount()

    render(
      <BackupLine
        status={status({ state: 'stale', last_success_at: '2026-12-21T09:00:00Z' })}
        now={NOW}
      />,
    )
    const warning = screen.getByRole('status')
    expect(warning).toHaveAttribute('data-warning', 'true')
    expect(warning).toHaveTextContent('Backups have stopped running')
  })

  /** Mutation: drop `status.last_error` from the failing line -> the error text is missing. */
  it('says why the last backup failed, in warning style', () => {
    render(
      <BackupLine
        status={status({ state: 'failing', last_error: 'No space left on device' })}
        now={NOW}
      />,
    )
    const warning = screen.getByRole('status')
    expect(warning).toHaveAttribute('data-warning', 'true')
    expect(warning).toHaveTextContent('No space left on device')
    expect(warning).toHaveTextContent('Last success: 3 hours ago')
  })
})

describe('BackupCard', () => {
  /** Mutation: render the card while loading or on an error -> the heading shows for a member. */
  it('is absent for a member, whom the server answers 403', async () => {
    await renderWithRouter(<BackupCard />)
    // The default handler answers 403; wait for the request to settle before looking.
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.queryByRole('heading', { name: 'Backups' })).not.toBeInTheDocument()
  })

  /** Mutation: drop the `state === 'off'` check -> the heading shows on an instance without backups. */
  it('is absent when scheduled backups are off on the server', async () => {
    server.use(
      http.get(`${base}/server/backup`, () =>
        HttpResponse.json(
          status({
            state: 'off',
            interval_seconds: null,
            keep: null,
            last_attempt_at: null,
            last_success_at: null,
            inventories: null,
          }),
        ),
      ),
    )
    let seen = false
    server.events.on('response:mocked', ({ request }) => {
      if (request.url.endsWith('/server/backup')) seen = true
    })
    await renderWithRouter(<BackupCard />)
    await waitFor(() => expect(seen).toBe(true))
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.queryByRole('heading', { name: 'Backups' })).not.toBeInTheDocument()
    server.events.removeAllListeners()
  })

  it('shows the operator the line', async () => {
    server.use(http.get(`${base}/server/backup`, () => HttpResponse.json(status())))
    await renderWithRouter(<BackupCard />)
    expect(await screen.findByRole('heading', { name: 'Backups' })).toBeInTheDocument()
    expect(screen.getByText(/Last backup:/)).toBeInTheDocument()
  })
})
