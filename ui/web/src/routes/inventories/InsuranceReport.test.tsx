import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { Role } from '@/api/types'
import { OverviewPage } from '@/routes/inventories/OverviewPage'
import { reportUrl } from '@/routes/inventories/InsuranceReport'

import { inventory } from '../../../test/fixtures'
import { renderWithRouter } from '../../../test/renderWithRouter'

async function mountAs(role: Role) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
      <OverviewPage />
    </InventoryContext.Provider>,
  )
}

describe('insurance report', () => {
  /** Mutation: drop the `box` branch in `reportUrl` -> the second assertion fails. */
  it('builds the API URL for the inventory and for one box', () => {
    expect(reportUrl('inv-1', 'pdf')).toBe('/api/v1/inventories/inv-1/report?format=pdf')
    expect(reportUrl('inv-1', 'csv', 'box-9')).toBe(
      '/api/v1/inventories/inv-1/report?format=csv&box=box-9',
    )
  })

  /**
   * Every role gets both downloads as plain anchors in a new tab, like the export.
   * Mutation: remove `<InsuranceReportPanel>` from the overview -> no link is found.
   */
  it.each<Role>(['viewer', 'editor', 'owner'])('offers a %s both formats', async (role) => {
    await mountAs(role)
    expect(await screen.findByRole('heading', { name: 'Insurance report' })).toBeInTheDocument()
    const pdf = screen.getByRole('link', { name: 'Insurance report as PDF' })
    expect(pdf).toHaveAttribute('href', `/api/v1/inventories/${inventory.id}/report?format=pdf`)
    expect(pdf).toHaveAttribute('target', '_blank')
    expect(pdf).toHaveAttribute('rel', expect.stringContaining('noopener'))
    expect(
      screen.getByRole('link', { name: 'Insurance report as CSV (spreadsheet)' }),
    ).toHaveAttribute('href', `/api/v1/inventories/${inventory.id}/report?format=csv`)
  })
})
