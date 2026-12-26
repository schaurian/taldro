import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { AiAction } from '@/ai/AiAction'
import { DRAFTING, DRAFT_ACTION, GENERIC_MODEL, NO_COUNTER } from '@/ai/copy'
import { ApiError } from '@/api/errors'

import { render } from '../../test/render'

function props(over: Partial<Parameters<typeof AiAction>[0]> = {}) {
  return {
    label: DRAFT_ACTION,
    onRun: vi.fn(),
    running: false,
    runningLabel: DRAFTING,
    error: null,
    counter: NO_COUNTER,
    generic: false,
    disclosureLink: 'https://taldro.com/privacy#en-9',
    testId: 'new.aiAction',
    ...over,
  }
}

describe('AiAction', () => {
  /**
   * The whole point of the component: ONE action, named, reachable, and the two notes beneath it
   * rather than beside it. `textContent` on the button and not just its accessible name, because
   * the counter used to sit inside the same `Group` and a reader arriving at the button heard
   * three strings where there is one control.
   * Mutation: render the notes inside the `<Button>` -> `button.textContent` is no longer the
   * label alone and the first assertion fails.
   */
  it('is one named action with its notes underneath', () => {
    render(
      <AiAction
        {...props({
          counter: { text: '12 AI actions left', exhausted: false, alert: null },
          generic: true,
        })}
      />,
    )
    const button = screen.getByRole('button', { name: DRAFT_ACTION })
    expect(button).toBeEnabled()
    expect(button.textContent).toBe(DRAFT_ACTION)
    const notes = screen.getByTestId('new.aiAction-notes')
    expect(notes.textContent).toContain('12 AI actions left')
    expect(notes.textContent).toContain(GENERIC_MODEL)
    // One line, the two notes apart (#196: the `' · '` -> `''` survived the nightly).
    expect(notes.textContent).toBe(`12 AI actions left · ${GENERIC_MODEL}`)
  })

  /**
   * `exhausted` is a refusal this screen can make itself -- the request could only 403 -- and it
   * is the same one the server's own 403 produces. A control that is offered and then refused
   * costs somebody an AI action's worth of their time and none of their money, which is worse
   * than not offering it.
   * Mutation (MD2): drop `counter.exhausted` from the `disabled` expression -> this fails on
   * `toBeDisabled`.
   */
  it('offers no AI action when the next one can only be refused', () => {
    render(
      <AiAction
        {...props({ counter: { text: 'No AI actions left', exhausted: true, alert: null } })}
      />,
    )
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  it('offers nothing to run on before a photo is chosen', () => {
    render(<AiAction {...props({ onRun: null })} />)
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  /**
   * While it runs, the action itself says so -- and it says so out loud without becoming a
   * second live region. This app allows one polite region per screen and the picker's "Resizing
   * the photo…" directly above owns `role="status"`; a `role` here would also have replaced the
   * button's own, which is the one thing somebody tabbing the form needs it to keep.
   * Mutation: drop `aria-live` from the button -> the second assertion fails; put
   * `role="status"` on it instead -> the first fails, because the element is no longer a button.
   */
  it('says what it is doing on the action itself, and opens no second live region', () => {
    render(<AiAction {...props({ running: true })} />)
    const button = screen.getByRole('button', { name: DRAFTING })
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('aria-live', 'polite')
    expect(screen.queryAllByRole('status')).toHaveLength(0)
  })

  it('shows the failure where the action is', () => {
    const error = new ApiError({
      status: 502,
      code: 'bad_gateway',
      message: 'x',
      detail: { reason: 'ai_provider' },
    })
    render(<AiAction {...props({ error })} />)
    expect(screen.getByRole('alert')).toHaveTextContent('No draft this time')
  })

  /**
   * An error is the red AND an icon AND the words (monochrome spec §5): colour never carries it
   * alone, and the icon is hidden from a screen reader, which hears the words once.
   * Mutation: drop the `CircleAlert` from the failure line -> `querySelector` returns null.
   */
  it('marks its failure with the error icon, not the red alone', () => {
    const error = new ApiError({
      status: 502,
      code: 'bad_gateway',
      message: 'x',
      detail: { reason: 'ai_provider' },
    })
    render(<AiAction {...props({ error })} />)
    const icon = screen.getByRole('alert').querySelector('[data-icon="circle-alert"]')
    expect(icon).not.toBeNull()
    expect(icon).toHaveAttribute('aria-hidden', 'true')
  })

  it('runs once per press', async () => {
    const onRun = vi.fn()
    render(<AiAction {...props({ onRun })} />)
    await userEvent.click(screen.getByRole('button', { name: DRAFT_ACTION }))
    expect(onRun).toHaveBeenCalledTimes(1)
  })

  /**
   * The counter's own alert -- a spent taste, a lapsed plan -- stands where a failure would,
   * before anything has been tried. `PhotoDraft` had this and it moves here unchanged.
   */
  it('stands a plan’s line where the counter stands, and offers no draft it would refuse', () => {
    render(
      <AiAction
        {...props({
          counter: { text: 'No AI actions left until 14 Nov', exhausted: true, alert: null },
        })}
      />,
    )
    expect(screen.getByTestId('new.aiAction-notes')).toHaveTextContent(
      'No AI actions left until 14 Nov',
    )
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  /**
   * A spent taste is a refusal somebody can act on, so it is an alert and not a dimmed note --
   * the same discrimination `aiCounter` makes, rendered. `PhotoDraft` had this too.
   */
  it('alerts on a spent taste and offers nothing more to spend', () => {
    render(
      <AiAction
        {...props({
          counter: {
            text: '0 AI actions left',
            exhausted: true,
            alert: 'Your AI actions are used up.',
          },
        })}
      />,
    )
    expect(screen.getByRole('alert')).toHaveTextContent('Your AI actions are used up.')
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  /** Nothing to say, nothing said: no notes line at all rather than an empty one. */
  it('says nothing about the model or the count when there is nothing to say', () => {
    render(<AiAction {...props()} />)
    expect(screen.queryByTestId('new.aiAction-notes')).not.toBeInTheDocument()
    expect(screen.queryByText(GENERIC_MODEL)).not.toBeInTheDocument()
  })

  /**
   * Review #5: every AI action says who does the AI, right under it -- the new item's draft and
   * Look up's AI photo both draw this component, so both carry the line.
   * Mutation: drop `<AiDisclosure>` from `AiAction` -> the test id is missing and this fails.
   */
  it('says who does the AI under the action', () => {
    render(<AiAction {...props()} />)
    expect(screen.getByTestId('new.aiAction-disclosure').textContent).toContain('Anthropic')
  })
})
