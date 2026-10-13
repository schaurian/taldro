import { Button } from '@mantine/core'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { demoServer } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

import { NOT_IN_DEMO } from './demoCopy'
import { DemoLock, DemoUnavailable } from './DemoLock'

describe('DemoLock', () => {
  it('disables and explains', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(demoServer())))
    const onClick = vi.fn()
    await renderWithRouter(
      <DemoLock>
        <Button onClick={onClick}>Create token</Button>
      </DemoLock>,
    )
    // Re-queried: once the server says "demo" the lock wraps the button, which remounts it.
    await vi.waitFor(() =>
      expect(screen.getByRole('button', { name: 'Create token' })).toBeDisabled(),
    )
    const button = screen.getByRole('button', { name: 'Create token' })
    await userEvent.hover(button.parentElement as HTMLElement)
    expect(await screen.findByText(NOT_IN_DEMO)).toBeInTheDocument()
    await userEvent.click(button)
    expect(onClick).not.toHaveBeenCalled()
  })

  it('changes nothing off demo', async () => {
    const onClick = vi.fn()
    const { container } = await renderWithRouter(
      <DemoLock>
        <Button onClick={onClick}>Create token</Button>
      </DemoLock>,
    )
    const button = screen.getByRole('button', { name: 'Create token' })
    expect(button).toBeEnabled()
    await userEvent.click(button)
    expect(onClick).toHaveBeenCalledOnce()
    expect(container.querySelector('[data-demo-lock]')).toBeNull()
  })
})

describe('DemoUnavailable', () => {
  it('says the feature is not in the demo', async () => {
    await renderWithRouter(<DemoUnavailable />)
    expect(screen.getByRole('heading', { name: NOT_IN_DEMO })).toBeInTheDocument()
  })
})
