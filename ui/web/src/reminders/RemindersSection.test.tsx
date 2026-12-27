import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { dayLabel } from '@/reminders/copy'
import { RemindersSection, suggestedDue } from '@/reminders/RemindersSection'
import { formatDay } from '@/routes/receipts/warranty'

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

  /**
   * Mutation: drop the `nextDue` recompute in `changeInterval` -> "every 3 months" still saves
   * the default six months out (2027-06-25), the staging defect.
   */
  it('moves the new task\'s next due date with the interval until it is set by hand', async () => {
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
    const due = screen.getByLabelText('Next due')
    await user.type(screen.getByLabelText('Task'), 'Descale')
    await user.clear(screen.getByLabelText('Every'))
    await user.type(screen.getByLabelText('Every'), '3')
    expect(due).toHaveValue('2027-03-25')
    await user.selectOptions(screen.getByLabelText('Unit'), 'week')
    expect(due).toHaveValue('2027-01-15')
    await user.click(screen.getByRole('button', { name: 'Save task' }))
    await waitFor(() => expect(sent).not.toBeNull())
    expect(sent).toEqual({ title: 'Descale', every: 3, unit: 'week', next_due: '2027-01-15' })
  })

  /** Mutation: never set `dueSetByHand` -> changing the interval overwrites the typed date. */
  it('keeps a next due date the user set by hand, on a new task and on an edit', async () => {
    withTasks()
    const user = userEvent.setup()
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil={null} canWrite today={TODAY} />,
    )
    await user.click(await screen.findByRole('button', { name: 'Add maintenance' }))
    const form = screen.getByRole('form', { name: 'New maintenance task' })
    const due = within(form).getByLabelText('Next due')
    fireEvent.change(due, { target: { value: '2027-02-01' } })
    await user.selectOptions(within(form).getByLabelText('Unit'), 'year')
    expect(due).toHaveValue('2027-02-01')
    await user.click(within(form).getByRole('button', { name: 'Cancel' }))

    await user.click(screen.getByRole('button', { name: 'Edit Replace filter' }))
    const edit = screen.getByRole('form', { name: 'Edit Replace filter' })
    await user.selectOptions(within(edit).getByLabelText('Unit'), 'week')
    expect(within(edit).getByLabelText('Next due')).toHaveValue('2027-06-25')
  })

  /**
   * Mutation: restore `dayLabel`'s own `Intl.DateTimeFormat` -> the card reads "Jun 25, 2027"
   * beside the Purchase section's "25 Jun 2027", and keeps a year the page drops.
   */
  it('prints dates the way the rest of the item page does', async () => {
    // A date in the clock's own year: the shared formatter drops the year there and `Intl`
    // never does, so the two differ in every locale.
    const lastDone = `${new Date().getFullYear()}-06-15`
    withTasks([maintenanceTask({ last_done: lastDone })])
    await renderWithRouter(
      <RemindersSection inv={INV} id={ID} warrantyUntil={null} canWrite today={TODAY} />,
    )
    expect(await screen.findByText('Replace filter')).toBeInTheDocument()
    expect(dayLabel('2027-06-25')).toBe(formatDay('2027-06-25'))
    expect(
      screen.getByText(
        `Every 6 months · Due ${formatDay('2027-06-25')} · last done ${formatDay(lastDone)}`,
      ),
    ).toBeInTheDocument()
  })
})
