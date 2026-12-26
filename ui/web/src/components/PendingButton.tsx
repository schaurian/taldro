import { Button, Loader } from '@mantine/core'
import type { ButtonProps, ElementProps } from '@mantine/core'
import type { CSSProperties, MouseEvent } from 'react'

/** The label's own colour on any variant, through Mantine's variable rather than a palette name. */
const SPINNER = { '--loader-color': 'currentColor' } as CSSProperties

export type PendingButtonProps = ButtonProps &
  ElementProps<'button', keyof ButtonProps> & {
    /** A request this button started is in flight: it shows a spinner and refuses a second press. */
    pending: boolean
  }

/**
 * A button that stays FOCUSABLE while its request is in flight (web audit 2026-12-25, #4).
 *
 * Mantine's `loading` writes the native `disabled` attribute (`Button.mjs`: `disabled: disabled ||
 * loading`), and a focused control that becomes disabled loses focus to `<body>`: the keyboard
 * user who pressed Enter on Sign in was left nowhere, and the next Tab started from the top of
 * the page. So the pending state here is `aria-disabled` plus Mantine's `data-disabled` styling,
 * and a press while pending is swallowed by `preventDefault` -- which also cancels the form
 * submission a submit button's click would otherwise start, including the implicit one Enter in
 * a text field fires. `disabled` stays available for "not possible yet", which is a different
 * state from "working on it".
 */
export function PendingButton({ pending, onClick, leftSection, ...rest }: PendingButtonProps) {
  return (
    <Button
      {...rest}
      {...(pending ? { 'aria-disabled': true, 'data-disabled': true, 'aria-busy': true } : {})}
      leftSection={pending ? <Loader size={14} style={SPINNER} /> : leftSection}
      onClick={(e: MouseEvent<HTMLButtonElement>) => {
        if (pending) {
          e.preventDefault()
          return
        }
        onClick?.(e)
      }}
    />
  )
}
