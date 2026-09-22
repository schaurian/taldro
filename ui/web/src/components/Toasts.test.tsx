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

function mount() {
  return render(
    <ToastProvider>
      <Raise />
    </ToastProvider>,
  )
}

describe('ToastProvider', () => {
  afterEach(() => {
    vi.useRealTimers()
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
