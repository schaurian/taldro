import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { renderWithRouter } from '../../test/renderWithRouter'

import { ENDED_BODY, ENDED_TITLE, REQUEST_INVITE, REQUEST_INVITE_URL, RESTART } from './demoCopy'
import { DemoEnded } from './DemoEnded'

describe('DemoEnded', () => {
  it('says the demo is over and restart goes to the landing', async () => {
    const { router } = await renderWithRouter(<DemoEnded />)
    expect(screen.getByRole('heading', { name: ENDED_TITLE })).toBeInTheDocument()
    expect(screen.getByText(ENDED_BODY)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: REQUEST_INVITE })).toHaveAttribute(
      'href',
      REQUEST_INVITE_URL,
    )

    await userEvent.click(screen.getByRole('button', { name: RESTART }))
    await vi.waitFor(() => expect(router.state.location.pathname).toBe('/signin'))
    expect(router.state.location.search).toEqual({})
  })
})
