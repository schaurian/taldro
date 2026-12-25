import { act, fireEvent, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary, Role } from '@/api/types'
import { EXPORT_COOLDOWN_SECONDS, SettingsPage } from '@/routes/inventories/SettingsPage'
import { PRINTERS_TITLE } from '@/routes/printers/printCopy'

import { envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/**
 * Inside the stub router: the owner's settings link to the Printers page (#420), and a `Link`
 * needs a router to build its href.
 */
async function wrapAs(
  role: Role,
  node: ReactNode,
  onDeleted = vi.fn(),
  over: Partial<InventorySummary> = {},
) {
  const inv: InventorySummary = { ...inventory, role, ...over }
  return {
    onDeleted,
    ...(await renderWithRouter(
      <InventoryContext.Provider value={{ inventory: inv, caps: caps(role) }}>
        {node}
      </InventoryContext.Provider>,
    )),
  }
}

/**
 * The summary with the three numbering keys missing. They are `required: false` in the document
 * for fixture reasons and the API always sends them, so this is a gap to survive rather than a
 * state to render -- `delete` rather than a rest destructure, because the keys are optional and
 * the alternative leaves three bindings nothing reads.
 */
function withoutNumbering(inv: InventorySummary): InventorySummary {
  const copy = { ...inv }
  delete copy.numbering
  delete copy.next_number
  delete copy.reuse_numbers
  return copy
}

describe('SettingsPage', () => {
  it('renders no rename and no delete control for a viewer', async () => {
    // Hidden, not disabled: a disabled control advertises a capability and then refuses it,
    // and this is what makes a 403 unreachable rather than merely unlikely.
    await wrapAs('viewer', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByLabelText(/name/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
    expect(screen.getByText(/only an owner can change/i)).toBeInTheDocument()
  })

  it('renders no rename and no delete control for an editor', async () => {
    await wrapAs('editor', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
  })

  // --- export: any member, not just an owner ---

  it('offers every member the export, with the URL the API serves it from', async () => {
    await wrapAs('viewer', <SettingsPage onDeleted={() => {}} />)
    const link = screen.getByRole('link', { name: /export inventory/i })
    // A plain link: the proxy turns the session cookie into the bearer, so nothing here handles a
    // token, builds a blob or reads a body. `URL.createObjectURL` is banned by an ESLint rule and
    // by the CSP, and this is the feature that would otherwise have reached for it.
    expect(link).toHaveAttribute('href', `/api/v1/inventories/${inventory.id}/export`)
    // A new tab, so that the one answer that is not a download -- the 429 during the cooldown --
    // lands somewhere other than on top of the page you were using.
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', expect.stringContaining('noopener'))
    expect(
      screen.getByText(
        'Everything in this inventory as one zip file: items, photos, numbers, trash.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * Web audit 2026-12-25, #8: a second export inside the API's minute opened a tab of raw JSON.
   * The link now counts the minute down on the same element (so focus stays), refuses a click
   * while it does, and comes back after it. Mutation: drop `startCooldown()` from the click ->
   * the label never changes. Mutation: drop the `preventDefault` while cooling -> the second
   * click is not cancelled.
   */
  it('counts the export cooldown down on the link and refuses a click inside it', async () => {
    window.localStorage.clear()
    vi.useFakeTimers()
    try {
      await wrapAs('viewer', <SettingsPage onDeleted={() => {}} />)
      const link = screen.getByRole('link', { name: /export inventory/i })
      link.focus()
      fireEvent.click(link)
      expect(link).toHaveTextContent(`Try again in ${EXPORT_COOLDOWN_SECONDS} s`)
      expect(link).toHaveAttribute('aria-disabled', 'true')
      expect(link).toHaveFocus()
      expect(fireEvent.click(link)).toBe(false)
      await act(async () => {
        vi.advanceTimersByTime(30_000)
      })
      expect(link).toHaveTextContent('Try again in 30 s')
      await act(async () => {
        vi.advanceTimersByTime(30_000)
      })
      expect(link).toHaveTextContent('Export inventory')
      expect(link).not.toHaveAttribute('aria-disabled')
    } finally {
      vi.useRealTimers()
      window.localStorage.clear()
    }
  })

  it('offers an owner the same export', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)
    expect(screen.getByRole('link', { name: /export inventory/i })).toHaveAttribute(
      'href',
      `/api/v1/inventories/${inventory.id}/export`,
    )
  })

  it('renames for an owner and sends only the name', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ ...inventory, name: 'Pantry' })
      }),
    )
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)

    const field = screen.getByLabelText(/name/i)
    await userEvent.clear(field)
    await userEvent.type(field, 'Pantry')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))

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
    await wrapAs('owner', <SettingsPage onDeleted={onDeleted} />)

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
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)
    await userEvent.type(screen.getByLabelText(/name/i), '!')
    await userEvent.click(screen.getByRole('button', { name: 'Save name' }))
    expect(await screen.findByText(/1 to 100/)).toBeInTheDocument()
    expect(screen.getByLabelText(/name/i)).toHaveAttribute('aria-invalid', 'true')
  })

  // --- numbering: the three settings the owner asked for, and nobody else may see ---

  it('shows an editor no numbering block at all', async () => {
    // The same gate as the rename and the delete: the whole screen is owner work, and a control
    // that is not offered is a 403 that cannot happen.
    await wrapAs('editor', <SettingsPage onDeleted={() => {}} />)
    expect(screen.queryByLabelText(/next number/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/number new items/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /save numbering/i })).not.toBeInTheDocument()
  })

  it('renders the counter as the number it will hand out', async () => {
    // 42 is the integer the API stores and `000-042` is what goes on the label. The screen says
    // both, because a plain 42 in a box is not a number anybody can match against a box.
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)
    expect(screen.getByLabelText('Next number')).toHaveValue(42)
    expect(screen.getByText('Next: 000-042')).toBeInTheDocument()
  })

  it('says so rather than rendering a number when the counter has run out', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />, vi.fn(), { next_number: 1000000 })
    expect(screen.getByText('Every number up to 999-999 is used.')).toBeInTheDocument()
  })

  it('posts the three numbering settings, with the name the API requires alongside', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(inventory)
      }),
    )
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)

    await userEvent.click(screen.getByLabelText(/number new items automatically/i))
    const next = screen.getByLabelText('Next number')
    await userEvent.clear(next)
    await userEvent.type(next, '7')
    await userEvent.click(screen.getByLabelText(/numbers of deleted items stay taken/i))
    await userEvent.click(screen.getByRole('button', { name: /save numbering/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    // `name` is required on every PATCH, numbering-only ones included -- and it is the name the
    // server already has, not the rename form's draft, which is a different form with its own
    // Save. The stay-taken switch is the NEGATION of `reuse_numbers`: turning it off reuses.
    expect(bodies[0]).toEqual({
      name: 'Kitchen',
      numbering: 'off',
      next_number: 7,
      reuse_numbers: true,
    })
  })

  /**
   * Receipts (#377, D7): the default warranty, owners only, sent with the name the API requires
   * and nothing else -- the numbering it leaves out is kept by the server (`coalesce`).
   * Mutation: send `Number(months) * 12` -> the body assertion fails.
   */
  it('sends the default warranty, and shows the stored one', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(inventory)
      }),
    )
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />, vi.fn(), {
      default_warranty_months: 24,
    })
    const select = screen.getByLabelText('Default warranty')
    expect(select).toHaveValue('24')
    await userEvent.selectOptions(select, '36')
    await userEvent.click(screen.getByRole('button', { name: 'Save default warranty' }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Kitchen', default_warranty_months: 36 })
    expect(screen.getByRole('option', { name: 'None' })).toBeTruthy()
  })

  it('defaults the three to what the API defaults them to when the summary omits them', async () => {
    // The three are `required: false` in the document for fixture reasons and the API always
    // sends them, so a missing one is a gap: it falls back to the API's own default -- `auto`, 0
    // and `false` -- rather than painting a blank box or a switch that disagrees with the
    // inventory. Reading `undefined` as "off" and "reuse" would turn numbering off on the first
    // save of an inventory nobody had ever changed the setting on.
    const silent = withoutNumbering(inventory)
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(inventory)
      }),
    )
    await renderWithRouter(
      <InventoryContext.Provider value={{ inventory: silent, caps: caps('owner') }}>
        <SettingsPage onDeleted={() => {}} />
      </InventoryContext.Provider>,
    )

    expect(screen.getByLabelText(/number new items automatically/i)).toBeChecked()
    expect(screen.getByLabelText(/numbers of deleted items stay taken/i)).toBeChecked()
    expect(screen.getByLabelText('Next number')).toHaveValue(0)
    // Save waits for a change; the counter is the one changed, the other two go as defaulted.
    await userEvent.type(screen.getByLabelText('Next number'), '5')
    await userEvent.click(screen.getByRole('button', { name: /save numbering/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({
      name: 'Kitchen',
      numbering: 'auto',
      next_number: 5,
      reuse_numbers: false,
    })
  })

  it('refuses to save a counter outside 0 to 1000000, and sends nothing', async () => {
    const bodies: unknown[] = []
    server.use(
      http.patch(`${base}/inventories/:inv`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(inventory)
      }),
    )
    await wrapAs('owner', <SettingsPage onDeleted={() => {}} />)

    const next = screen.getByLabelText('Next number')
    await userEvent.clear(next)
    await userEvent.type(next, '9999999')

    expect(screen.getByRole('button', { name: /save numbering/i })).toBeDisabled()
    expect(screen.getByLabelText('Next number')).toHaveAttribute('aria-invalid', 'true')
    // The keyboard cannot reach what the button cannot: HTML cancels implicit submission when
    // the form's default button is disabled.
    await userEvent.type(next, '{enter}')
    expect(bodies).toEqual([])
  })
})

