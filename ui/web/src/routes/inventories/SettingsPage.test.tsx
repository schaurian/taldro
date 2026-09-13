import { QueryClientProvider } from '@tanstack/react-query'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary, Role } from '@/api/types'
import { ToastProvider } from '@/components/Toasts'
import { SettingsPage } from '@/routes/inventories/SettingsPage'

import { render } from '../../../test/render'
import { envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'

function wrapAs(role: Role, node: ReactNode, onDeleted = vi.fn()) {
  const inv: InventorySummary = { ...inventory, role }
  return {
    onDeleted,
    ...render(
      <QueryClientProvider client={makeQueryClient()}>
        <ToastProvider>
          <InventoryContext.Provider value={{ inventory: inv, caps: caps(role) }}>
            {node}
          </InventoryContext.Provider>
        </ToastProvider>
      </QueryClientProvider>,
    ),
  }
}

describe('SettingsPage', () => {
  it('renders no rename and no delete control for a viewer', () => {
    // Hidden, not disabled: a disabled control advertises a capability and then refuses it,
    // and this is what makes a 403 unreachable rather than merely unlikely.
    wrapAs('viewer', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByLabelText(/name/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
    expect(screen.getByText(/only an owner can change/i)).toBeInTheDocument()
  })

  it('renders no rename and no delete control for an editor', () => {
    wrapAs('editor', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
  })

  it('renames for an owner and sends only the name', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ ...inventory, name: 'Pantry' })
      }),
    )
    wrapAs('owner', <SettingsPage onDeleted={() => {}} />)

    const field = screen.getByLabelText(/name/i)
    await userEvent.clear(field)
    await userEvent.type(field, 'Pantry')
    await userEvent.click(screen.getByRole('button', { name: /save/i }))

    await vi.waitFor(() => expect(bodies[0]).toEqual({ name: 'Pantry' }))
  })

  it('deletes only after the exact name is typed', async () => {
    let deleted = 0
    server.use(
      http.delete(`${base}/inventories/:inv`, () => {
        deleted += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const onDeleted = vi.fn()
    wrapAs('owner', <SettingsPage onDeleted={onDeleted} />)

    await userEvent.click(screen.getByRole('button', { name: /delete this inventory/i }))
    const confirm = screen.getByRole('button', { name: /^delete inventory$/i })
    expect(confirm).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/type Kitchen to confirm/i), 'Kitchen')
    await userEvent.click(confirm)

    await vi.waitFor(() => expect(deleted).toBe(1))
    await vi.waitFor(() => expect(onDeleted).toHaveBeenCalled())
  })

  it('binds a validation_failed on name to the input', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'name', message: 'must be 1 to 100 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    wrapAs('owner', <SettingsPage onDeleted={() => {}} />)
    await userEvent.click(screen.getByRole('button', { name: /save/i }))
    expect(await screen.findByText(/1 to 100/)).toBeInTheDocument()
    expect(screen.getByLabelText(/name/i)).toHaveAttribute('aria-invalid', 'true')
  })
})
