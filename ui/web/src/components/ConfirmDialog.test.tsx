import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { render } from '../../test/render'

import { ConfirmDialog } from './ConfirmDialog'

describe('ConfirmDialog', () => {
  it('keeps the confirm button disabled until the word is typed exactly', async () => {
    const onConfirm = vi.fn()
    render(
      <ConfirmDialog
        open
        title="Delete Kitchen"
        body="This cannot be undone."
        confirmWord="Kitchen"
        confirmLabel="Delete inventory"
        destructive
        onConfirm={onConfirm}
        onCancel={() => {}}
      />,
    )
    const button = screen.getByRole('button', { name: 'Delete inventory' })
    expect(button).toBeDisabled()

    const field = screen.getByLabelText(/type Kitchen to confirm/i)
    await userEvent.type(field, 'kitchen')
    expect(button).toBeDisabled()

    await userEvent.clear(field)
    await userEvent.type(field, 'Kitchen')
    expect(button).toBeEnabled()
    await userEvent.click(button)
    expect(onConfirm).toHaveBeenCalledTimes(1)
  })

  it('needs no typing when confirmWord is absent', async () => {
    const onConfirm = vi.fn()
    render(
      <ConfirmDialog
        open
        title="Sign out"
        body=""
        confirmLabel="Sign out"
        onConfirm={onConfirm}
        onCancel={() => {}}
      />,
    )
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(onConfirm).toHaveBeenCalled()
  })

  it('cancels on Escape', async () => {
    const onCancel = vi.fn()
    render(
      <ConfirmDialog
        open
        title="X"
        body=""
        confirmLabel="Go"
        onConfirm={() => {}}
        onCancel={onCancel}
      />,
    )
    await userEvent.keyboard('{Escape}')
    expect(onCancel).toHaveBeenCalled()
  })
})