/** Rows S1, S2, S5, S7 and S8 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android Settings screen', () => {
  it('says what you may do here rather than printing the enum (row S1)', async () => {
    await wrapAs('editor', <SettingsPage onDeleted={vi.fn()} />)
    expect(await screen.findByText('You can edit')).toBeInTheDocument()
    expect(screen.queryByText(/You are editor here/)).not.toBeInTheDocument()
  })

  it('says as much to a viewer (row S1)', async () => {
    await wrapAs('viewer', <SettingsPage onDeleted={vi.fn()} />)
    expect(await screen.findByText('You can view')).toBeInTheDocument()
  })

  it('labels the rename field and its button the way the app does (row S2)', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />)
    expect(await screen.findByLabelText('Inventory name')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save name' })).toBeInTheDocument()
  })

  it('names the number the counter will hand out next (row S5)', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />)
    expect(await screen.findByText('Next: 000-042')).toBeInTheDocument()
  })

  it('heads the destructive block with what it costs (rows S7, S8)', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />)
    expect(await screen.findByText('Delete this inventory')).toBeInTheDocument()
    expect(screen.queryByText('Danger zone')).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Delete this inventory and everything in it' }),
    ).toBeInTheDocument()
  })
})

/**
 * Review r1, #19/#20: every Save stood ready before anything was edited, and the apps grey theirs
 * out. Each is enabled by a change to its own form, and disabled again when the change is undone.
 * Mutation: drop `|| !nameChanged` (or `!numberingChanged`, `!warrantyChanged`) -> the matching
 * `toBeDisabled` on the untouched form fails.
 */
