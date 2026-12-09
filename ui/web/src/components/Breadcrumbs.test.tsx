import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { inventory } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

import { Breadcrumbs } from './Breadcrumbs'

const path = [
  { id: '11111111-1111-7111-8111-111111111111', name: 'Basement' },
  { id: '22222222-2222-7222-8222-222222222222', name: 'Shelf 1' },
  { id: '33333333-3333-7333-8333-333333333333', name: 'Christmas decorations' },
]

describe('Breadcrumbs', () => {
  /**
   * Review r1, P3: at 390px the trail wrapped and its second line began with "/". The separator
   * now ENDS each crumb but the last, so a wrapped line starts with a name.
   * Mutation: render the separator before the crumb again -> a crumb's text starts with "/".
   */
  it('never starts a crumb with a separator, and ends every crumb but the last with one', async () => {
    await renderWithRouter(
      <Breadcrumbs inv={inventory.id} path={path} currentName="Glass baubles" rootName="Home" />,
    )
    const crumbs = within(screen.getByRole('navigation', { name: 'Breadcrumb' })).getAllByRole(
      'listitem',
    )
    expect(crumbs.map((c) => c.textContent)).toEqual([
      'Home/',
      'Basement/',
      'Shelf 1/',
      'Christmas decorations/',
      'Glass baubles',
    ])
  })

  it('puts no separator after the last crumb when there is no current name', async () => {
    await renderWithRouter(<Breadcrumbs inv={inventory.id} path={path.slice(0, 1)} />)
    const crumbs = within(screen.getByRole('navigation', { name: 'Breadcrumb' })).getAllByRole(
      'listitem',
    )
    expect(crumbs.map((c) => c.textContent)).toEqual(['Top level/', 'Basement'])
  })
})
