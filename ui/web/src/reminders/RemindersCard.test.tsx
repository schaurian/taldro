import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { RemindersCard, testSummary } from '@/reminders/RemindersCard'

import { reminderSettings } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const ALL = ['email', 'ntfy', 'webhook'] as const

describe('RemindersCard', () => {
  /** Mutation: drop the `available_channels.length === 0` early return -> the heading shows. */
  it('draws nothing on a server that offers no channel', async () => {
    await renderWithRouter(<RemindersCard />)
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByRole('heading', { name: 'Reminders' })).not.toBeInTheDocument()
  })

  it('shows only the channels the server offers', async () => {
    server.use(
      http.get(`${base}/me/reminders`, () =>
        HttpResponse.json(reminderSettings({ available_channels: ['ntfy'] })),
      ),
    )
    await renderWithRouter(<RemindersCard />)
    expect(await screen.findByRole('heading', { name: 'Reminders' })).toBeInTheDocument()
    expect(screen.getByLabelText('ntfy server')).toBeInTheDocument()
    expect(screen.queryByLabelText(/Email, to your confirmed address/)).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Webhook URL')).not.toBeInTheDocument()
  })

  /**
   * What is saved is what was typed, blanks as null.
   * Mutation: send `ntfy_server` as the raw string -> the body carries "" instead of null.
   */
  it('saves the whole setting, blanks as null', async () => {
    let sent: unknown = null
    server.use(
      http.get(`${base}/me/reminders`, () =>
        HttpResponse.json(reminderSettings({ available_channels: [...ALL] })),
      ),
      http.put(`${base}/me/reminders`, async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(reminderSettings({ available_channels: [...ALL], warranty: true }))
      }),
    )
    const user = userEvent.setup()
    await renderWithRouter(<RemindersCard />)
    await user.click(await screen.findByRole('switch', { name: 'Before a warranty ends' }))
    await user.type(screen.getByLabelText('Webhook URL'), 'https://example.com/hook')
    await user.click(screen.getByRole('button', { name: 'Save reminders' }))
    await waitFor(() => expect(sent).not.toBeNull())
    expect(sent).toEqual({
      warranty: true,
      warranty_days: 30,
      maintenance: false,
      email: false,
      ntfy_server: null,
      ntfy_topic: null,
      webhook_url: 'https://example.com/hook',
    })
  })

  it('reports a test send per channel', async () => {
    server.use(
      http.get(`${base}/me/reminders`, () =>
        HttpResponse.json(reminderSettings({ available_channels: [...ALL] })),
      ),
      http.post(`${base}/me/reminders/test`, () =>
        HttpResponse.json({ ntfy: { delivered: true }, webhook: { delivered: false } }),
      ),
    )
    const user = userEvent.setup()
    await renderWithRouter(<RemindersCard />)
    await user.click(await screen.findByRole('button', { name: 'Send a test' }))
    expect(await screen.findByRole('status')).toHaveTextContent(
      'ntfy: delivered · Webhook: failed',
    )
  })

  it('says so when nothing is set up', () => {
    expect(testSummary({})).toBe('No channel is set up yet.')
    expect(testSummary({ email: { delivered: true } })).toBe('Email: delivered')
  })
})
