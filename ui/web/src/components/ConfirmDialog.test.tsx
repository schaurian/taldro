import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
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

  /**
   * Web audit 2026-12-25, #4: a busy confirm stays focusable and ignores a second press, and a
   * dialog whose opener is gone closes onto the element the screen names. Mutation: put back
   * `disabled={!armed || busy} loading={busy}` -> the button is disabled. Mutation: drop the
   * `returnFocusTo` effect -> focus does not reach the target.
   */
  it('keeps a busy confirm focusable and inert, and returns focus where it is told', async () => {
    const onConfirm = vi.fn()
    const target = document.createElement('input')
    document.body.appendChild(target)
    function Harness() {
      const [open, setOpen] = useState(true)
      return (
        <ConfirmDialog
          open={open}
          title="Allow"
          body="b"
          confirmLabel="Allow"
          busy
          onConfirm={onConfirm}
          onCancel={() => setOpen(false)}
          returnFocusTo={() => target}
        />
      )
    }
    render(<Harness />)
    const busy = screen.getByRole('button', { name: 'Working…' })
    expect(busy).not.toBeDisabled()
    expect(busy).toHaveAttribute('aria-disabled', 'true')
    await userEvent.click(busy)
    expect(onConfirm).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(target).toHaveFocus())
    target.remove()
  })

  it('disarms again when it is reopened after a cancel', async () => {
    /**
     * The empty-the-trash shape, and the reason this test exists in it rather than in the
     * per-row one: `TrashPage` mounts THAT dialog conditionally, so it remounts from scratch
     * every time, while this one is mounted unconditionally with `open={emptying}` and is the
     * same component instance from one opening to the next. Nothing in this file, or in any
     * other, opened a confirmation twice -- so what keeps a word typed before a cancel from
     * arming the next opening of the app's one irreversible control was pinned by nothing.
     */
    function Host() {
      const [open, setOpen] = useState(false)
      return (
        <>
          {/* The ellipsis, as on the real screen, is what keeps this control's name distinct
              from the dialog's own confirm button. */}
          <button type="button" onClick={() => setOpen(true)}>
            Empty the trash…
          </button>
          <ConfirmDialog
            open={open}
            title="Empty the trash"
            body="This cannot be undone."
            confirmWord="empty"
            confirmLabel="Empty the trash"
            destructive
            onConfirm={() => {}}
            onCancel={() => setOpen(false)}
          />
        </>
      )
    }
    render(<Host />)
    const opener = screen.getByRole('button', { name: 'Empty the trash…' })
    const confirm = () => screen.getByRole('button', { name: /^empty the trash$/i })

    await userEvent.click(opener)
    expect(confirm()).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/type empty to confirm/i), 'empty')
    expect(confirm()).toBeEnabled()

    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

    await userEvent.click(opener)
    // Both halves, because they can break apart: a field that came back empty over a `typed`
    // that did not would leave the button armed with nothing visible arming it, which is the
    // worse of the two failures and the one a reader could never see coming.
    expect(screen.getByLabelText(/type empty to confirm/i)).toHaveValue('')
    expect(confirm()).toBeDisabled()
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

  /**
   * Spec sections 1 and 7: the scrim is the `--scrim` token, not Mantine's 60% black, and the page
   * behind is dimmed, never blurred.
   *
   * Mutation (D2): put `overlayProps={{ backgroundOpacity: 0.6, blur: 2 }}` back on the Modal ->
   * the overlay paints black at 60% with a blur filter and this fails.
   */
  it('dims the page with the scrim token and blurs nothing', () => {
    render(
      <ConfirmDialog
        open
        title="Delete Kitchen"
        body="This cannot be undone."
        confirmLabel="Delete inventory"
        onConfirm={() => {}}
        onCancel={() => {}}
      />,
    )
    const overlay = document.querySelector<HTMLElement>('.mantine-Modal-overlay')
    expect(overlay).not.toBeNull()
    expect(overlay?.style.getPropertyValue('--overlay-bg')).toContain('var(--scrim)')
    expect(overlay?.style.getPropertyValue('--overlay-filter')).toBe('')
  })
})