describe('saving only what changed', () => {
  it('keeps each Save disabled until its own form changes', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />, vi.fn(), {
      default_warranty_months: 24,
    })
    const saveName = screen.getByRole('button', { name: 'Save name' })
    const saveNumbering = screen.getByRole('button', { name: /save numbering/i })
    const saveWarranty = screen.getByRole('button', { name: 'Save default warranty' })
    expect(saveName).toBeDisabled()
    expect(saveNumbering).toBeDisabled()
    expect(saveWarranty).toBeDisabled()

    await userEvent.type(screen.getByLabelText('Inventory name'), 's')
    expect(saveName).toBeEnabled()
    expect(saveNumbering).toBeDisabled()
    await userEvent.type(screen.getByLabelText('Inventory name'), '{backspace}')
    expect(saveName).toBeDisabled()

    await userEvent.click(screen.getByLabelText(/numbers of deleted items stay taken/i))
    expect(saveNumbering).toBeEnabled()

    await userEvent.selectOptions(screen.getByLabelText('Default warranty'), '36')
    expect(saveWarranty).toBeEnabled()
  })

  /** Mutation: `termLabel = purchaseMonths` -> the option reads "36 months". */
  it('offers the default warranty in years', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />)
    expect(screen.getByRole('option', { name: '3 years' })).toHaveValue('36')
    expect(screen.queryByRole('option', { name: '120 months' })).toBeNull()
  })

  it('is called Inventory settings, whatever the inventory is called', async () => {
    await wrapAs('owner', <SettingsPage onDeleted={vi.fn()} />)
    expect(
      screen.getByRole('heading', { level: 1, name: 'Inventory settings' }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: PRINTERS_TITLE })).toBeNull()
  })
})
