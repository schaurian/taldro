import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { ServerInfo } from '@/api/types'
import { PICK } from '@/routes/inventories/importCopy'
import { PURCHASE_ATTACH, RECEIPT_ENTRY } from '@/routes/receipts/receiptCopy'

import { demoServer, inventory, item, serverWithReceipts } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { mountAt } from '../../test/mountAt'
import { server } from '../../test/server'

import { NOT_IN_DEMO } from './demoCopy'

/**
 * Spec D7 in the web (plan Task 13): on a demo instance every control for an operation the API
 * refuses is disabled with the reason, and a page that is nothing but such a feature says so
 * instead of its content. Each case also proves the click sends nothing -- a greyed-out button
 * that still posts would only move the refusal from the button to an error banner.
 */

/** Every request the page makes, as `METHOD /path` without the `/api/v1` prefix. */
let sent: string[] = []
beforeEach(() => {
  sent = []
  server.events.removeAllListeners()
  server.events.on('request:start', ({ request }) => {
    sent.push(`${request.method} ${new URL(request.url).pathname.replace('/api/v1', '')}`)
  })
})

function onDemo(info: ServerInfo = demoServer()) {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(info)))
}

const inv = inventory.id

/**
 * Waits for the server's answer to reach the control, then checks it is locked, says why, and
 * swallows a click. `get` re-queries: the lock wraps the control in a new element once the server
 * has said "demo", so a node taken before that is a detached one.
 */
async function expectLocked(get: () => HTMLElement) {
  await vi.waitFor(() => expect(get().closest('[data-demo-lock]')).not.toBeNull())
  const control = get()
  expect(control.hasAttribute('disabled') || control.getAttribute('aria-disabled') === 'true').toBe(
    true,
  )
  await userEvent.hover(control.closest('[data-demo-lock]') as HTMLElement)
  // All, not one: the previous lock's tooltip can still be in the DOM, closing, when this one
  // opens -- two copies of the sentence, one of them on its way out.
  expect((await screen.findAllByText(NOT_IN_DEMO)).length).toBeGreaterThan(0)
  await userEvent.click(control)
}

function writes(): string[] {
  return sent.filter((r) => !r.startsWith('GET '))
}

describe('the demo greys out what it does not offer', () => {
  it('the account page: password and deletion', async () => {
    onDemo()
    await mountAt('/account')
    await expectLocked(() => screen.getByRole('button', { name: 'Change password' }))
    await expectLocked(() => screen.getByRole('button', { name: 'Delete my account' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes()).toEqual([])
  })

  it('the inventory list: creating and importing', async () => {
    onDemo()
    await mountAt('/inventories')
    await expectLocked(() => screen.getByRole('button', { name: 'Create' }))
    await expectLocked(() => screen.getByText(PICK).closest('label') as HTMLElement)
    expect(screen.getByLabelText(PICK)).toBeDisabled()
    expect(writes()).toEqual([])
  })

  it('the inventory settings: export and deletion', async () => {
    onDemo()
    await mountAt(`/inv/${inv}/settings`)
    await expectLocked(() => screen.getByRole('button', { name: 'Export inventory' }))
    expect(screen.queryByRole('link', { name: 'Export inventory' })).toBeNull()
    await expectLocked(() =>
      screen.getByRole('button', { name: 'Delete this inventory and everything in it' }),
    )
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes()).toEqual([])
  })

  it('the members page: roles, removal and leaving', async () => {
    onDemo()
    await mountAt(`/inv/${inv}/members`)
    await vi.waitFor(() => {
      const roles = screen.getAllByRole('combobox', { name: /^Role of / })
      expect(roles.every((r) => r.hasAttribute('disabled'))).toBe(true)
    })
    await expectLocked(() => screen.getAllByRole('button', { name: /^Remove / })[0] as HTMLElement)
    await expectLocked(() => screen.getByRole('button', { name: 'Leave this inventory' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes()).toEqual([])
  })

  it.each([
    ['tokens', '/account/tokens', 'me/tokens'],
    ['invites', `/inv/${inv}/invites`, '/invites'],
    ['printers', `/inv/${inv}/printers`, '/printers'],
    ['receipt', `/inv/${inv}/receipts/new`, '/receipts'],
  ])('the %s page says it is not in the demo and asks nothing', async (_name, href, path) => {
    onDemo()
    await mountAt(href)
    expect(await screen.findByRole('heading', { name: NOT_IN_DEMO })).toBeInTheDocument()
    expect(sent.filter((r) => r.includes(path))).toEqual([])
  })

  it('the new item page: the receipt entry, and no printer is asked for', async () => {
    onDemo({ ...serverWithReceipts(), demo: { guest_minutes: 30, ai_actions: 3 } })
    const { router } = await mountAt(`/inv/${inv}/items/new`)
    await expectLocked(() => screen.getByRole('link', { name: RECEIPT_ENTRY }))
    expect(router.state.location.pathname).toBe(`/inv/${inv}/items/new`)
    expect(sent.filter((r) => r.includes('/printers'))).toEqual([])
  })

  it('the item page: attaching a receipt', async () => {
    onDemo()
    await mountAt(`/inv/${inv}/items/${item(1).id}`)
    await expectLocked(() => screen.getByText(PURCHASE_ATTACH).closest('label') as HTMLElement)
    expect(screen.getByLabelText(PURCHASE_ATTACH)).toBeDisabled()
    expect(writes()).toEqual([])
  })

  // Task 13's item print action: the label sheet mints tags and the demo prints nothing, so the
  // print entry points are greyed out and a click goes nowhere.
  it('the item page: printing its label', async () => {
    onDemo()
    const { router } = await mountAt(`/inv/${inv}/items/${item(1).id}`)
    // On a phone the action sits behind More (web audit 2026-12-25, #12).
    await userEvent.click(await screen.findByRole('button', { name: 'More actions' }))
    await expectLocked(() => screen.getByText('Print label').closest('a, button') as HTMLElement)
    expect(router.state.location.pathname).toBe(`/inv/${inv}/items/${item(1).id}`)
    expect(writes()).toEqual([])
  })

  it('the item list: picking labels to print', async () => {
    onDemo()
    await mountAt(`/inv/${inv}/items`)
    await expectLocked(() => screen.getByRole('button', { name: 'Print labels' }))
    expect(screen.queryByRole('checkbox', { name: /^Select / })).toBeNull()
    expect(writes()).toEqual([])
  })
})

describe('off demo nothing is greyed out', () => {
  it('the item page keeps its print action', async () => {
    await mountAt(`/inv/${inv}/items/${item(1).id}`)
    await userEvent.click(await screen.findByRole('button', { name: 'More actions' }))
    const link = (await screen.findByText('Print label')).closest('a, button') as HTMLElement
    expect(link.closest('[data-demo-lock]')).toBeNull()
    expect(link.getAttribute('aria-disabled')).not.toBe('true')
  })

  it('the account page keeps its controls', async () => {
    await mountAt('/account')
    // Change password is live once something is typed (review r2); off a demo, typing is enough.
    await userEvent.type(await screen.findByLabelText(/^current password$/i), 'old-secret')
    expect(screen.getByRole('button', { name: 'Change password' })).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Delete my account' })).toBeEnabled()
    expect(document.querySelector('[data-demo-lock]')).toBeNull()
  })

  it('the settings page keeps its export link', async () => {
    await mountAt(`/inv/${inv}/settings`)
    const link = await screen.findByRole('link', { name: 'Export inventory' })
    expect(
      within(link.parentElement as HTMLElement).queryByRole('button', { name: 'Export inventory' }),
    ).toBeNull()
  })
})
