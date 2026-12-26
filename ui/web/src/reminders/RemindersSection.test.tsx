import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { RemindersSection, suggestedDue } from '@/reminders/RemindersSection'

import { maintenanceTask, reminderSettings, TASK_ID } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const INV = '22222222-2222-7222-8222-222222222222'
const ID = '11111111-1111-7111-8111-111111111111'
const TODAY = '2026-12-25'

function withTasks(tasks = [maintenanceTask()]) {
  server.use(
    http.get(`${base}/inventories/:inv/items/:id/maintenance`, () => HttpResponse.json({ tasks })),
  )
}

describe('RemindersSection', () => {
  /** Mutation: drop the `Math.min(day, last)` clamp -> Jan 31 + 1 month reads Mar 3. */
  it('suggests the first due date one interval out, by the calendar', () => {
    expect(suggestedDue('2027-01-31', 1, 'month')).toBe('2027-02-28')
    expect(suggestedDue('2026-12-25', 6, 'month')).toBe('2027-06-25')
    expect(suggestedDue('2026-12-25', 2, 'week')).toBe('2027-01-08')
    expect(suggestedDue('2026-12-25', 1, 'year')).toBe('2027-12-25')
  })

  it('lists tasks with their interval and due date, and marks one done', async () => {
    withTasks([maintenanceTask({ next_due: TODAY })])
    let done = false
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/maintenance/:task/done`, ({ params }) => {
        done = params['task'] === TASK_ID
        return HttpResponse.json(maintenanceTask({ last_done: TODAY, next_due: '2027-06-25' }))
      }),
    )
    const user = userEvent.setup()
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil={null} canWrite today={TODAY} />,
    )
    expect(await screen.findByText('Replace filter')).toBeInTheDocument()
    expect(screen.getByText(/Every 6 months · Due today/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Done: Replace filter' }))
    await waitFor(() => expect(done).toBe(true))
  })

  /** Mutation: render the write buttons regardless of `canWrite` -> a viewer sees Done. */
  it('gives a viewer the list and no controls', async () => {
    withTasks()
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil={null} canWrite={false} today={TODAY} />,
    )
    expect(await screen.findByText('Replace filter')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Done/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add maintenance' })).not.toBeInTheDocument()
  })

  it('adds a task with the suggested date', async () => {
    let sent: unknown = null
    server.use(
      http.post(`${base}/inventories/:inv/items/:id/maintenance`, async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(maintenanceTask(), { status: 201 })
      }),
    )
    const user = userEvent.setup()
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil={null} canWrite today={TODAY} />,
    )
    await user.click(await screen.findByRole('button', { name: 'Add maintenance' }))
    await user.type(screen.getByLabelText('Task'), 'Descale')
    await user.click(screen.getByRole('button', { name: 'Save task' }))
    await waitFor(() => expect(sent).not.toBeNull())
    expect(sent).toEqual({ title: 'Descale', every: 6, unit: 'month', next_due: '2027-06-25' })
  })

  it('says when the warranty reminder goes', async () => {
    server.use(
      http.get(`${base}/me/reminders`, () =>
        HttpResponse.json(
          reminderSettings({
            available_channels: ['ntfy'],
            warranty: true,
            ntfy_server: 'https://ntfy.sh',
            ntfy_topic: 't',
          }),
        ),
      ),
    )
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil="2027-06-30" canWrite today={TODAY} />,
    )
    expect(await screen.findByTestId('warranty-reminder')).toHaveTextContent(
      /You will be reminded on .*30 days before the warranty ends/,
    )
  })
})
