import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { NO_COUNTER, aiCounter } from '@/ai/copy'
import { PhotoDraft } from '@/ai/PhotoDraft'
import { ApiError } from '@/api/errors'

import { myAi } from '../../test/fixtures'
import { render } from '../../test/render'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

const IDLE = { drafting: false, error: null, counter: NO_COUNTER, generic: false }
const taste = (n: number) => aiCounter(myAi({ access: 'taste', taste_remaining: n }), 'inventory')

describe('PhotoDraft', () => {
  it('offers the action once a photo is there, and not before', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} onDraft={null} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
    rerender(<PhotoDraft {...IDLE} onDraft={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeEnabled()
  })

  it('runs the draft when the action is pressed', async () => {
    const onDraft = vi.fn()
    render(<PhotoDraft {...IDLE} onDraft={onDraft} />)
    await userEvent.click(screen.getByRole('button', { name: 'Draft from photo' }))
    expect(onDraft).toHaveBeenCalledTimes(1)
  })

  /**
   * The progress line is announced, not just drawn, and the action cannot be pressed twice --
   * a second draft while the first is in flight spends a second AI action for one photograph.
   * Mutation: drop `role="status"` from the progress line -> `getByRole('status')` fails.
   */
  it('says it is working, out loud, and refuses a second press meanwhile', () => {
    render(<PhotoDraft {...IDLE} drafting onDraft={vi.fn()} />)
    expect(screen.getByRole('status')).toHaveTextContent('Drafting from the photo…')
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
  })

  /**
   * Every failure, as a line with a role, in words. Colour is not carrying any of this: the
   * text is the message, and `role="alert"` is what a screen reader hears.
   * Mutation: render the failure as `<Text c="danger">` with no role -> `getByRole('alert')`
   * fails on the first case.
   */
  it('has one line for a failure and two for the refusals somebody can act on', () => {
    const cases: [ApiError, string][] = [
      [new ApiError({ status: 502, code: 'bad_gateway', message: 'x' }), 'No draft this time'],
      [
        new ApiError({
          status: 503,
          code: 'unavailable',
          message: 'x',
          detail: { reason: 'ai_busy' },
        }),
        'No draft this time',
      ],
      [new ApiError({ status: 429, code: 'rate_limited', message: 'x' }), 'No draft this time'],
      [new ApiError({ status: 504, code: 'timeout', message: 'x' }), 'No draft this time'],
      [new ApiError({ status: 0, code: 'network', message: 'x' }), 'No draft this time'],
      [forbidden('ai_allowance_used'), 'Your free AI actions are used up.'],
      [forbidden('email_unverified'), 'Confirm your email address to use AI.'],
    ]
    for (const [error, line] of cases) {
      const { unmount } = render(<PhotoDraft {...IDLE} error={error} onDraft={vi.fn()} />)
      expect(screen.getByRole('alert')).toHaveTextContent(line)
      unmount()
    }
  })

  /**
   * The counter sits beside the action, where the decision to press it is made. `null` is no
   * counter at all -- an `all` server or an exempted address -- and zero is a refusal in
   * advance: the request can only 403, so it is not made and the reason is on screen.
   * Mutation: render the button enabled at zero -> the `toBeDisabled` assertion fails.
   */
  it('counts down beside the action and stops offering it at zero', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} counter={taste(2)} onDraft={vi.fn()} />)
    expect(screen.getByText('2 free AI actions left')).toBeInTheDocument()

    rerender(<PhotoDraft {...IDLE} counter={taste(1)} onDraft={vi.fn()} />)
    expect(screen.getByText('1 free AI action left')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeEnabled()

    rerender(<PhotoDraft {...IDLE} counter={taste(0)} onDraft={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
    expect(screen.getByRole('alert')).toHaveTextContent('Your free AI actions are used up.')
  })

  it('labels a generic model beside the action', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} onDraft={vi.fn()} />)
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    rerender(<PhotoDraft {...IDLE} generic onDraft={vi.fn()} />)
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })

  /**
   * A plan's line stands where the taste counter stood, and a draft the plan would refuse is not
   * offered -- without an alarm: "no actions left until …" is a pause, not an error.
   * Mutation: disable on `counter.alert !== null` instead of `counter.exhausted` -> the button is
   * enabled and `toBeDisabled` fails.
   */
  it('stands the plan’s line where the counter stood, and offers no draft the plan would refuse', () => {
    render(
      <PhotoDraft
        {...IDLE}
        counter={{ text: 'No AI actions left until 14 Nov', exhausted: true, alert: null }}
        onDraft={vi.fn()}
      />,
    )
    expect(screen.getByText('No AI actions left until 14 Nov')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
