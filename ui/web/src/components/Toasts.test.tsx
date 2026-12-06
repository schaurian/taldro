import { act, fireEvent, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { render } from '../../test/render'

import { ToastProvider, useToast } from './Toasts'

/** One button that raises one toast: the provider's whole surface, and nothing else. */
function Raise() {
  const toast = useToast()
  return (
    <button type="button" onClick={() => toast('Saved.')}>
      Raise
    </button>
  )
}

/** An error toast, for the tone the spec draws differently. */
function RaiseError() {
  const toast = useToast()
  return (
    <button type="button" onClick={() => toast('Could not save.', 'error')}>
      Raise error
    </button>
  )
}

function mount() {
  return render(
    <ToastProvider>
      <Raise />
      <RaiseError />
    </ToastProvider>,
  )
}

describe('ToastProvider', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  /**
   * The two tones differ by glyph and surface, never by colour alone (monochrome spec, section 5):
   * an error is the sheet with the red bar and the alert glyph, anything else the inverted surface
   * with the info glyph. `components.css` paints both from `data-tone`.
   * Mutation: drop the `StatusIcon` from the toast -> both `data-icon` queries fail; drop
   * `data-tone` -> the attribute assertions fail.
   */
  it('marks an error toast with the alert glyph and an info toast with the info glyph', () => {
    mount()
    fireEvent.click(screen.getByRole('button', { name: 'Raise' }))
    fireEvent.click(screen.getByRole('button', { name: 'Raise error' }))
    const info = screen.getByText('Saved.').closest('.toast')
    const error = screen.getByText('Could not save.').closest('.toast')
    expect(info).toHaveAttribute('data-tone', 'info')
    expect(error).toHaveAttribute('data-tone', 'error')
    expect(info?.querySelector('[data-icon="info"]')).not.toBeNull()
    expect(error?.querySelector('[data-icon="circle-alert"]')).not.toBeNull()
  })

  it('takes a toast down after six seconds', () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    mount()
    fireEvent.click(screen.getByRole('button', { name: 'Raise' }))
    expect(screen.getByRole('status')).toHaveTextContent('Saved.')

    act(() => {
      vi.advanceTimersByTime(6000)
    })
    expect(screen.getByRole('status')).not.toHaveTextContent('Saved.')
  })

  /**
   * A toast's removal timer must not outlive the provider. One that did fired after its test
   * file's jsdom had gone and threw "window is not defined" from `setToasts`, and vitest exited
   * 1 on a run in which every test passed (seen from `NewPage.test.tsx`).
   *
   * Mutation: drop the unmount cleanup that clears the timers -- the 6-second timer is still
   * pending after the unmount, and `getTimerCount()` reads 1.
   */
  it('cancels the removal timers when it unmounts', () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const view = mount()
    fireEvent.click(screen.getByRole('button', { name: 'Raise' }))
    expect(screen.getByRole('status')).toHaveTextContent('Saved.')

    view.unmount()
    expect(vi.getTimerCount()).toBe(0)
  })
})
